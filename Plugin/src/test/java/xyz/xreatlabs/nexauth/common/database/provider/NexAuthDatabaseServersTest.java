/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.database.provider;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import xyz.xreatlabs.nexauth.api.crypto.HashedPassword;
import xyz.xreatlabs.nexauth.api.database.User;
import xyz.xreatlabs.nexauth.api.database.connector.SQLDatabaseConnector;
import xyz.xreatlabs.nexauth.api.util.ThrowableFunction;
import xyz.xreatlabs.nexauth.common.TestNexAuth;
import xyz.xreatlabs.nexauth.common.database.AuthenticUser;

/**
 * The same against real servers, which have to be started first. The variable lists them as {@code
 * <type>:<user>:<port>}, with the password "test" and an empty database "nexauth", whose table is
 * dropped:
 *
 * <pre>
 * docker run -d --rm -e MYSQL_ROOT_PASSWORD=test -e MYSQL_DATABASE=nexauth -p 127.0.0.1:23306:3306 mysql:8.4
 * docker run -d --rm -e POSTGRES_PASSWORD=test -e POSTGRES_DB=nexauth -p 127.0.0.1:25432:5432 postgres:16
 * NEXAUTH_TEST_DATABASES="mysql:root:23306 postgresql:postgres:25432" ./gradlew :Plugin:test
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "NEXAUTH_TEST_DATABASES", matches = ".+")
class NexAuthDatabaseServersTest {

  private static final String OLDEST_TABLE =
      "CREATE TABLE librepremium_data(uuid VARCHAR(255) NOT NULL PRIMARY KEY, premium_uuid"
          + " VARCHAR(255) UNIQUE, hashed_password VARCHAR(255), salt VARCHAR(255), algo"
          + " VARCHAR(255), last_nickname VARCHAR(255) NOT NULL%s, joined TIMESTAMP NULL"
          + " DEFAULT NULL, last_seen TIMESTAMP NULL DEFAULT NULL)";

  @TempDir Path folder;

  private TestNexAuth plugin;

  static Stream<String> servers() {
    return Stream.of(System.getenv("NEXAUTH_TEST_DATABASES").trim().split("\\s+"));
  }

  @AfterEach
  void tearDown() throws Exception {
    if (plugin != null) plugin.stop();
  }

  private void start(String server) throws Exception {
    if (plugin != null) plugin.stop();
    var parts = server.split(":");
    plugin =
        TestNexAuth.start(
            folder,
            """
            [database]
            type = "nexauth-%1$s"
            [database.properties.%1$s]
            host = "127.0.0.1"
            database = "nexauth"
            user = "%2$s"
            password = "test"
            port = %3$s
            """
                .formatted(parts[0], parts[1], parts[2]));
  }

  private <T> T query(ThrowableFunction<Connection, T, SQLException> query) {
    return ((SQLDatabaseConnector) plugin.getRuntimeDatabaseConnector()).runQuery(query);
  }

  private void execute(String... statements) {
    query(
        connection -> {
          try (var statement = connection.createStatement()) {
            for (var sql : statements) statement.execute(sql);
          }
          return null;
        });
  }

  private void startEmpty(String server) throws Exception {
    start(server);
    execute("DROP TABLE librepremium_data");
    start(server);
  }

  private static User user(String name) {
    var now = Timestamp.valueOf(LocalDateTime.of(2026, 12, 1, 12, 30));
    return new AuthenticUser(
        UUID.randomUUID(),
        UUID.randomUUID(),
        new HashedPassword("hash", "salt", "SHA-256"),
        name,
        now,
        now,
        "secret",
        "10.0.0.1",
        now,
        "lobby",
        "a@example.com");
  }

  @ParameterizedTest
  @MethodSource("servers")
  void storesUpdatesAndDeletesUsers(String server) throws Exception {
    startEmpty(server);
    var database = plugin.getDatabaseProvider();
    var user = user("Steve");
    database.insertUser(user);

    for (var found :
        List.of(
            database.getByUUID(user.getUuid()),
            database.getByName("sTEVE"),
            database.getByPremiumUUID(user.getPremiumUUID()),
            database.getByIP("10.0.0.1").iterator().next())) {
      assertEquals(user.getUuid(), found.getUuid());
      assertEquals("Steve", found.getLastNickname());
      assertEquals(user.getHashedPassword(), found.getHashedPassword());
      assertEquals(user.getJoinDate(), found.getJoinDate());
      assertEquals(user.getLastAuthentication(), found.getLastAuthentication());
      assertEquals("a@example.com", found.getEmail());
    }
    assertThrows(RuntimeException.class, () -> database.insertUser(user("STEVE")));

    user.setHashedPassword(null);
    user.setPremiumUUID(null);
    user.setLastNickname("Alex");
    database.updateUser(user);
    assertNull(database.getByName("Steve"));
    assertNull(database.getByName("alex").getHashedPassword());

    var newer = Timestamp.valueOf(user.getLastSeen().toLocalDateTime().plusHours(1));
    database.updateLastSeen(user.getUuid(), newer);
    database.updateLastSeen(user.getUuid(), user.getLastSeen());
    database.updateLastServer(user.getUuid(), "second");
    var current = database.getByUUID(user.getUuid());
    assertEquals(newer, current.getLastSeen());
    assertEquals("second", current.getLastServer());
    assertEquals(user.getHashedPassword(), current.getHashedPassword());
    assertEquals(user.getLastNickname(), current.getLastNickname());

    database.deleteUser(user);
    assertNull(database.getByUUID(user.getUuid()));
  }

  @ParameterizedTest
  @MethodSource("servers")
  void importsManyUsersAndFindsThemByIndex(String server) throws Exception {
    startEmpty(server);
    var database = plugin.getDatabaseProvider();
    database.insertUser(user("Player7"));
    var users = new ArrayList<User>();
    for (int i = 0; i < 2500; i++) users.add(user("Player" + i));
    database.insertUsers(users);
    assertEquals(2500, database.getAllUsers().size());
    assertEquals("Player2499", database.getByName("pLAYER2499").getLastNickname());

    if (server.startsWith("mysql")) {
      execute("ANALYZE TABLE librepremium_data");
    } else {
      execute("ANALYZE librepremium_data");
    }
    var plan =
        query(
            connection -> {
              var condition =
                  server.startsWith("mysql")
                      ? "last_nickname='player2499'"
                      : "LOWER(last_nickname)=LOWER('player2499')";
              var lines = new StringBuilder();
              try (var statement = connection.createStatement();
                  var result =
                      statement.executeQuery(
                          "EXPLAIN SELECT * FROM librepremium_data WHERE " + condition)) {
                while (result.next()) {
                  for (int i = 1; i <= result.getMetaData().getColumnCount(); i++)
                    lines.append(result.getString(i)).append(' ');
                }
              }
              return lines.toString().toLowerCase(Locale.ROOT);
            });
    assertTrue(plan.contains("last_nickname"), plan);
  }

  @ParameterizedTest
  @MethodSource("servers")
  void upgradesTheOldestTable(String server) throws Exception {
    // Without a unique name, two accounts can differ in case only whatever the collation.
    for (var unique : List.of(" UNIQUE", "")) {
      startEmpty(server);
      var insert = "INSERT INTO librepremium_data(uuid, last_nickname) VALUES ('%s', '%s')";
      execute(
          "DROP TABLE librepremium_data",
          OLDEST_TABLE.formatted(unique),
          insert.formatted(UUID.randomUUID(), "Steve"));
      if (unique.isEmpty()) execute(insert.formatted(UUID.randomUUID(), "STEVE"));

      // Twice, since the second start finds everything in place already.
      for (int i = 0; i < 2; i++) {
        start(server);
        var database = plugin.getDatabaseProvider();
        assertEquals(unique.isEmpty() ? 2 : 1, database.getAllUsers().size());
        assertNotNull(database.getByName("steve"));
      }
      plugin.getDatabaseProvider().insertUser(user("Alex"));
      assertEquals("lobby", plugin.getDatabaseProvider().getByName("alex").getLastServer());
    }
  }
}
