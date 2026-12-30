/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.database.provider;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;
import xyz.xreatlabs.nexauth.api.crypto.HashedPassword;
import xyz.xreatlabs.nexauth.api.database.User;
import xyz.xreatlabs.nexauth.api.database.connector.SQLDatabaseConnector;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.database.AuthenticDatabaseProvider;
import xyz.xreatlabs.nexauth.common.database.AuthenticUser;

public abstract class NexAuthSQLDatabaseProvider
    extends AuthenticDatabaseProvider<SQLDatabaseConnector> {

  /** Rows sent at once when importing users, to stay below the databases' packet limits. */
  private static final int BATCH_SIZE = 1000;

  private static final String COLUMNS =
      "(uuid, premium_uuid, hashed_password, salt, algo, last_nickname, joined, last_seen, secret,"
          + " ip, last_authentication, last_server, email)"
          + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

  /** Columns that did not exist in the first version of the table. */
  private static final Map<String, String> ADDED_COLUMNS =
      new TreeMap<>(
          Map.of(
              "secret", "VARCHAR(255)",
              "ip", "VARCHAR(255)",
              "last_authentication", "TIMESTAMP",
              "last_server", "VARCHAR(255)",
              "email", "VARCHAR(255)"));

  public NexAuthSQLDatabaseProvider(SQLDatabaseConnector connector, AuthenticNexAuth<?, ?> plugin) {
    super(connector, plugin);
  }

  /** Sets the parameters of a statement. */
  @FunctionalInterface
  private interface Parameters {
    void set(PreparedStatement statement) throws SQLException;
  }

  private Collection<User> find(String sql, Parameters parameters) {
    plugin.reportMainThread();
    return connector.runQuery(
        connection -> {
          try (var statement = connection.prepareStatement(sql)) {
            parameters.set(statement);
            try (var result = statement.executeQuery()) {
              var users = new ArrayList<User>();
              User user;
              while ((user = getUserFromResult(result)) != null) {
                users.add(user);
              }
              return users;
            }
          }
        });
  }

  private User findFirst(String sql, String parameter) {
    plugin.reportMainThread();
    return connector.runQuery(
        connection -> {
          try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, parameter);
            try (var result = statement.executeQuery()) {
              return getUserFromResult(result);
            }
          }
        });
  }

  private void update(String sql, Parameters parameters) {
    plugin.reportMainThread();
    connector.runQuery(
        connection -> {
          try (var statement = connection.prepareStatement(sql)) {
            parameters.set(statement);
            statement.executeUpdate();
          }
        });
  }

  protected static void execute(Connection connection, String sql) throws SQLException {
    try (var statement = connection.createStatement()) {
      statement.executeUpdate(sql);
    }
  }

  @Override
  public Collection<User> getByIP(String ip) {
    return find("SELECT * FROM librepremium_data WHERE ip=?", ps -> ps.setString(1, ip));
  }

  @Override
  public User getByName(String name) {
    return findFirst("SELECT * FROM librepremium_data WHERE " + matchName(), name);
  }

  /** Condition that finds the nickname given as the parameter, ignoring case. */
  protected String matchName() {
    return "LOWER(last_nickname)=LOWER(?)";
  }

  @Override
  public Collection<User> getAllUsers() {
    return find("SELECT * FROM librepremium_data", ps -> {});
  }

  @Override
  public User getByUUID(UUID uuid) {
    return findFirst("SELECT * FROM librepremium_data WHERE uuid=?", uuid.toString());
  }

  @Override
  public User getByPremiumUUID(UUID uuid) {
    return findFirst("SELECT * FROM librepremium_data WHERE premium_uuid=?", uuid.toString());
  }

  @Nullable
  private User getUserFromResult(ResultSet rs) throws SQLException {
    if (rs.next()) {
      var id = UUID.fromString(rs.getString("uuid"));
      var premiumUUID = rs.getString("premium_uuid");
      var hashedPassword = rs.getString("hashed_password");
      var salt = rs.getString("salt");
      var algo = rs.getString("algo");
      var lastNickname = rs.getString("last_nickname");
      var joinDate = rs.getTimestamp("joined");
      var lastSeen = rs.getTimestamp("last_seen");

      return new AuthenticUser(
          id,
          premiumUUID == null ? null : UUID.fromString(premiumUUID),
          hashedPassword == null ? null : new HashedPassword(hashedPassword, salt, algo),
          lastNickname,
          joinDate,
          lastSeen,
          rs.getString("secret"),
          rs.getString("ip"),
          rs.getTimestamp("last_authentication"),
          rs.getString("last_server"),
          rs.getString("email"));
    } else return null;
  }

  @Override
  public void insertUser(User user) {
    update("INSERT INTO librepremium_data" + COLUMNS, ps -> insertToStatement(ps, user));
  }

  @Override
  public void insertUsers(Collection<User> users) {
    if (users.isEmpty()) return;
    plugin.reportMainThread();
    connector.runQuery(
        connection -> {
          var sql =
              "INSERT "
                  + getIgnoreSyntax()
                  + " INTO librepremium_data"
                  + COLUMNS
                  + getIgnoreSuffix();
          // Otherwise every single row is flushed to the disk. The pool undoes this on return.
          connection.setAutoCommit(false);
          try (var ps = connection.prepareStatement(sql)) {
            int pending = 0;
            for (User user : users) {
              insertToStatement(ps, user);
              ps.addBatch();
              if (++pending % BATCH_SIZE == 0) {
                ps.executeBatch();
                connection.commit();
              }
            }
            ps.executeBatch();
            connection.commit();
          }
        });
  }

  private void insertToStatement(PreparedStatement ps, User user) throws SQLException {
    ps.setString(1, user.getUuid().toString());
    ps.setString(2, user.getPremiumUUID() == null ? null : user.getPremiumUUID().toString());
    ps.setString(3, user.getHashedPassword() == null ? null : user.getHashedPassword().hash());
    ps.setString(4, user.getHashedPassword() == null ? null : user.getHashedPassword().salt());
    ps.setString(5, user.getHashedPassword() == null ? null : user.getHashedPassword().algo());
    ps.setString(6, user.getLastNickname());
    ps.setTimestamp(7, user.getJoinDate());
    ps.setTimestamp(8, user.getLastSeen());
    ps.setString(9, user.getSecret());
    ps.setString(10, user.getIp());
    ps.setTimestamp(11, user.getLastAuthentication());
    ps.setString(12, user.getLastServer());
    ps.setString(13, user.getEmail());
  }

  @Override
  public void updateLastSeen(UUID uuid, Timestamp time) {
    update(
        "UPDATE librepremium_data SET last_seen=? WHERE uuid=? AND (last_seen IS NULL OR"
            + " last_seen<?)",
        ps -> {
          ps.setTimestamp(1, time);
          ps.setString(2, uuid.toString());
          ps.setTimestamp(3, time);
        });
  }

  @Override
  public void updateLastServer(UUID uuid, String server) {
    update(
        "UPDATE librepremium_data SET last_server=? WHERE uuid=?",
        ps -> {
          ps.setString(1, server);
          ps.setString(2, uuid.toString());
        });
  }

  @Override
  public void updateUser(User user) {
    var password = user.getHashedPassword();
    update(
        "UPDATE librepremium_data SET premium_uuid=?, hashed_password=?, salt=?, algo=?,"
            + " last_nickname=?, joined=?, last_seen=?, secret=?, ip=?, last_authentication=?,"
            + " last_server=?, email=? WHERE uuid=?",
        ps -> {
          ps.setString(1, user.getPremiumUUID() == null ? null : user.getPremiumUUID().toString());
          ps.setString(2, password == null ? null : password.hash());
          ps.setString(3, password == null ? null : password.salt());
          ps.setString(4, password == null ? null : password.algo());
          ps.setString(5, user.getLastNickname());
          ps.setTimestamp(6, user.getJoinDate());
          ps.setTimestamp(7, user.getLastSeen());
          ps.setString(8, user.getSecret());
          ps.setString(9, user.getIp());
          ps.setTimestamp(10, user.getLastAuthentication());
          ps.setString(11, user.getLastServer());
          ps.setString(12, user.getEmail());
          ps.setString(13, user.getUuid().toString());
        });
  }

  @Override
  public void deleteUser(User user) {
    update(
        "DELETE FROM librepremium_data WHERE uuid=?",
        ps -> ps.setString(1, user.getUuid().toString()));
  }

  @Override
  public void validateSchema() {
    connector.runQuery(
        connection -> {
          execute(
              connection,
              "CREATE TABLE IF NOT EXISTS librepremium_data("
                  + "uuid VARCHAR(255) NOT NULL PRIMARY KEY,"
                  + "premium_uuid VARCHAR(255) UNIQUE,"
                  + "hashed_password VARCHAR(255),"
                  + "salt VARCHAR(255),"
                  + "algo VARCHAR(255),"
                  + "last_nickname VARCHAR(255) NOT NULL UNIQUE,"
                  + "joined TIMESTAMP NULL DEFAULT NULL,"
                  + "last_seen TIMESTAMP NULL DEFAULT NULL,"
                  + "last_server VARCHAR(255)"
                  + ")");

          var columns = getColumnNames(connection);
          for (var added : ADDED_COLUMNS.entrySet()) {
            if (!columns.contains(added.getKey())) {
              execute(
                  connection,
                  "ALTER TABLE librepremium_data ADD COLUMN %s %s NULL DEFAULT NULL"
                      .formatted(added.getKey(), added.getValue()));
            }
          }

          createIndex(connection, "UNIQUE", "premium_uuid_index", "premium_uuid");
          createIndex(connection, "UNIQUE", "last_nickname_index", "last_nickname");
          createIndex(connection, "", "ip_index", "ip");
          prepareNameLookup(connection);
        });
  }

  /**
   * Makes {@link #matchName()} use an index, since every join looks a name up. Being unique, the
   * index also keeps two accounts from differing in case only.
   */
  protected void prepareNameLookup(Connection connection) throws SQLException {
    var name = "last_nickname_lower_index";
    if (!createIndex(connection, "UNIQUE", name, "LOWER(last_nickname)")
        && !createIndex(connection, "", name, "LOWER(last_nickname)")) {
      plugin.getLogger().warn("Could not create an index for nicknames, joining may be slow");
    }
  }

  /**
   * Creates an index unless there is one with this name already.
   *
   * @return false if it cannot be created, for example because existing rows are not unique
   */
  protected boolean createIndex(Connection connection, String kind, String name, String columns)
      throws SQLException {
    if (getIndexNames(connection).contains(name)) return true;
    try {
      execute(
          connection, "CREATE %s INDEX %s ON librepremium_data(%s)".formatted(kind, name, columns));
      return true;
    } catch (SQLException e) {
      plugin.getLogger().debug("Could not create index " + name, e);
      return false;
    }
  }

  private static Set<String> getIndexNames(Connection connection) throws SQLException {
    var names = new HashSet<String>();
    try (var indexes =
        connection
            .getMetaData()
            .getIndexInfo(
                connection.getCatalog(),
                connection.getSchema(),
                "librepremium_data",
                false,
                true)) {
      while (indexes.next()) {
        var name = indexes.getString("INDEX_NAME");
        if (name != null) names.add(name.toLowerCase(Locale.ROOT));
      }
    }
    return names;
  }

  protected static List<String> readColumn(PreparedStatement statement, String column)
      throws SQLException {
    var values = new ArrayList<String>();
    try (var result = statement.executeQuery()) {
      while (result.next()) {
        values.add(result.getString(column));
      }
    }
    return values;
  }

  protected abstract List<String> getColumnNames(Connection connection) throws SQLException;

  protected String getIgnoreSyntax() {
    return "";
  }

  protected String getIgnoreSuffix() {
    return "";
  }
}
