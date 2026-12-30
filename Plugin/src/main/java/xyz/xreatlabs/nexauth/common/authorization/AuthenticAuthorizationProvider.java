/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.authorization;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import xyz.xreatlabs.nexauth.api.authorization.AuthorizationProvider;
import xyz.xreatlabs.nexauth.api.database.User;
import xyz.xreatlabs.nexauth.api.event.events.AuthenticatedEvent;
import xyz.xreatlabs.nexauth.api.totp.TOTPData;
import xyz.xreatlabs.nexauth.common.AuthenticHandler;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.config.ConfigurationKeys;
import xyz.xreatlabs.nexauth.common.event.events.AuthenticAuthenticatedEvent;

public class AuthenticAuthorizationProvider<P, S> extends AuthenticHandler<P, S>
    implements AuthorizationProvider<P> {

  private sealed interface Session {}

  private enum State implements Session {
    SAVING,
    AUTHORIZED
  }

  private record Waiting(UUID account, boolean registered) implements Session {}

  // Platform players can compare equal across reconnects. Weak keys use connection identity.
  private final Map<P, Session> sessions;
  private final Map<P, String> awaiting2FA;
  private final Cache<UUID, EmailVerifyData> emailConfirmCache;
  private final Cache<UUID, String> passwordResetCache;
  private final Cache<UUID, AtomicInteger> totpAttemptCache;

  public AuthenticAuthorizationProvider(AuthenticNexAuth<P, S> plugin) {
    super(plugin);
    sessions = Caffeine.newBuilder().weakKeys().<P, Session>build().asMap();
    awaiting2FA = Caffeine.newBuilder().weakKeys().<P, String>build().asMap();

    var millis =
        plugin.getConfiguration().get(ConfigurationKeys.MILLISECONDS_TO_REFRESH_NOTIFICATION);

    if (millis > 0) {
      plugin.repeat(this::notifyUnauthorized, 0, millis);
    }

    plugin.repeat(this::broadcastActionbars, 0, 1000);

    emailConfirmCache = Caffeine.newBuilder().expireAfterWrite(10, TimeUnit.MINUTES).build();

    passwordResetCache = Caffeine.newBuilder().expireAfterWrite(10, TimeUnit.MINUTES).build();

    totpAttemptCache =
        Caffeine.newBuilder()
            .expireAfterWrite(
                Math.max(
                    1,
                    plugin
                        .getConfiguration()
                        .get(ConfigurationKeys.SECURITY_TOTP_ATTEMPT_WINDOW_MS)),
                TimeUnit.MILLISECONDS)
            .build();
  }

  public Cache<UUID, EmailVerifyData> getEmailConfirmCache() {
    return emailConfirmCache;
  }

  public Cache<UUID, String> getPasswordResetCache() {
    return passwordResetCache;
  }

  public void onExit(P player) {
    sessions.remove(player);
    awaiting2FA.remove(player);
    var uuid = platformHandle.getUUIDForPlayer(player);
    emailConfirmCache.invalidate(uuid);
    passwordResetCache.invalidate(uuid);
    totpAttemptCache.invalidate(uuid);
  }

  @Override
  public boolean isAuthorized(P player) {
    return sessions.get(player) == State.AUTHORIZED;
  }

  @Override
  public boolean isAwaiting2FA(P player) {
    return awaiting2FA.containsKey(player);
  }

  @Override
  public void authorize(User user, P player, AuthenticatedEvent.AuthenticationReason reason) {
    Objects.requireNonNull(reason, "reason");
    if (!(sessions.get(player) instanceof Waiting waiting)
        || !waiting.account().equals(user.getUuid())
        || !sessions.replace(player, waiting, State.SAVING)) {
      throw new IllegalStateException("This player is not waiting for this account");
    }

    try {
      var now = Timestamp.valueOf(LocalDateTime.now());
      user.setLastSeen(now);
      user.setLastAuthentication(now);
      user.setIp(platformHandle.getIP(player));
      plugin.getDatabaseProvider().updateUser(user);
    } catch (RuntimeException e) {
      sessions.replace(player, State.SAVING, waiting);
      throw e;
    }

    // A disconnect while the database was busy must not resurrect the connection.
    if (!sessions.replace(player, State.SAVING, State.AUTHORIZED)) return;

    var audience = platformHandle.getAudienceForPlayer(player);

    audience.clearTitle();
    audience.sendActionBar(Component.empty());
    plugin
        .getEventProvider()
        .fire(
            plugin.getEventTypes().authenticated,
            new AuthenticAuthenticatedEvent<>(user, player, plugin, reason));
    plugin.authorize(player, user, audience);
  }

  @Override
  public boolean confirmTwoFactorAuth(P player, Integer code, User user) {
    var secret = awaiting2FA.get(player);
    var uuid = platformHandle.getUUIDForPlayer(player);
    var totpProvider = plugin.getTOTPProvider();

    if (secret == null
        || totpProvider == null
        || !isAuthorized(player)
        || !uuid.equals(user.getUuid())) {
      return false;
    }

    if (plugin.getConfiguration().get(ConfigurationKeys.SECURITY_TOTP_ATTEMPT_LIMIT_ENABLED)) {
      var maxAttempts =
          Math.max(1, plugin.getConfiguration().get(ConfigurationKeys.SECURITY_TOTP_MAX_ATTEMPTS));
      var attempts = totpAttemptCache.get(uuid, ignored -> new AtomicInteger(0));

      if (attempts.get() >= maxAttempts) {
        return false;
      }

      if (!totpProvider.verify(code, secret)) {
        attempts.incrementAndGet();
        return false;
      }
    } else if (!totpProvider.verify(code, secret)) {
      return false;
    }

    user.setSecret(secret);
    plugin.getDatabaseProvider().updateUser(user);
    awaiting2FA.remove(player, secret);
    totpAttemptCache.invalidate(uuid);
    return true;
  }

  /**
   * Treats the player as not logged in, without prompting them yet. Used while their account is
   * being loaded, and to keep them locked out if that fails.
   */
  public void hold(P player) {
    sessions.remove(player);
  }

  public void startTracking(User user, P player) {
    var audience = platformHandle.getAudienceForPlayer(player);

    var waiting = new Waiting(user.getUuid(), user.isRegistered());
    sessions.put(player, waiting);

    plugin.cancelOnExit(
        plugin.delay(
            () -> {
              if (sessions.get(player) != waiting) return;
              sendInfoMessage(user.isRegistered(), audience);
            },
            250),
        player);

    var limit = plugin.getConfiguration().get(ConfigurationKeys.SECONDS_TO_AUTHORIZE);

    if (limit > 0) {
      plugin.cancelOnExit(
          plugin.delay(
              () -> {
                if (isAuthorized(player) || !sessions.containsKey(player)) return;
                platformHandle.kick(player, plugin.getMessages().getMessage("kick-time-limit"));
              },
              limit * 1000L),
          player);
    }

    sendInfoMessage(user.isRegistered(), audience);
  }

  private void broadcastActionbars() {
    notifyWaiting(this::sendActionBar);
  }

  private void notifyWaiting(BiConsumer<Boolean, Audience> send) {
    sessions.forEach(
        (player, session) -> {
          if (session instanceof Waiting waiting) {
            var audience = platformHandle.getAudienceForPlayer(player);
            if (audience != null) send.accept(waiting.registered(), audience);
          }
        });
  }

  private void sendActionBar(boolean registered, Audience audience) {
    if (plugin.getConfiguration().get(ConfigurationKeys.USE_ACTION_BAR)) {
      audience.sendActionBar(
          plugin.getMessages().getMessage(registered ? "action-bar-login" : "action-bar-register"));
    }
  }

  private void sendInfoMessage(boolean registered, Audience audience) {
    audience.sendMessage(
        plugin.getMessages().getMessage(registered ? "prompt-login" : "prompt-register"));
    if (!plugin.getConfiguration().get(ConfigurationKeys.USE_TITLES)) return;
    var toRefresh =
        plugin.getConfiguration().get(ConfigurationKeys.MILLISECONDS_TO_REFRESH_NOTIFICATION);
    //noinspection UnstableApiUsage
    audience.showTitle(
        Title.title(
            plugin.getMessages().getMessage(registered ? "title-login" : "title-register"),
            plugin.getMessages().getMessage(registered ? "sub-title-login" : "sub-title-register"),
            Title.Times.times(
                Duration.ofMillis(0),
                Duration.ofMillis(toRefresh > 0 ? (long) (toRefresh * 1.1) : 10000),
                Duration.ofMillis(0))));
  }

  public void acceptVerifiedPlayer(P player) {
    sessions.put(player, State.AUTHORIZED);
  }

  public void notifyUnauthorized() {
    notifyWaiting(this::sendInfoMessage);
  }

  public boolean hasExceededTotpAttempts(P player) {
    if (!plugin.getConfiguration().get(ConfigurationKeys.SECURITY_TOTP_ATTEMPT_LIMIT_ENABLED)) {
      return false;
    }

    var uuid = platformHandle.getUUIDForPlayer(player);
    var attempts = totpAttemptCache.getIfPresent(uuid);
    if (attempts == null) {
      return false;
    }

    var maxAttempts =
        Math.max(1, plugin.getConfiguration().get(ConfigurationKeys.SECURITY_TOTP_MAX_ATTEMPTS));
    return attempts.get() >= maxAttempts;
  }

  public record EmailVerifyData(String email, String token, UUID uuid) {}

  public void beginTwoFactorAuth(User user, P player, TOTPData data) {
    awaiting2FA.put(player, data.secret());

    var limbo = plugin.getServerHandler().chooseLimboServer(user, player);

    if (limbo == null) {
      platformHandle.kick(player, plugin.getMessages().getMessage("kick-no-limbo"));
      return;
    }

    platformHandle
        .movePlayer(player, limbo)
        .whenComplete(
            (t, e) -> {
              if (t != null || e != null) awaiting2FA.remove(player);
            });
  }
}
