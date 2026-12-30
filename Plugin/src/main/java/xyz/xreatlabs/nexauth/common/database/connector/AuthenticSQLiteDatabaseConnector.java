/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.database.connector;

import xyz.xreatlabs.nexauth.api.database.connector.SQLiteDatabaseConnector;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.config.key.ConfigurationKey;

public class AuthenticSQLiteDatabaseConnector extends HikariDatabaseConnector
    implements SQLiteDatabaseConnector {

  public AuthenticSQLiteDatabaseConnector(AuthenticNexAuth<?, ?> plugin, String prefix) {
    super(plugin, prefix);

    hikariConfig.setPoolName("NexAuth SQLite Pool");
    hikariConfig.setDriverClassName("org.sqlite.JDBC");
    hikariConfig.setMaxLifetime(60000);
    // Nothing between here and a file closes idle connections.
    hikariConfig.setKeepaliveTime(0);
    // One writer at a time: wait for the others instead of failing.
    hikariConfig.addDataSourceProperty("busy_timeout", "10000");

    hikariConfig.setJdbcUrl(
        "jdbc:sqlite:" + plugin.getDataFolder().getAbsolutePath() + "/" + get(Configuration.PATH));
  }

  public static final class Configuration {
    public static final ConfigurationKey<String> PATH =
        new ConfigurationKey<>(
            "path", "user-data.db", "Path to SQLite database file. Relative to plugin datafolder.");
  }
}
