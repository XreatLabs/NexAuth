/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.listener;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import xyz.xreatlabs.nexauth.api.crypto.HashedPassword;
import xyz.xreatlabs.nexauth.api.database.ReadWriteDatabaseProvider;
import xyz.xreatlabs.nexauth.api.database.User;
import xyz.xreatlabs.nexauth.api.event.events.AuthenticatedEvent.AuthenticationReason;
import xyz.xreatlabs.nexauth.api.premium.PremiumUser;
import xyz.xreatlabs.nexauth.api.provider.NexAuthProvider;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.TestNexAuth;
import xyz.xreatlabs.nexauth.common.TestNexAuth.TestPlayer;
import xyz.xreatlabs.nexauth.common.authorization.ProfileConflictResolutionStrategy;
import xyz.xreatlabs.nexauth.common.database.AuthenticUser;
import xyz.xreatlabs.nexauth.common.event.events.AuthenticPasswordChangeEvent;
import xyz.xreatlabs.nexauth.common.premium.AuthenticPremiumProvider;

/** Who gets in, and above all who does not, with a real database behind it. */
class AuthenticListenersTest {

  private static final String IP = "10.0.0.1";

  @TempDir Path folder;

  private TestNexAuth plugin;
  private Listeners listeners;
  private PremiumUser premiumLookup;

  private static final class Listeners extends AuthenticListeners<TestNexAuth, TestPlayer, String> {
    private boolean verified = true;

    private Listeners(TestNexAuth plugin) {
      super(plugin);
    }

    @Override
    protected boolean isPremiumVerified(TestPlayer player) {
      return verified;
    }
  }

  @BeforeEach
  void setUp() throws Exception {
    start("session-timeout=3600");
  }

  private void start(String... settings) throws Exception {
    if (plugin != null) plugin.stop();
    plugin = TestNexAuth.start(folder, settings);
    listeners = new Listeners(plugin);

    var premium = new AuthenticPremiumProvider(plugin);
    var fetchers = AuthenticPremiumProvider.class.getDeclaredField("fetchers");
    fetchers.setAccessible(true);
    @SuppressWarnings("unchecked")
    var list =
        (List<
                xyz.xreatlabs.nexauth.api.util.ThrowableFunction<
                    String, PremiumUser, xyz.xreatlabs.nexauth.api.premium.PremiumException>>)
            fetchers.get(premium);
    list.clear();
    list.add(name -> premiumLookup);
    var field = AuthenticNexAuth.class.getDeclaredField("premiumProvider");
    field.setAccessible(true);
    field.set(plugin, premium);
  }

  @AfterEach
  void tearDown() throws Exception {
    plugin.stop();
  }

  private User account(String name, UUID premium, boolean registered) {
    var now = Timestamp.valueOf(LocalDateTime.now());
    var user =
        new AuthenticUser(
            UUID.randomUUID(),
            premium,
            registered ? new HashedPassword("00", "salt", "SHA-256") : null,
            name,
            now,
            now,
            null,
            IP,
            null,
            null,
            null);
    plugin.getDatabaseProvider().insertUser(user);
    return user;
  }

  private static TestPlayer player(User user) {
    return new TestPlayer(user.getUuid(), user.getLastNickname(), IP);
  }

  private boolean authorized(TestPlayer player) {
    return plugin.getAuthorizationProvider().isAuthorized(player);
  }

  private PreLoginResult preLogin(String name) throws Exception {
    return listeners.onPreLogin(name, InetAddress.getByName(IP));
  }

  private static String text(PreLoginResult result) {
    return PlainTextComponentSerializer.plainText().serialize(result.message());
  }

