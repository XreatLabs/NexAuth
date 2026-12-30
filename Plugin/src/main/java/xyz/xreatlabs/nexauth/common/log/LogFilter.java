/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.log;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Keeps commands that contain passwords or tokens out of the server's log. */
final class LogFilter {

  /** What servers and proxies write in front of a player's command. */
  private static final List<String> COMMAND_MARKERS =
      List.of("issued server command: /", "executed command /", "executed command: /");

  private static final Set<String> PROTECTED_COMMANDS =
      Set.of(
          "login",
          "l",
          "log",
          "register",
          "reg",
          "premium",
          "autologin",
          "2faconfirm",
          "changepassword",
          "changepass",
          "passch",
          "passwd",
          "confirmpasswordreset",
          "setemail",
          "verifyemail",
          "nexauth user register",
          "nexauth user pass-change");

  private LogFilter() {}

  /** Whether the message may be logged. */
  static boolean allows(String message) {
    if (message == null) return true;

    for (String marker : COMMAND_MARKERS) {
      int index = message.indexOf(marker);
      if (index >= 0) {
        return !isProtected(message.substring(index + marker.length()));
      }
    }
    return true;
  }

  private static boolean isProtected(String command) {
    var words = command.strip().toLowerCase(Locale.ROOT).split("\\s+", 4);
    // Commands can be called by their full name, such as /nexauth:login.
    words[0] = words[0].substring(words[0].indexOf(':') + 1);

    return PROTECTED_COMMANDS.contains(words[0])
        || words.length >= 3
            && PROTECTED_COMMANDS.contains(words[0] + " " + words[1] + " " + words[2]);
  }
}
