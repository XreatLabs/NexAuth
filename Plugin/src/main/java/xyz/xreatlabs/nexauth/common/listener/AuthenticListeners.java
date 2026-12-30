/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.listener;

import java.net.InetAddress;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.jetbrains.annotations.Nullable;
import xyz.xreatlabs.nexauth.api.BiHolder;
import xyz.xreatlabs.nexauth.api.PlatformHandle;
import xyz.xreatlabs.nexauth.api.database.User;
import xyz.xreatlabs.nexauth.api.event.events.AuthenticatedEvent;
import xyz.xreatlabs.nexauth.api.premium.PremiumException;
import xyz.xreatlabs.nexauth.api.premium.PremiumUser;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.authorization.ProfileConflictResolutionStrategy;
import xyz.xreatlabs.nexauth.common.command.InvalidCommandArgument;
import xyz.xreatlabs.nexauth.common.config.ConfigurationKeys;
import xyz.xreatlabs.nexauth.common.database.AuthenticUser;
import xyz.xreatlabs.nexauth.common.event.events.AuthenticAuthenticatedEvent;

public class AuthenticListeners<Plugin extends AuthenticNexAuth<P, S>, P, S> {

  private static final Pattern NAME_PATTERN = Pattern.compile("[a-zA-Z0-9_]{1,16}");

  protected final Plugin plugin;
  protected final PlatformHandle<P, S> platformHandle;

  public AuthenticListeners(Plugin plugin) {
    this.plugin = plugin;
    platformHandle = plugin.getPlatformHandle();
  }

  /**
   * Whether the player proved to own the premium account of their name. Platforms that can tell
   * after the login has finished should override this.
   */
  protected boolean isPremiumVerified(P player) {
    return true;
  }

  protected void onPostLogin(P player, @Nullable User user) {
    if (plugin.fromFloodgate(platformHandle.getUUIDForPlayer(player))) {
      plugin.getAuthorizationProvider().acceptVerifiedPlayer(player);
      return;
    }

    // Until proven otherwise nobody is logged in, not even when something below goes wrong.
    plugin.getAuthorizationProvider().hold(player);
    try {
      if (user == null) {
        user = plugin.getUserForPlayer(player);
      }
      if (user == null) {
        throw new IllegalStateException("There is no account for this player");
      }
      if (user.autoLoginEnabled() && !isPremiumVerified(player)) {
        throw new IllegalStateException("The premium account was not verified");
      }
      authenticate(player, user);
    } catch (RuntimeException e) {
      plugin
          .getLogger()
          .error(
              "Could not load the account of %s, disconnecting them"
                  .formatted(platformHandle.getUsernameForPlayer(player)),
              e);
      plugin.getAuthorizationProvider().hold(player);
      platformHandle.kick(player, internalError());
    }
  }

  protected Component internalError() {
    return plugin.getMessages().getMessage("kick-internal-error");
  }

  private void authenticate(P player, User user) {
    if (user.autoLoginEnabled()) {
      plugin.getAuthorizationProvider().acceptVerifiedPlayer(player);
      var audience = plugin.getPlatformHandle().getAudienceForPlayer(player);
      PremiumAutoLoginFeedback.notify(
          audience,
          plugin.getMessages().getMessage("info-premium-logged-in"),
          Title.title(
              plugin.getMessages().getMessage("title-premium"),
              Component.empty(),
              Title.Times.times(
                  Duration.ofMillis(0), Duration.ofMillis(3000), Duration.ofMillis(500))),
          plugin.getConfiguration().get(ConfigurationKeys.USE_TITLES),
          task -> plugin.delay(task, 500));
      plugin
          .getEventProvider()
          .fire(
              plugin.getEventTypes().authenticated,
              new AuthenticAuthenticatedEvent<>(
                  user, player, plugin, AuthenticatedEvent.AuthenticationReason.PREMIUM));
    } else if (hasSession(user, platformHandle.getIP(player))) {
      plugin.getAuthorizationProvider().acceptVerifiedPlayer(player);
      plugin.delay(
          () ->
              plugin
                  .getPlatformHandle()
                  .getAudienceForPlayer(player)
                  .sendMessage(plugin.getMessages().getMessage("info-session-logged-in")),
          500);
      plugin
          .getEventProvider()
          .fire(
              plugin.getEventTypes().authenticated,
              new AuthenticAuthenticatedEvent<>(
                  user, player, plugin, AuthenticatedEvent.AuthenticationReason.SESSION));
    } else {
      plugin.getAuthorizationProvider().startTracking(user, player);
    }

    var seen = Timestamp.valueOf(LocalDateTime.now());
    var uuid = user.getUuid();
    plugin.delay(() -> plugin.getDatabaseProvider().updateLastSeen(uuid, seen), 0);
  }

