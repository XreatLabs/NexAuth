/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.database.provider;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.xreatlabs.nexauth.api.crypto.HashedPassword;
import xyz.xreatlabs.nexauth.api.database.User;
import xyz.xreatlabs.nexauth.api.database.connector.SQLDatabaseConnector;
import xyz.xreatlabs.nexauth.api.util.ThrowableFunction;
import xyz.xreatlabs.nexauth.common.TestNexAuth;
import xyz.xreatlabs.nexauth.common.database.AuthenticUser;
import xyz.xreatlabs.nexauth.common.database.connector.DatabaseUnavailableException;
import xyz.xreatlabs.nexauth.common.migrate.AuthMeSQLMigrateReadProvider;

class NexAuthSQLiteDatabaseProviderTest {

  @TempDir Path folder;

  private TestNexAuth plugin;

  @AfterEach
  void tearDown() throws Exception {
    if (plugin != null) plugin.stop();
  }

  private static User user(String name) {
    var now = Timestamp.valueOf(LocalDateTime.now().withNano(0));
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

  @Test
  void storesUpdatesAndDeletesUsers() throws Exception {
    plugin = TestNexAuth.start(folder);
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
      assertEquals(user.getPremiumUUID(), found.getPremiumUUID());
      assertEquals("Steve", found.getLastNickname());
      assertEquals(user.getHashedPassword(), found.getHashedPassword());
      assertEquals(user.getJoinDate(), found.getJoinDate());
      assertEquals(user.getLastSeen(), found.getLastSeen());
      assertEquals(user.getLastAuthentication(), found.getLastAuthentication());
      assertEquals("secret", found.getSecret());
      assertEquals("lobby", found.getLastServer());
      assertEquals("a@example.com", found.getEmail());
    }

    user.setHashedPassword(null);
    user.setPremiumUUID(null);
    user.setLastNickname("Alex");
    database.updateUser(user);
    assertNull(database.getByName("Steve"));
    var updated = database.getByName("alex");
    assertNull(updated.getHashedPassword());
    assertNull(updated.getPremiumUUID());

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
    assertTrue(database.getByIP("10.0.0.1").isEmpty());
  }

  @Test
  void importsAnAuthMeAccountAndReleasesTheSourceTable() throws Exception {
    plugin = TestNexAuth.start(folder);
    var connector = (SQLDatabaseConnector) plugin.getRuntimeDatabaseConnector();
    connector.runQuery(
        connection -> {
          try (var statement = connection.createStatement()) {
            statement.execute(
                "CREATE TABLE authme(realname TEXT, password TEXT, regdate INTEGER, lastlogin"
                    + " INTEGER)");
            statement.execute("INSERT INTO authme VALUES('Steve', '$SHA$salt$hash', 1000, 2000)");
          }
        });

    var source = new AuthMeSQLMigrateReadProvider("authme", plugin.getLogger(), connector);
    plugin.migrate(source, plugin.getDatabaseProvider());
    var imported = plugin.getDatabaseProvider().getByName("Steve");
    assertEquals(new HashedPassword("hash", "salt", "SHA-256"), imported.getHashedPassword());
    assertEquals(new Timestamp(2000), imported.getLastSeen());
    connector.runQuery(
        connection -> {
          try (var statement = connection.createStatement()) {
            statement.execute("DROP TABLE authme");
          }
        });
  }

  @Test
  void importsManyUsersAndSkipsExistingOnes() throws Exception {
    plugin = TestNexAuth.start(folder);
    var database = plugin.getDatabaseProvider();
    database.insertUser(user("Player7"));
    var users = new ArrayList<User>();
    for (int i = 0; i < 2500; i++) users.add(user("Player" + i));

    database.insertUsers(users);
    database.insertUsers(List.of());

    assertEquals(2500, database.getAllUsers().size());
  }

  @Test
  void looksNamesUpThroughAnIndex() throws Exception {
    plugin = TestNexAuth.start(folder);
    var plan =
        ((SQLDatabaseConnector) plugin.getRuntimeDatabaseConnector())
            .runQuery(
                (ThrowableFunction<Connection, String, SQLException>)
                    connection -> {
                      try (var statement = connection.createStatement();
                          var result =
                              statement.executeQuery(
                                  "EXPLAIN QUERY PLAN SELECT * FROM librepremium_data WHERE"
                                      + " LOWER(last_nickname)=LOWER('Steve')")) {
                        result.next();
                        return result.getString("detail");
                      }
                    });
    assertTrue(plan.contains("last_nickname_lower_index"), plan);
  }

  @Test
  void namesThatDifferInCaseOnlyCannotBothRegister() throws Exception {
    plugin = TestNexAuth.start(folder);
    var database = plugin.getDatabaseProvider();
    database.insertUser(user("Steve"));
    assertThrows(RuntimeException.class, () -> database.insertUser(user("STEVE")));
  }

  @Test
  void upgradesTheOldestTableEvenWithNamesThatDifferInCaseOnly() throws Exception {
    try (var connection =
            DriverManager.getConnection("jdbc:sqlite:" + folder.resolve("user-data.db"));
        var statement = connection.createStatement()) {
      statement.executeUpdate(
          "CREATE TABLE librepremium_data(uuid VARCHAR(255) NOT NULL PRIMARY KEY, premium_uuid"
              + " VARCHAR(255) UNIQUE, hashed_password VARCHAR(255), salt VARCHAR(255), algo"
              + " VARCHAR(255), last_nickname VARCHAR(255) NOT NULL UNIQUE, joined TIMESTAMP NULL"
              + " DEFAULT NULL, last_seen TIMESTAMP NULL DEFAULT NULL)");
      for (var name : List.of("Steve", "STEVE")) {
        statement.executeUpdate(
            "INSERT INTO librepremium_data(uuid, last_nickname) VALUES ('%s', '%s')"
                .formatted(UUID.randomUUID(), name));
      }
    }

    // Twice, since the second start finds everything in place already.
    for (int i = 0; i < 2; i++) {
      plugin = TestNexAuth.start(folder);
      assertEquals(2, plugin.getDatabaseProvider().getAllUsers().size());
      assertNotNull(plugin.getDatabaseProvider().getByName("steve"));
      plugin.stop();
    }
    plugin = null;
  }

  @Test
  void anUnreachableDatabaseIsAnErrorAndNotAnEmptyResult() throws Exception {
    plugin =
        TestNexAuth.start(
            folder,
            "failure-policy.mode='DEGRADE'",
            "database.transient-retries=2",
            "database.transient-retry-delay-ms=1");
    var connector = (SQLDatabaseConnector) plugin.getRuntimeDatabaseConnector();
    var attempts = new AtomicInteger();
    ThrowableFunction<Connection, Object, SQLException> unreachable =
        connection -> {
          attempts.incrementAndGet();
          throw new SQLTransientConnectionException("no connection");
        };

    assertThrows(DatabaseUnavailableException.class, () -> connector.runQuery(unreachable));
    assertEquals(3, attempts.get());

    attempts.set(0);
    ThrowableFunction<Connection, String, SQLException> recovers =
        connection -> {
          if (attempts.incrementAndGet() < 3) throw new SQLTransientConnectionException();
          return "back";
        };
    assertEquals("back", connector.runQuery(recovers));
  }
}
