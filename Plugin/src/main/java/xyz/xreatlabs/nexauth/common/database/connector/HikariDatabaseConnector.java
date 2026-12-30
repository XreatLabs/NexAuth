/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.database.connector;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import xyz.xreatlabs.nexauth.api.database.connector.SQLDatabaseConnector;
import xyz.xreatlabs.nexauth.api.util.ThrowableFunction;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.config.ConfigurationKeys;

/** What all SQL databases have in common: a connection pool, and retries when it runs dry. */
abstract class HikariDatabaseConnector extends AuthenticDatabaseConnector<SQLException, Connection>
    implements SQLDatabaseConnector {

  /** Filled in by the subclass before {@link #connect()}. */
  protected final HikariConfig hikariConfig = new HikariConfig();

  private HikariDataSource dataSource;

  protected HikariDatabaseConnector(AuthenticNexAuth<?, ?> plugin, String prefix) {
    super(plugin, prefix);
  }

  @Override
  public void connect() throws SQLException {
    dataSource = new HikariDataSource(hikariConfig);
    connected = true;
    obtainInterface().close(); // Verify connection
  }

  @Override
  public void disconnect() throws SQLException {
    connected = false;
    if (dataSource != null) {
      dataSource.close();
    }
  }

  @Override
  public Connection obtainInterface() throws SQLException, IllegalStateException {
    if (!connected()) throw new IllegalStateException("Not connected to the database!");
    return dataSource.getConnection();
  }

  /**
   * Runs the query, retrying while no connection can be obtained.
   *
   * @throws DatabaseUnavailableException when the retries are used up. It must not look like an
   *     empty result, which would make a registered player appear to be a new one.
   */
  @Override
  public <V> V runQuery(ThrowableFunction<Connection, V, SQLException> function)
      throws IllegalStateException {
    var configuration = plugin.getConfiguration();
    int retries = Math.max(0, configuration.get(ConfigurationKeys.DATABASE_TRANSIENT_RETRIES));
    int delay = Math.max(0, configuration.get(ConfigurationKeys.DATABASE_TRANSIENT_RETRY_DELAY_MS));

    for (int attempt = 0; ; attempt++) {
      try (var connection = obtainInterface()) {
        return function.apply(connection);
      } catch (SQLTransientConnectionException e) {
        if (attempt < retries && sleep(delay)) continue;

        plugin.handleFailurePolicy(
            "!! LOST CONNECTION TO THE DATABASE, FAILURE POLICY TRIGGERED !!",
            e,
            1,
            () ->
                plugin
                    .getLogger()
                    .error(
                        "Database operations are unavailable due to transient connection"
                            + " failures"));
        throw new DatabaseUnavailableException(e);
      } catch (SQLException e) {
        throw new RuntimeException(e);
      }
    }
  }

  /** Returns false when the thread was interrupted, which means it should stop. */
  private static boolean sleep(int millis) {
    try {
      Thread.sleep(millis);
      return true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }
}