  /** Whether the player logged in recently enough, from the same address, to skip it this time. */
  private boolean hasSession(User user, String ip) {
    var lastAuthentication = user.getLastAuthentication();
    if (lastAuthentication == null || ip == null || !ip.equals(user.getIp())) return false;

    long seconds = plugin.getConfiguration().get(ConfigurationKeys.SESSION_TIMEOUT);
    if (seconds <= 0) return false;
    var age = Duration.between(lastAuthentication.toInstant(), java.time.Instant.now());
    return !age.isNegative() && age.getSeconds() < seconds;
  }

  protected void onPlayerDisconnect(P player) {
    plugin.getAuthorizationProvider().onExit(player);
    plugin.onExit(player);
  }

  protected PreLoginResult onPreLogin(String username, InetAddress address) {
    if (!NAME_PATTERN.matcher(username).matches()) {
      return new PreLoginResult(
          PreLoginState.DENIED, plugin.getMessages().getMessage("kick-illegal-username"), null);
    }

    PremiumUser mojangData;

    try {
      mojangData = plugin.getPremiumProvider().getUserForName(username);
    } catch (PremiumException e) {
      var message =
          switch (e.getIssue()) {
            case THROTTLED -> plugin.getMessages().getMessage("kick-premium-error-throttled");
            default -> {
              plugin
                  .getLogger()
                  .error("Encountered an exception while communicating with the Mojang API!", e);
              yield plugin.getMessages().getMessage("kick-premium-error-undefined");
            }
          };

      return new PreLoginResult(PreLoginState.DENIED, message, null);
    }

    if (mojangData == null) {
      // A user with this name does not exist in the Mojang database. It is impossible for this user
      // to be premium.
      User user;
      try {
        user = checkAndValidateByName(username, null, true, address);
      } catch (InvalidCommandArgument e) {
        return new PreLoginResult(PreLoginState.DENIED, e.getUserFuckUp(), null);
      }

      //noinspection ConstantConditions //kyngs: There's no way IntelliJ is right
      if (user.getPremiumUUID() != null) {
        // We will have to encrypt, otherwise someone could forcefully disable other user's premium
        // autologin
        return new PreLoginResult(PreLoginState.FORCE_ONLINE, null, user);
      }
    } else {

      // A user with this name exists in the Mojang database, we need to figure out whether to
      // encrypt
      var premiumID = mojangData.uuid();
      var user = plugin.getDatabaseProvider().getByPremiumUUID(premiumID);

      if (user == null) {
        User userByName;
        try {
          userByName = checkAndValidateByName(username, mojangData, true, address);
        } catch (InvalidCommandArgument e) {
          return new PreLoginResult(PreLoginState.DENIED, e.getUserFuckUp(), null);
        }

        if (userByName.autoLoginEnabled() && !premiumID.equals(userByName.getPremiumUUID())) {
          // The premium owner of this account renamed it, and someone else took the free name.
          // Mojang would vouch for the new owner, who must not get into the old one's account.
          return denyNameMismatch(username);
        }

        // The following condition may be true if we've generated a new user
        if (userByName.autoLoginEnabled())
          return new PreLoginResult(PreLoginState.FORCE_ONLINE, null, userByName);
      } else {
        User byName;
        try {
          byName = checkAndValidateByName(username, mojangData, false, address);
        } catch (InvalidCommandArgument e) {
          return new PreLoginResult(PreLoginState.DENIED, e.getUserFuckUp(), null);
        }

        if (byName != null && !user.equals(byName)) {
          // A user with this name already exists, however, it is not the same user as the premium
          // one.
          return handleProfileConflict(user, byName);
        }

        if (!mojangData.reliable()) {
          plugin
              .getLogger()
              .warn(
                  "User %s has probably changed their name. Data returned from Mojang API is not reliable, faking a new one using the current nickname."
                      .formatted(username));
          mojangData = new PremiumUser(mojangData.uuid(), username, false);
        }

        if (!user.getLastNickname().contentEquals(mojangData.name())) {
          // User changed nickname, update DB
          user.setLastNickname(mojangData.name());

          plugin.getDatabaseProvider().updateUser(user);
        }

        return new PreLoginResult(PreLoginState.FORCE_ONLINE, null, user);
      }
    }

    return new PreLoginResult(PreLoginState.FORCE_OFFLINE, null, null);
  }

  private PreLoginResult handleProfileConflict(User conflicting, User conflicted) {
    return switch (ProfileConflictResolutionStrategy.valueOf(
        plugin.getConfiguration().get(ConfigurationKeys.PROFILE_CONFLICT_RESOLUTION_STRATEGY))) {
      case BLOCK -> denyNameMismatch(conflicting.getLastNickname());
      case USE_OFFLINE ->
          // An account with autologin has to be verified with Mojang, which cannot succeed here:
          // the name belongs to someone else now.
          conflicted.autoLoginEnabled()
              ? denyNameMismatch(conflicting.getLastNickname())
              : new PreLoginResult(PreLoginState.FORCE_OFFLINE, null, null);
      case OVERWRITE -> {
        plugin.getDatabaseProvider().deleteUser(conflicted);
        conflicting.setLastNickname(conflicted.getLastNickname());
        plugin.getDatabaseProvider().updateUser(conflicting);
        yield new PreLoginResult(PreLoginState.FORCE_ONLINE, null, conflicting);
      }
    };
  }

