/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.config;

import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.Multimap;
import java.util.List;
import xyz.xreatlabs.nexauth.common.config.key.ConfigurationKey;

/** Settings in the order they appear in a new config.toml. */
public final class ConfigurationKeys {
  private ConfigurationKeys() {}

  public static final ConfigurationKey<List<String>> LIMBO =
      new ConfigurationKey<>(
          "limbo",
          List.of("limbo0", "limbo1"),
          "Where players wait for login. Use limbo names on Velocity or existing worlds on Paper.");

  public static final ConfigurationKey<Multimap<String, String>> LOBBY =
      new ConfigurationKey<>(
          "lobby",
          ImmutableSetMultimap.of("root", "lobby0", "root", "lobby1"),
          "Destinations after login. Use root for Paper worlds or the default Velocity servers.\n"
              + "For a forced host, add a quoted key such as \"play.example.com\" ="
              + " [\"survival\"].");

  public static final ConfigurationKey<Boolean> REMEMBER_LAST_SERVER =
      new ConfigurationKey<>(
          "remember-last-server",
          false,
          "Return players to their last server or world after login.");

  public static final ConfigurationKey<Boolean> PING_SERVERS =
      new ConfigurationKey<>(
          "ping-servers", false, "Velocity only. Check backend availability and player counts.");

  public static final ConfigurationKey<Boolean> IGNORE_MAX_PLAYERS_FROM_BACKEND_PING =
      new ConfigurationKey<>(
          "ignore-max-players-from-backend-ping",
          false,
          "Allow servers that report a full player count.");

  public static final ConfigurationKey<Boolean> FALLBACK =
      new ConfigurationKey<>(
          "fallback", false, "Velocity only. Try a lobby when a backend shuts down.");

  public static final ConfigurationKey<String> LIMBO_PORT_RANGE =
      new ConfigurationKey<>(
          "limbo-port-range",
          "30000-40000",
          "Velocity only. Local port or range for the built-in limbo.");

  public static final ConfigurationKey<Integer> LIMBO_MAX_PLAYERS =
      new ConfigurationKey<>(
          "limbo-max-players", 0, "Maximum players per built-in limbo. Set to 0 for unlimited.");

  public static final ConfigurationKey<Boolean> AUTO_REGISTER =
      new ConfigurationKey<>(
          "auto-register",
          false,
          "Automatically register premium players. Offline players cannot claim premium names.");

  public static final ConfigurationKey<String> NEW_UUID_CREATOR =
      new ConfigurationKey<>(
          "new-uuid-creator",
          "CRACKED",
          "UUID for new accounts. Use CRACKED (offline), MOJANG (premium if available), or"
              + " RANDOM.");

  public static final ConfigurationKey<String> PROFILE_CONFLICT_RESOLUTION_STRATEGY =
      new ConfigurationKey<>(
          "profile-conflict-resolution-strategy",
          "BLOCK",
          "When premium and offline profiles collide, BLOCK requires staff intervention.\n"
              + "USE_OFFLINE keeps the offline profile. OVERWRITE permanently replaces it.");

  public static final ConfigurationKey<Boolean> ALLOW_PROXY_CONNECTIONS =
      new ConfigurationKey<>(
          "allow-proxy-connections",
          true,
          "Paper only. Allow the connecting IP to differ from the Mojang session IP.");

  public static final ConfigurationKey<String> DEFAULT_CRYPTO_PROVIDER =
      new ConfigurationKey<>(
          "default-crypto-provider",
          "BCrypt-2A",
          "Password hashes for new passwords. Use BCrypt-2A or Argon-2ID. SHA-256 and SHA-512 are"
              + " legacy options.");

  public static final ConfigurationKey<Integer> MINIMUM_PASSWORD_LENGTH =
      new ConfigurationKey<>(
          "minimum-password-length", -1, "Minimum password length. Set to -1 to disable.");

  public static final ConfigurationKey<Integer> MINIMUM_USERNAME_LENGTH =
      new ConfigurationKey<>(
          "minimum-username-length",
          -1,
          "Minimum name length for new accounts. Set to -1 to disable.");

  public static final ConfigurationKey<Integer> IP_LIMIT =
      new ConfigurationKey<>("ip-limit", -1, "Maximum registrations per IP. Set to -1 to disable.");

