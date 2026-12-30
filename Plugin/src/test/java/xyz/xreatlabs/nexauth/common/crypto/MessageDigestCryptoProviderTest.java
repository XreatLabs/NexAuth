/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.crypto;

import static org.junit.jupiter.api.Assertions.*;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import xyz.xreatlabs.nexauth.api.crypto.HashedPassword;

class MessageDigestCryptoProviderTest {

  @ParameterizedTest
  @ValueSource(strings = {"SHA-256", "SHA-512"})
  void manyPlayersCanLogInAtOnce(String algorithm) {
    var provider = new MessageDigestCryptoProvider(algorithm);
    var failures =
        IntStream.range(0, 20_000)
            .parallel()
            .filter(
                i -> {
                  var hash = provider.createHash("password" + i);
                  return !provider.matches("password" + i, hash)
                      || provider.matches("password" + (i + 1), hash);
                })
            .count();
    assertEquals(0, failures);
  }

  @Test
  void stillAcceptsExistingHashes() {
    // sha256(sha256("password") + "salt"), the format shared with AuthMe
    var hash =
        new HashedPassword(
            "92d690d4eb4a598d5362f7196dba110e3974a9ea58eb9363be73e987d738afc6", "salt", "SHA-256");
    var provider = new MessageDigestCryptoProvider("SHA-256");

    assertTrue(provider.matches("password", hash));
    assertFalse(provider.matches("Password", hash));
  }
}
