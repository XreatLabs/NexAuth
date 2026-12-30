/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.util;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ForbiddenPasswordsTest {

  @TempDir Path folder;

  @Test
  void findsListedPasswordsInAnyCase() throws Exception {
    var file = folder.resolve("list.txt");
    Files.writeString(file, "# a comment\npassword\n\nQwErTy\n#hashtag\nIllinois\n");
    var previous = Locale.getDefault();
    Locale.setDefault(Locale.forLanguageTag("tr-TR"));
    try {
      var forbidden = ForbiddenPasswords.load(file);
      assertEquals(4, forbidden.size());
      for (var password : new String[] {"password", "PASSWORD", "qwerty", "#hashtag", "illinois"}) {
        assertTrue(forbidden.contains(password), password);
      }
      for (var password : new String[] {"", "passwor", "password1", "a comment", "# a comment"}) {
        assertFalse(forbidden.contains(password), password);
      }
    } finally {
      Locale.setDefault(previous);
    }
  }

  @Test
  void handlesLongLists() throws Exception {
    var lines = new ArrayList<String>();
    for (int i = 0; i < 50_000; i++) lines.add("pass" + i);
    var file = Files.write(folder.resolve("list.txt"), lines);

    var forbidden = ForbiddenPasswords.load(file);
    assertTrue(lines.stream().allMatch(forbidden::contains));
    for (int i = 50_000; i < 150_000; i++) assertFalse(forbidden.contains("pass" + i));
  }

  @Test
  void anEmptyListForbidsNothing() {
    assertFalse(ForbiddenPasswords.empty().contains("password"));
  }
}