  private PreLoginResult denyNameMismatch(String nickname) {
    return new PreLoginResult(
        PreLoginState.DENIED,
        plugin.getMessages().getMessage("kick-name-mismatch", "%nickname%", nickname),
        null);
  }

  /**
   * Checks and validates a user by their username.
   *
   * @param username The username of the user.
   * @param premiumUser The premium user.
   * @param generate True if a new user should be generated if the user doesn't exist, false
   *     otherwise.
   * @param ip The IP address of the user.
   * @return The validated user, or null if the user doesn't exist and {@code generate} is false.
   * @throws InvalidCommandArgument If the username is invalid or there are other validation issues.
   */
  private User checkAndValidateByName(
      String username, @Nullable PremiumUser premiumUser, boolean generate, InetAddress ip)
      throws InvalidCommandArgument {
    // Get the user by the name not case-sensitively
    var user = plugin.getDatabaseProvider().getByName(username);

    if (user != null) {
      // Check for casing mismatch
      if (!user.getLastNickname().contentEquals(username)) {
        throw new InvalidCommandArgument(
            plugin
                .getMessages()
                .getMessage("kick-invalid-case-username", "%username%", user.getLastNickname()));
      }
    } else if (generate) {
      var minLength = plugin.getConfiguration().get(ConfigurationKeys.MINIMUM_USERNAME_LENGTH);
      if (username.length() < minLength) {
        throw new InvalidCommandArgument(
            plugin
                .getMessages()
                .getMessage("kick-short-username", "%length%", String.valueOf(minLength)));
      }

      var ipLimit = plugin.getConfiguration().get(ConfigurationKeys.IP_LIMIT);
      if (ipLimit > 0) {
        var ipCount =
            plugin
                .getDatabaseProvider()
                .getByIP(ip.getHostAddress())
                .size(); // Ideally, this should be a count query, but I'm too lazy to implement
        // that and the performance impact is negligible.

        if (ipCount >= ipLimit) {
          throw new InvalidCommandArgument(
              plugin.getMessages().getMessage("kick-ip-limit", "%limit%", String.valueOf(ipLimit)));
        }
      }

      var newID = plugin.generateNewUUID(username, premiumUser == null ? null : premiumUser.uuid());

      var conflictingUser = plugin.getDatabaseProvider().getByUUID(newID);

      if (conflictingUser != null) {
        throw new InvalidCommandArgument(
            plugin
                .getMessages()
                .getMessage(
                    "kick-occupied-username", "%username%", conflictingUser.getLastNickname()));
      }

      if (premiumUser != null
          && premiumUser.reliable()
          && plugin.getConfiguration().get(ConfigurationKeys.AUTO_REGISTER)) {
        if (!premiumUser.name().contentEquals(username)) {
          throw new InvalidCommandArgument(
              plugin
                  .getMessages()
                  .getMessage("kick-invalid-case-username", "%username%", premiumUser.name()));
        }
        user =
            new AuthenticUser(
                newID,
                premiumUser.uuid(),
                null,
                username,
                Timestamp.valueOf(LocalDateTime.now()),
                Timestamp.valueOf(LocalDateTime.now()),
                null,
                ip.getHostAddress(),
                null,
                null,
                null);
      } else {
        if (premiumUser != null && !premiumUser.reliable()) {
          plugin
              .getLogger()
              .warn(
                  "The premium data for %s is not reliable, the user may not have the same name capitalization as the premium one. It is not safe to auto-register this user. Switching to offline registration!"
                      .formatted(username));
        }
        user =
            new AuthenticUser(
                newID,
                null,
                null,
                username,
                Timestamp.valueOf(LocalDateTime.now()),
                Timestamp.valueOf(LocalDateTime.now()),
                null,
                ip.getHostAddress(),
                null,
                null,
                null);
      }

      plugin.getDatabaseProvider().insertUser(user);
    } else return null;

    return user;
  }

  /**
   * Picks where a joining player goes first.
   *
   * @return whether the player skips the limbo, and the server, which is null if none is available
   * @throws IllegalStateException if the player's account cannot be loaded
   */
  protected BiHolder<Boolean, S> chooseServer(P player, @Nullable String ip, @Nullable User user) {
    if (plugin.fromFloodgate(platformHandle.getUUIDForPlayer(player))) {
      return new BiHolder<>(
          true, plugin.getServerHandler().chooseLobbyServer(null, player, true, false));
    }

    if (user == null) {
      user = plugin.getUserForPlayer(player);
    }
    if (user == null) {
      throw new IllegalStateException(
          "There is no account for " + platformHandle.getUsernameForPlayer(player));
    }

    if (user.autoLoginEnabled()
        || hasSession(user, ip == null ? platformHandle.getIP(player) : ip)) {
      return new BiHolder<>(
          true, plugin.getServerHandler().chooseLobbyServer(user, player, true, false));
    }
    return new BiHolder<>(false, plugin.getServerHandler().chooseLimboServer(user, player));
  }
}
