/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.database.connector;

import java.sql.SQLException;
import xyz.xreatlabs.nexauth.api.database.connector.MySQLDatabaseConnector;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.config.key.ConfigurationKey;
import xyz.xreatlabs.nexauth.common.util.GeneralUtil;

public class AuthenticMySQLDatabaseConnector extends HikariDatabaseConnector
    implements MySQLDatabaseConnector {

  private static final String KEY_RETRIEVAL = "allowPublicKeyRetrieval";

  public AuthenticMySQLDatabaseConnector(AuthenticNexAuth<?, ?> plugin, String prefix) {
    super(plugin, prefix);

    hikariConfig.setPoolName("NexAuth MySQL Pool");
    hikariConfig.setDriverClassName("xyz.xreatlabs.nexauth.lib.mariadb.jdbc.Driver");
    hikariConfig.addDataSourceProperty("cachePrepStmts", "true");
    hikariConfig.addDataSourceProperty("prepStmtCacheSize", "250");
    hikariConfig.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
    hikariConfig.setUsername(get(Configuration.USER));
    hikariConfig.setPassword(get(Configuration.PASSWORD));
    hikariConfig.setJdbcUrl(
        get(Configuration.JDBC_URL)
            .replace("%host%", get(Configuration.HOST))
            .replace("%port%", String.valueOf(get(Configuration.PORT)))
            .replace("%database%", get(Configuration.NAME)));
    hikariConfig.setMaxLifetime(get(Configuration.MAX_LIFE_TIME));

    // MySQL 8 wants the password encrypted with a key the driver only fetches if told to, since
    // someone in between could send their own. Nobody is in between on the same machine.
    if (isLoopback(get(Configuration.HOST)) && !hikariConfig.getJdbcUrl().contains(KEY_RETRIEVAL)) {
      hikariConfig.addDataSourceProperty(KEY_RETRIEVAL, "true");
    }
  }

  static boolean isLoopback(String host) {
    return host.equalsIgnoreCase("localhost")
        || host.equals("::1")
        || host.equals("[::1]")
        || host.matches("127(\\.\\d{1,3}){3}");
  }

  @Override
  public void connect() throws SQLException {
    try {
      super.connect();
    } catch (RuntimeException | SQLException e) {
      var message = GeneralUtil.getFurthestCause(e).getMessage();
      if (message == null || !message.contains("RSA public key")) throw e;

      var explained =
          new SQLException(
              "MySQL only accepts the password over a secure connection. Add &sslMode=verify-full"
                  + " to jdbc-url (or &sslMode=trust, which does not check the certificate). In a"
                  + " network you trust, &"
                  + KEY_RETRIEVAL
                  + "=true works without TLS");
      explained.addSuppressed(e);
      throw explained;
    }
  }

  public static final class Configuration {

    public static final ConfigurationKey<String> HOST =
        new ConfigurationKey<>("host", "localhost", "The host of the database.");

    public static final ConfigurationKey<String> NAME =
        new ConfigurationKey<>("database", "nexauth", "The name of the database.");

    public static final ConfigurationKey<String> PASSWORD =
        new ConfigurationKey<>("password", "", "The password of the database.");

    public static final ConfigurationKey<Integer> PORT =
        new ConfigurationKey<>("port", 3306, "The port of the database.");

    public static final ConfigurationKey<String> USER =
        new ConfigurationKey<>("user", "root", "The user of the database.");

    public static final ConfigurationKey<Integer> MAX_LIFE_TIME =
        new ConfigurationKey<>(
            "max-life-time",
            600000,
            "The maximum lifetime of a database connection in milliseconds. Don't touch this if you"
                + " don't know what you're doing.");

    public static final ConfigurationKey<String> JDBC_URL =
        new ConfigurationKey<>(
            "jdbc-url",
            "jdbc:mariadb://%host%:%port%/%database%?autoReconnect=true&zeroDateTimeBehavior=convertToNull",
            "The JDBC URL of the database. Don't touch this if you don't know what you're doing."
                + " (Using jdbc:mariadb also works for pure mysql)");
  }
}
