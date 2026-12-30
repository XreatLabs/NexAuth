/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.listener;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import xyz.xreatlabs.nexauth.api.event.events.AuthenticatedEvent;
import xyz.xreatlabs.nexauth.api.event.events.WrongPasswordEvent;
import xyz.xreatlabs.nexauth.api.event.events.WrongPasswordEvent.AuthenticationSource;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.command.InvalidCommandArgument;
import xyz.xreatlabs.nexauth.common.config.ConfigurationKeys;
import xyz.xreatlabs.nexauth.common.config.PluginConfiguration;

/**
 * Limits password guessing.
 *
 * <p>{@code max-login-attempts} counts per connection and starts over when the player rejoins, as
 * the configuration promises. The lockout and the backoff belong to the account and the address the
 * attempts came from, so that reconnecting does not reset them, and an attacker cannot lock the
 * owner of the account out from elsewhere.
 */
public class LoginTryListener<P, S> {

  private record Origin(UUID account, String address) {}

  private record Failures(int count, long blockedUntil) {}

  private final AuthenticNexAuth<P, S> plugin;
  private final Cache<P, Integer> loginTries;
  private final Cache<Origin, Failures> failures;

  public LoginTryListener(AuthenticNexAuth<P, S> plugin) {
    this.plugin = plugin;
    var configuration = plugin.getConfiguration();
    this.loginTries =
        Caffeine.newBuilder()
            .expireAfterAccess(
                Math.max(
                    1, configuration.get(ConfigurationKeys.MILLISECONDS_TO_EXPIRE_LOGIN_ATTEMPTS)),
                TimeUnit.MILLISECONDS)
            .build();
    this.failures =
        Caffeine.newBuilder()
            .expireAfterWrite(
                Math.max(
                    1,
                    Math.max(
                        configuration.get(ConfigurationKeys.SECURITY_LOGIN_LOCKOUT_DURATION_MS),
                        configuration.get(ConfigurationKeys.SECURITY_LOGIN_BACKOFF_MAX_MS))),
                TimeUnit.MILLISECONDS)
            .build();

    var events = plugin.getEventProvider();
    events.subscribe(events.getTypes().wrongPassword, this::onWrongPassword);
    events.subscribe(events.getTypes().authenticated, this::onAuthenticated);
  }

  private Origin origin(P player) {
    var platform = plugin.getPlatformHandle();
    return new Origin(platform.getUUIDForPlayer(player), platform.getIP(player));
  }

  private void onWrongPassword(WrongPasswordEvent<P, S> event) {
    var configuration = plugin.getConfiguration();
    var player = event.getPlayer();
    var source = event.getSource();
    var now = System.currentTimeMillis();

    // Guessing the password of a logged in player, for example in /changepassword, counts as well.
    var updated =
        failures
            .asMap()
            .compute(
                origin(player),
                (origin, previous) -> {
                  int count = previous == null ? 1 : previous.count() + 1;
                  return new Failures(count, now + blockDuration(configuration, count));
                });
    boolean lockedOut =
        configuration.get(ConfigurationKeys.SECURITY_LOGIN_LOCKOUT_ENABLED)
            && updated.count() >= lockoutThreshold(configuration);

    boolean outOfAttempts = false;
    if (source == AuthenticationSource.LOGIN || source == AuthenticationSource.TOTP) {
      int attempts = loginTries.asMap().merge(player, 1, Integer::sum);
      int allowed = configuration.get(ConfigurationKeys.MAX_LOGIN_ATTEMPTS);
      outOfAttempts = allowed != -1 && attempts >= allowed;
    }

    if (lockedOut || outOfAttempts) {
      plugin
          .getPlatformHandle()
          .kick(
              player,
              plugin
                  .getMessages()
                  .getMessage(
                      source == AuthenticationSource.TOTP
                          ? "kick-error-totp-wrong"
                          : "kick-error-password-wrong"));
    }
  }

  private static int lockoutThreshold(PluginConfiguration configuration) {
    return Math.max(1, configuration.get(ConfigurationKeys.SECURITY_LOGIN_LOCKOUT_THRESHOLD));
  }

  /** How long to refuse attempts after the given number of failures in a row. */
  static long blockDuration(PluginConfiguration configuration, int failures) {
    long duration = 0;
    if (configuration.get(ConfigurationKeys.SECURITY_LOGIN_LOCKOUT_ENABLED)
        && failures >= lockoutThreshold(configuration)) {
      duration =
          Math.max(1, configuration.get(ConfigurationKeys.SECURITY_LOGIN_LOCKOUT_DURATION_MS));
    }
    if (configuration.get(ConfigurationKeys.SECURITY_LOGIN_BACKOFF_ENABLED)) {
      duration =
          Math.max(
              duration,
              backoff(
                  configuration.get(ConfigurationKeys.SECURITY_LOGIN_BACKOFF_INITIAL_MS),
                  configuration.get(ConfigurationKeys.SECURITY_LOGIN_BACKOFF_MULTIPLIER),
                  configuration.get(ConfigurationKeys.SECURITY_LOGIN_BACKOFF_MAX_MS),
                  failures));
    }
    return duration;
  }

  static long backoff(long initial, long multiplier, long max, int failures) {
    initial = Math.max(1, initial);
    max = Math.max(initial, max);
    if (multiplier <= 1) return initial;

    long delay = initial;
    for (int i = 1; i < failures && delay < max; i++) {
      delay = Math.min(max, delay * multiplier);
    }
    return delay;
  }

  /** Refuses the attempt while the player is locked out or has to wait. */
  public void ensureCanAttempt(P player) {
    var previous = failures.getIfPresent(origin(player));
    if (previous != null && previous.blockedUntil() > System.currentTimeMillis()) {
      throw new InvalidCommandArgument(plugin.getMessages().getMessage("error-throttle"));
    }
  }

  private void onAuthenticated(AuthenticatedEvent<P, S> event) {
    var player = event.getPlayer();
    if (player == null) return;
    loginTries.invalidate(player);
    failures.invalidate(origin(player));
  }
}