  /** A database that fails like one that went away. */
  private void breakDatabase(AtomicBoolean broken) {
    var real = plugin.getDatabaseProvider();
    plugin.database =
        (ReadWriteDatabaseProvider)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class[] {ReadWriteDatabaseProvider.class},
                (proxy, method, args) -> {
                  if (broken.get()) throw new IllegalStateException("The database is gone");
                  try {
                    return method.invoke(real, args);
                  } catch (InvocationTargetException e) {
                    throw e.getCause();
                  }
                });
  }

  @Test
  void crackedPlayersHaveToLogIn() {
    var player = player(account("Cracked", null, true));
    listeners.onPostLogin(player, null);

    assertFalse(authorized(player));
    assertEquals(List.of(), player.kicks);
  }

  @Test
  void premiumPlayersAreLetInOnlyWhenVerified() {
    var user = account("Premium", UUID.randomUUID(), false);
    var verified = player(user);
    listeners.onPostLogin(verified, null);
    assertTrue(authorized(verified));

    listeners.verified = false;
    var impostor = player(user);
    listeners.onPostLogin(impostor, null);
    assertFalse(authorized(impostor));
    assertEquals(1, impostor.kicks.size());
  }

  @Test
  void aFailingDatabaseLetsNobodyIn() {
    var player = player(account("Cracked", null, true));
    breakDatabase(new AtomicBoolean(true));
    listeners.onPostLogin(player, null);

    assertFalse(authorized(player));
    assertEquals(1, player.kicks.size());
    assertThrows(IllegalStateException.class, () -> preLogin("Cracked"));
    assertThrows(IllegalStateException.class, () -> listeners.chooseServer(player, null, null));
  }

  @Test
  void playersWithoutAnAccountAreNotLetIn() {
    var player = new TestPlayer(UUID.randomUUID(), "Ghost", IP);
    listeners.onPostLogin(player, null);

    assertFalse(authorized(player));
    assertEquals(1, player.kicks.size());
    assertThrows(IllegalStateException.class, () -> listeners.chooseServer(player, null, null));
  }

  @Test
  void sessionsNeedTheSameAddressAndExpire() {
    var user = account("Session", null, true);
    user.setLastAuthentication(Timestamp.valueOf(LocalDateTime.now().minusMinutes(30)));
    plugin.getDatabaseProvider().updateUser(user);

    var same = player(user);
    listeners.onPostLogin(same, null);
    assertTrue(authorized(same));

    var elsewhere = new TestPlayer(user.getUuid(), user.getLastNickname(), "10.0.0.2");
    listeners.onPostLogin(elsewhere, null);
    assertFalse(authorized(elsewhere));

    user.setLastAuthentication(Timestamp.valueOf(LocalDateTime.now().minusMinutes(61)));
    plugin.getDatabaseProvider().updateUser(user);
    var late = player(user);
    listeners.onPostLogin(late, null);
    assertFalse(authorized(late));
  }

  @Test
  void futureTimestampsNeverCreateSessions() {
    var user = account("ClockSkew", null, true);
    user.setLastAuthentication(Timestamp.valueOf(LocalDateTime.now().plusHours(1)));
    plugin.getDatabaseProvider().updateUser(user);
    var player = player(user);
    listeners.onPostLogin(player, null);
    assertFalse(authorized(player));
  }

  @Test
  void typedApiChecksAvailabilityAndPlatformTypes() {
    NexAuthProvider<TestPlayer, String> provider = () -> plugin;
    assertSame(plugin, NexAuthProvider.require(provider, TestPlayer.class, String.class));
    assertThrows(
        IllegalStateException.class,
        () -> NexAuthProvider.require(null, TestPlayer.class, String.class));
    assertThrows(
        IllegalArgumentException.class,
        () -> NexAuthProvider.require(provider, String.class, String.class));
    assertThrows(
        IllegalArgumentException.class,
        () -> NexAuthProvider.require(provider, TestPlayer.class, Object.class));
  }

  @Test
  void apiCannotAuthorizeAnUnknownConnectionOrAnotherAccount() {
    var user = account("Owner", null, true);
    var other = account("Other", null, true);
    var player = player(user);
    var auth = plugin.getAuthorizationProvider();
    assertFalse(auth.isAuthorized(player));
    assertThrows(
        IllegalStateException.class,
        () -> auth.authorize(user, player, AuthenticationReason.LOGIN));
    listeners.onPostLogin(player, null);
    assertThrows(
        IllegalStateException.class,
        () -> auth.authorize(other, player, AuthenticationReason.LOGIN));
    assertFalse(auth.isAuthorized(player));
    auth.authorize(user, player, AuthenticationReason.LOGIN);
    assertTrue(auth.isAuthorized(player));
    assertFalse(auth.isAuthorized(player(user)));
    auth.onExit(player);
    assertFalse(auth.isAuthorized(player));
  }

  @Test
  void disconnectDuringWriteCannotPublishALogin() throws Exception {
    var user = account("Leaving", null, true);
    var player = player(user);
    listeners.onPostLogin(player, null);
    var auth = plugin.getAuthorizationProvider();
    var events = new AtomicInteger();
    plugin
        .getEventProvider()
        .subscribe(plugin.getEventTypes().authenticated, e -> events.incrementAndGet());
    var entered = new CountDownLatch(1);
    var resume = new CountDownLatch(1);
    var real = plugin.getDatabaseProvider();
    plugin.database =
        (ReadWriteDatabaseProvider)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {ReadWriteDatabaseProvider.class},
                (proxy, method, args) -> {
                  if (method.getName().equals("updateUser")) {
                    entered.countDown();
                    if (!resume.await(5, TimeUnit.SECONDS))
                      throw new AssertionError("Database was not released");
                  }
                  return method.invoke(real, args);
                });
    try (var executor = Executors.newSingleThreadExecutor()) {
      var login = executor.submit(() -> auth.authorize(user, player, AuthenticationReason.LOGIN));
      try {
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        assertFalse(auth.isAuthorized(player));
        auth.onExit(player);
      } finally {
        resume.countDown();
      }
      login.get(5, TimeUnit.SECONDS);
    }
    assertFalse(auth.isAuthorized(player));
    assertEquals(0, events.get());
  }

  @Test
  void offlineEventsExposeTheAccountAndSupportUnsubscribe() {
    var user = account("Offline", null, true);
    var events = plugin.getEventProvider();
    var calls = new AtomicInteger();
    var handler =
        events.subscribe(
            plugin.getEventTypes().passwordChange,
            event -> {
              if (event.getUUID().equals(user.getUuid())
                  && event.getPlayer() == null
                  && event.getUser() == user
                  && event.getPlugin() == plugin) calls.incrementAndGet();
            });
    var event = new AuthenticPasswordChangeEvent<>(user, null, plugin, user.getHashedPassword());
    events.fire(plugin.getEventTypes().passwordChange, event);
    assertEquals(1, calls.get());
    events.unsubscribe(handler);
    events.fire(plugin.getEventTypes().passwordChange, event);
    assertEquals(1, calls.get());
  }

  @Test
  void onlyOneOfSeveralLoginsAtOnceSucceeds() throws Exception {
    var user = account("Racer", null, true);
    var player = player(user);
    listeners.onPostLogin(player, null);

    int threads = 8;
    var barrier = new CyclicBarrier(threads);
    Callable<Boolean> login =
        () -> {
          barrier.await();
          try {
            plugin.getAuthorizationProvider().authorize(user, player, AuthenticationReason.LOGIN);
            return true;
          } catch (IllegalStateException e) {
            return false;
          }
        };
    try (var executor = Executors.newFixedThreadPool(threads)) {
      int successes = 0;
      for (var result : executor.invokeAll(java.util.Collections.nCopies(threads, login))) {
        if (result.get()) successes++;
      }
      assertEquals(1, successes);
    }
    assertTrue(authorized(player));
  }

  @Test
  void aLoginThatCannotBeSavedDoesNotCount() {
    var user = account("Unsaved", null, true);
    var player = player(user);
    listeners.onPostLogin(player, null);

    var broken = new AtomicBoolean(true);
    breakDatabase(broken);
    var provider = plugin.getAuthorizationProvider();
    assertThrows(
        IllegalStateException.class,
        () -> provider.authorize(user, player, AuthenticationReason.REGISTER));
    assertFalse(authorized(player));

    broken.set(false);
    provider.authorize(user, player, AuthenticationReason.REGISTER);
    assertTrue(authorized(player));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "with space", "dash-ed", "ünicode", "seventeen_letters"})
  void illegalNamesAreRefused(String name) throws Exception {
    assertEquals(PreLoginState.DENIED, preLogin(name).state());
  }

  @Test
  void newPlayersGetAnAccountMatchingTheirName() throws Exception {
    assertEquals(PreLoginState.FORCE_OFFLINE, preLogin("Newcomer").state());
    assertNotNull(plugin.getDatabaseProvider().getByName("newcomer"));

    var otherCase = preLogin("NEWCOMER");
    assertEquals(PreLoginState.DENIED, otherCase.state());
    assertTrue(text(otherCase).contains("Newcomer"), text(otherCase));
  }

  @Test
  void theNewOwnerOfAPremiumNameDoesNotInheritTheAccount() throws Exception {
    account("Renamed", UUID.randomUUID(), false);
    premiumLookup = new PremiumUser(UUID.randomUUID(), "Renamed", true);

    assertEquals(PreLoginState.DENIED, preLogin("Renamed").state());
  }

  @ParameterizedTest
  @EnumSource(
      value = ProfileConflictResolutionStrategy.class,
      names = {"BLOCK", "USE_OFFLINE"})
  void conflictsNeverSkipTheVerificationOfAPremiumAccount(
      ProfileConflictResolutionStrategy strategy) throws Exception {
    start("profile-conflict-resolution-strategy='%s'".formatted(strategy));
    premiumLookup = new PremiumUser(UUID.randomUUID(), "Wanted", true);
    account("OldName", premiumLookup.uuid(), false);
    account("Wanted", UUID.randomUUID(), false);

    assertEquals(PreLoginState.DENIED, preLogin("Wanted").state());
  }

  @Test
  void conflictsWithCrackedAccountsCanUseTheirPassword() throws Exception {
    start("profile-conflict-resolution-strategy='USE_OFFLINE'");
    premiumLookup = new PremiumUser(UUID.randomUUID(), "Wanted", true);
    account("OldName", premiumLookup.uuid(), false);
    account("Wanted", null, true);

    assertEquals(PreLoginState.FORCE_OFFLINE, preLogin("Wanted").state());
  }
}
