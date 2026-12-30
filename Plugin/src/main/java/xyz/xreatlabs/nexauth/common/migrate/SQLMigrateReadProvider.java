/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.migrate;

import java.sql.ResultSet;
import java.sql.SQLException;
import xyz.xreatlabs.nexauth.api.Logger;
import xyz.xreatlabs.nexauth.api.database.connector.SQLDatabaseConnector;
import xyz.xreatlabs.nexauth.api.util.ThrowableFunction;

public abstract class SQLMigrateReadProvider extends MigrateReadProvider {

  protected final String tableName;
  protected final Logger logger;
  protected final SQLDatabaseConnector connector;

  public SQLMigrateReadProvider(String tableName, Logger logger, SQLDatabaseConnector connector) {
    this.tableName = tableName;
    this.logger = logger;
    this.connector = connector;
  }

  protected final <T> T readRows(String sql, ThrowableFunction<ResultSet, T, SQLException> read) {
    return connector.runQuery(
        connection -> {
          try (var statement = connection.prepareStatement(sql);
              var rows = statement.executeQuery()) {
            return read.apply(rows);
          }
        });
  }
}