  public static final ConfigurationKey<Long> SESSION_TIMEOUT =
      new ConfigurationKey<>(
          "session-timeout",
          0L,
          "Seconds to remember an authenticated session. Set to 0 to disable.");

  public static final ConfigurationKey<Integer> SECONDS_TO_AUTHORIZE =
      new ConfigurationKey<>(
          "seconds-to-authorize",
          -1,
          "Login or registration deadline in seconds. Set to -1 to disable.");

  public static final ConfigurationKey<Integer> MAX_LOGIN_ATTEMPTS =
      new ConfigurationKey<>(
          "max-login-attempts", -1, "Kick after this many failed attempts. Set to -1 to disable.");

  public static final ConfigurationKey<Integer> MILLISECONDS_TO_EXPIRE_LOGIN_ATTEMPTS =
      new ConfigurationKey<>(
          "milliseconds-to-refresh-login-attempts",
          10000,
          "Time in milliseconds before the attempt counter resets.");

  public static final ConfigurationKey<List<String>> ALLOWED_COMMANDS_WHILE_UNAUTHORIZED =
      new ConfigurationKey<>(
          "allowed-commands-while-unauthorized",
          List.of(
              "login",
              "register",
              "2fa",
              "2faconfirm",
              "l",
              "log",
              "reg",
              "resetpassword",
              "confirmpasswordreset"),
          "Commands available before login, without leading slashes.");

  public static final ConfigurationKey<Boolean> HIDE_PLAYER_INVENTORY =
      new ConfigurationKey<>(
          "hide-player-inventory", true, "Hide inventory contents until authentication on Paper.");

  public static final ConfigurationKey<Boolean> USE_TITLES =
      new ConfigurationKey<>("use-titles", true, "Show login prompts as titles.");

  public static final ConfigurationKey<Boolean> USE_ACTION_BAR =
      new ConfigurationKey<>("use-action-bar", false, "Show login prompts in the action bar.");

  public static final ConfigurationKey<Integer> MILLISECONDS_TO_REFRESH_NOTIFICATION =
      new ConfigurationKey<>(
          "milliseconds-to-refresh-notification",
          10000,
          "Repeat login prompts after this many milliseconds. Set to -1 to disable.");

  public static final ConfigurationKey<Boolean> DEBUG =
      new ConfigurationKey<>("debug", false, "Log additional diagnostic information.");

  public static final ConfigurationKey<Boolean> STRICT_MAIN_THREAD_IO_CHECK =
      new ConfigurationKey<>(
          "strict-main-thread-io-check",
          false,
          "Throw an exception if NexAuth reports I/O on the main thread.");

  public static final ConfigurationKey<String> DATABASE_TYPE =
      new ConfigurationKey<>(
          "database.type",
          "nexauth-sqlite",
          "Choose nexauth-sqlite, nexauth-mysql (also MariaDB), or nexauth-postgresql.");

  public static final ConfigurationKey<Integer> DATABASE_TRANSIENT_RETRIES =
      new ConfigurationKey<>(
          "database.transient-retries", 0, "Retry temporary database failures this many times.");

  public static final ConfigurationKey<Integer> DATABASE_TRANSIENT_RETRY_DELAY_MS =
      new ConfigurationKey<>(
          "database.transient-retry-delay-ms", 250, "Milliseconds between database retries.");

  public static final ConfigurationKey<Boolean> TOTP_ENABLED =
      new ConfigurationKey<>(
          "totp.enabled",
          true,
          "Enable authenticator codes. Setting up a new account requires Protocolize for the QR"
              + " map.");

  public static final ConfigurationKey<String> TOTP_LABEL =
      new ConfigurationKey<>(
          "totp.label", "NexAuth Network", "Server name shown in the authenticator app.");

  public static final ConfigurationKey<Integer> TOTP_DELAY =
      new ConfigurationKey<>("totp.delay", 1000, "Milliseconds before showing the QR map.");

  public static final ConfigurationKey<Boolean> SECURITY_LOGIN_BACKOFF_ENABLED =
      new ConfigurationKey<>(
          "security.login.backoff.enabled",
          false,
          "Increase the delay after repeated wrong passwords.");

  public static final ConfigurationKey<Integer> SECURITY_LOGIN_BACKOFF_INITIAL_MS =
      new ConfigurationKey<>(
          "security.login.backoff.initial-ms", 1000, "Initial delay in milliseconds.");

