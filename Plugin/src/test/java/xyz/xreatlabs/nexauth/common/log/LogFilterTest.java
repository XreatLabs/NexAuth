/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.log;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LogFilterTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "login hunter2",
        "l hunter2",
        "LOGIN hunter2",
        "nexauth:login hunter2",
        " login hunter2",
        "register a a",
        "changepassword a b",
        "setemail a@b.c hunter2",
        "nexauth user register Steve hunter2",
        "nexauth  user  pass-change Steve hunter2"
      })
  void hidesCommandsWithPasswords(String command) {
    assertFalse(LogFilter.allows("Steve issued server command: /" + command));
    assertFalse(LogFilter.allows("[connected player] Steve -> executed command /" + command));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "help",
        "server lobby",
        "logs",
        "loginqueue",
        "msg Alex login is broken",
        "nexauth reload",
        "nexauth user info Steve"
      })
  void keepsOtherCommands(String command) {
    assertTrue(LogFilter.allows("Steve issued server command: /" + command));
  }

  @Test
  void keepsEverythingElse() {
    assertTrue(LogFilter.allows(null));
    assertTrue(LogFilter.allows("Steve joined; use /login to log in"));
  }
}
