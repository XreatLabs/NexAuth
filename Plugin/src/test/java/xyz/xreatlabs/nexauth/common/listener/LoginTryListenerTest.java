/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.listener;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.xreatlabs.nexauth.api.event.events.AuthenticatedEvent.AuthenticationReason;
import xyz.xreatlabs.nexauth.api.event.events.WrongPasswordEvent.AuthenticationSource;
import xyz.xreatlabs.nexauth.common.TestNexAuth;
import xyz.xreatlabs.nexauth.common.TestNexAuth.TestPlayer;
import xyz.xreatlabs.nexauth.common.command.InvalidCommandArgument;
import xyz.xreatlabs.nexauth.common.event.events.AuthenticAuthenticatedEvent;
import xyz.xreatlabs.nexauth.common.event.events.AuthenticWrongPasswordEvent;

class LoginTryListenerTest {

  private static final String LOCKOUT =
      """
      max-login-attempts=%d
      security.login.lockout = { enabled=true, threshold=3, duration-ms=60000 }
      security.login.backoff = { enabled=false }
      """;

  @TempDir Path folder;

  private final UUID account = UUID.randomUUID();
  private TestNexAuth plugin;
  private LoginTryListener<TestPlayer, String> listener;

  private void start(String settings) throws Exception {
    plugin = TestNexAuth.start(folder, settings);
    listener = new LoginTryListener<>(plugin);
  }

  @AfterEach
  void tearDown() throws Exception {
    if (plugin != null) plugin.stop();
  }

  private TestPlayer join(String ip) {
    return new TestPlayer(account, "Player", ip);
  }

  private void fail(TestPlayer player, AuthenticationSource source) {
    plugin
        .getEventProvider()
        .fire(
            plugin.getEventTypes().wrongPassword,
            new AuthenticWrongPasswordEvent<>(null, player, plugin, source));
  }

  private boolean mayTry(TestPlayer player) {
    try {
      listener.ensureCanAttempt(player);
      return true;
    } catch (InvalidCommandArgument e) {
      return false;
    }
  }

  @Test
  void rejoiningDoesNotLiftTheLockout() throws Exception {
    start(LOCKOUT.formatted(-1));
    for (int i = 0; i < 3; i++) {
      var player = join("10.0.0.1");
      assertTrue(mayTry(player), "attempt " + i);
      fail(player, AuthenticationSource.LOGIN);
    }

    assertFalse(mayTry(join("10.0.0.1")));
    assertTrue(mayTry(join("10.0.0.2")), "the owner must not be locked out by an attacker");
  }

  @Test
  void guessingInOtherCommandsCountsToo() throws Exception {
    start(LOCKOUT.formatted(-1));
    var player = join("10.0.0.1");
    fail(player, AuthenticationSource.CHANGE_PASSWORD);
    fail(player, AuthenticationSource.PREMIUM_ENABLE);
    fail(player, AuthenticationSource.SET_EMAIL);

    assertFalse(mayTry(player));
    assertEquals(1, player.kicks.size());
  }

  @Test
  void loggingInStartsOver() throws Exception {
    start(LOCKOUT.formatted(-1));
    var player = join("10.0.0.1");
    fail(player, AuthenticationSource.LOGIN);
    fail(player, AuthenticationSource.LOGIN);
    plugin
        .getEventProvider()
        .fire(
            plugin.getEventTypes().authenticated,
            new AuthenticAuthenticatedEvent<>(null, player, plugin, AuthenticationReason.LOGIN));
    fail(player, AuthenticationSource.LOGIN);

    assertTrue(mayTry(player));
    assertEquals(0, player.kicks.size());
  }

  @Test
  void attemptsPerConnectionStartOverOnRejoin() throws Exception {
    start(
        """
        max-login-attempts=2
        security.login.lockout.enabled=false
        security.login.backoff.enabled=false
        """);
    var first = join("10.0.0.1");
    fail(first, AuthenticationSource.LOGIN);
    assertEquals(0, first.kicks.size());
    fail(first, AuthenticationSource.TOTP);
    assertEquals(1, first.kicks.size());

    var second = join("10.0.0.1");
    fail(second, AuthenticationSource.LOGIN);
    assertEquals(0, second.kicks.size());
    assertTrue(mayTry(second));
  }

  @Test
  void backoffGrowsUpToItsLimit() {
    assertEquals(500, LoginTryListener.backoff(500, 2, 8000, 1));
    assertEquals(1000, LoginTryListener.backoff(500, 2, 8000, 2));
    assertEquals(4000, LoginTryListener.backoff(500, 2, 8000, 4));
    assertEquals(8000, LoginTryListener.backoff(500, 2, 8000, 5));
    assertEquals(8000, LoginTryListener.backoff(500, 2, 8000, Integer.MAX_VALUE));
    assertEquals(500, LoginTryListener.backoff(500, 1, 8000, Integer.MAX_VALUE));
    assertEquals(500, LoginTryListener.backoff(500, 2, 0, 9));
  }
}