  public static final ConfigurationKey<Integer> SECURITY_LOGIN_BACKOFF_MAX_MS =
      new ConfigurationKey<>(
          "security.login.backoff.max-ms", 30000, "Maximum delay in milliseconds.");

  public static final ConfigurationKey<Integer> SECURITY_LOGIN_BACKOFF_MULTIPLIER =
      new ConfigurationKey<>(
          "security.login.backoff.multiplier", 2, "Delay multiplier after each failure.");

  public static final ConfigurationKey<Boolean> SECURITY_LOGIN_LOCKOUT_ENABLED =
      new ConfigurationKey<>(
          "security.login.lockout.enabled",
          false,
          "Temporarily block repeated login attempts for the same account and IP.");

  public static final ConfigurationKey<Integer> SECURITY_LOGIN_LOCKOUT_THRESHOLD =
      new ConfigurationKey<>(
          "security.login.lockout.threshold", 10, "Failed attempts before a lockout.");

  public static final ConfigurationKey<Integer> SECURITY_LOGIN_LOCKOUT_DURATION_MS =
      new ConfigurationKey<>(
          "security.login.lockout.duration-ms", 300000, "Lockout duration in milliseconds.");

  public static final ConfigurationKey<Boolean> SECURITY_TOTP_ATTEMPT_LIMIT_ENABLED =
      new ConfigurationKey<>(
          "security.totp.attempt-limit-enabled", false, "Limit incorrect codes during 2FA setup.");

  public static final ConfigurationKey<Integer> SECURITY_TOTP_MAX_ATTEMPTS =
      new ConfigurationKey<>("security.totp.max-attempts", 5, "Allowed attempts in one window.");

  public static final ConfigurationKey<Integer> SECURITY_TOTP_ATTEMPT_WINDOW_MS =
      new ConfigurationKey<>(
          "security.totp.attempt-window-ms", 300000, "Length of the window in milliseconds.");

  public static final ConfigurationKey<Boolean> MAIL_ENABLED =
      new ConfigurationKey<>("mail.enabled", false, "Enable password recovery over SMTP.");

  public static final ConfigurationKey<String> MAIL_HOST =
      new ConfigurationKey<>("mail.host", "smtp.gmail.com", "SMTP server.");

  public static final ConfigurationKey<Integer> MAIL_PORT =
      new ConfigurationKey<>("mail.port", 587, "SMTP port.");

  public static final ConfigurationKey<String> MAIL_USERNAME =
      new ConfigurationKey<>("mail.username", "username", "SMTP login.");

  public static final ConfigurationKey<String> MAIL_PASSWORD =
      new ConfigurationKey<>(
          "mail.password", "password", "SMTP password. Use an app password if supported.");

  public static final ConfigurationKey<String> MAIL_SENDER =
      new ConfigurationKey<>("mail.sender", "NexAuth Network", "Sender name.");

  public static final ConfigurationKey<String> MAIL_EMAIL =
      new ConfigurationKey<>("mail.email", "email@something.com", "Sender email address.");

  public static final ConfigurationKey<String> FAILURE_POLICY_MODE =
      new ConfigurationKey<>(
          "failure-policy.mode", "HARD_FAIL", "Use HARD_FAIL, RETRY_THEN_DISABLE, or DEGRADE.");

  public static final ConfigurationKey<Boolean> MIGRATION_ON_NEXT_STARTUP =
      new ConfigurationKey<>(
          "migration.on-next-startup",
          false,
          "Import accounts from another database at startup. Disable after the import.");

  public static final ConfigurationKey<String> MIGRATION_TYPE =
      new ConfigurationKey<>(
          "migration.type",
          "authme-sqlite",
          "Source plugin and database. See"
              + " https://github.com/Xreatlabs/NexAuth/wiki/Database-Migration");

  public static final ConfigurationKey<String> MIGRATION_MYSQL_OLD_DATABASE_TABLE =
      new ConfigurationKey<>(
          "migration.old-database.mysql.table", "user-data", "Source table for MySQL imports.");

  public static final ConfigurationKey<String> MIGRATION_POSTGRESQL_OLD_DATABASE_TABLE =
      new ConfigurationKey<>(
          "migration.old-database.postgresql.table",
          "user-data",
          "Source table for PostgreSQL imports.");
}
