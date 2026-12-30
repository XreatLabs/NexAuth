/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.database.provider;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import xyz.xreatlabs.nexauth.api.database.connector.MySQLDatabaseConnector;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;

public class NexAuthMySQLDatabaseProvider extends NexAuthSQLDatabaseProvider {
  private volatile boolean caseInsensitive;

  public NexAuthMySQLDatabaseProvider(
      MySQLDatabaseConnector connector, AuthenticNexAuth<?, ?> plugin) {
    super(connector, plugin);
  }

  @Override
  protected List<String> getColumnNames(Connection connection) throws SQLException {
    try (var statement =
        connection.prepareStatement(
            "SELECT column_name AS name FROM INFORMATION_SCHEMA.COLUMNS WHERE"
                + " TABLE_NAME='librepremium_data' AND TABLE_SCHEMA=DATABASE()")) {
      return readColumn(statement, "name");
    }
  }

  @Override
  protected String getIgnoreSyntax() {
    return "IGNORE";
  }

  /**
   * MySQL's default collations ignore case, so the plain comparison finds the name through the
   * index of the column. Wrapping it in LOWER() would read the whole table instead.
   */
  @Override
  protected String matchName() {
    return caseInsensitive ? "last_nickname=?" : super.matchName();
  }

  @Override
  protected void prepareNameLookup(Connection connection) throws SQLException {
    try (var statement =
        connection.prepareStatement(
            "SELECT collation_name AS name FROM INFORMATION_SCHEMA.COLUMNS WHERE"
                + " TABLE_NAME='librepremium_data' AND TABLE_SCHEMA=DATABASE()"
                + " AND COLUMN_NAME='last_nickname'")) {
      caseInsensitive =
          readColumn(statement, "name").stream()
              .anyMatch(name -> name != null && name.endsWith("_ci"));
    }
  }
}
