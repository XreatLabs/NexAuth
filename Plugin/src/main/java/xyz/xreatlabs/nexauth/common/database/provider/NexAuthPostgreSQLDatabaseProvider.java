/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.database.provider;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import xyz.xreatlabs.nexauth.api.database.connector.PostgreSQLDatabaseConnector;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;

public class NexAuthPostgreSQLDatabaseProvider extends NexAuthSQLDatabaseProvider {
  public NexAuthPostgreSQLDatabaseProvider(
      PostgreSQLDatabaseConnector connector, AuthenticNexAuth<?, ?> plugin) {
    super(connector, plugin);
  }

  @Override
  protected List<String> getColumnNames(Connection connection) throws SQLException {
    try (var statement =
        connection.prepareStatement(
            "SELECT column_name FROM INFORMATION_SCHEMA.COLUMNS WHERE"
                + " TABLE_NAME='librepremium_data' AND TABLE_SCHEMA=current_schema()")) {
      return readColumn(statement, "column_name");
    }
  }

  @Override
  protected String getIgnoreSuffix() {
    return " ON CONFLICT DO NOTHING";
  }
}
