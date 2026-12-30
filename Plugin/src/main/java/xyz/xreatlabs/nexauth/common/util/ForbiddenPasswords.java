/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.util;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/**
 * The list of passwords nobody may use, ignoring case.
 *
 * <p>The default list has about a million entries. Only a 64-bit hash of each is kept, which takes
 * 8 MB instead of around 100 MB; mistaking an allowed password for a forbidden one is as good as
 * impossible and would only make the player pick another.
 */
public final class ForbiddenPasswords {

  private static final ForbiddenPasswords EMPTY = new ForbiddenPasswords(new long[0]);

  private final long[] sortedHashes;

  private ForbiddenPasswords(long[] sortedHashes) {
    this.sortedHashes = sortedHashes;
  }

  public static ForbiddenPasswords empty() {
    return EMPTY;
  }

  /** Reads one password per line, skipping blank lines and comments starting with {@code "# "}. */
  public static ForbiddenPasswords load(Path file) throws IOException {
    var hashes = new long[1 << 10];
    int count = 0;
    try (BufferedReader reader = Files.newBufferedReader(file)) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.isEmpty() || line.startsWith("# ")) continue;
        if (count == hashes.length) hashes = Arrays.copyOf(hashes, count * 2);
        hashes[count++] = hash(line);
      }
    }
    var sorted = Arrays.copyOf(hashes, count);
    Arrays.sort(sorted);
    return new ForbiddenPasswords(sorted);
  }

  public boolean contains(String password) {
    return Arrays.binarySearch(sortedHashes, hash(password)) >= 0;
  }

  public int size() {
    return sortedHashes.length;
  }

  /** FNV-1a over the upper case characters, with a final mix to spread short passwords. */
  private static long hash(String password) {
    var upper = password.toUpperCase(Locale.ROOT);
    long hash = 0xcbf29ce484222325L;
    for (int i = 0; i < upper.length(); i++) {
      hash = (hash ^ upper.charAt(i)) * 0x100000001b3L;
    }
    hash = (hash ^ (hash >>> 33)) * 0xff51afd7ed558ccdL;
    return hash ^ (hash >>> 33);
  }
}
