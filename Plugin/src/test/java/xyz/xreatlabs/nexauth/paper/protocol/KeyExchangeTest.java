/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.paper.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

/**
 * The vector was produced by the client half of Mojang's {@code SessionKeyExchange} from the 26.4.1
 * server jar, run against a throwaway server key pair.
 */
class KeyExchangeTest {

  private static final HexFormat HEX = HexFormat.of();

  private static final String SERVER_PRIVATE =
      "302e020100300506032b656e04220420afa94f41963b846e589db69b77295adb97e5e03a4702e251c5a897f3222fb63b";
  private static final String SERVER_PUBLIC =
      "302a300506032b656e032100da5384691c718454172e9faf8324146bc4f483fac03564e12db9e68beb5bd008";
  private static final long SALT = -4964420948893066024L;
  private static final int PROTOCOL = 778;
  private static final String NAME = "Player_0";
  private static final byte[] CLIENT_PUBLIC =
      HEX.parseHex(
          "302a300506032b656e03210095789328554e712dce510a6c4cdee4264bc1f8faa0e59f3ba5ea5bf1d7210e0b");
  private static final byte[] SIGNATURE =
      HEX.parseHex("3cf787286c7cfaa544a1d859dfebaca027629825e50a11a49201f6aa6a310999");

  @Test
  void derivesTheSameKeysAsTheVanillaClient() throws GeneralSecurityException {
    var session =
        KeyExchange.accept(serverKeys(), SALT, CLIENT_PUBLIC, SIGNATURE, NAME, PROTOCOL)
            .orElseThrow();

    assertEquals(
        "7d63e6e0dccbed43f8eef4e16c5f0777",
        HEX.formatHex(session.serverToClientKey().getEncoded()));
    assertEquals(
        "2bb646ee67d86f0a904249cb00bd2cfd", HEX.formatHex(session.serverToClientIv().getIV()));
    assertEquals(
        "be0ea5097218e55044d7d4a35e6e3314",
        HEX.formatHex(session.clientToServerKey().getEncoded()));
    assertEquals(
        "7a56658dad9b95f7aaa6fec7dc1c4873", HEX.formatHex(session.clientToServerIv().getIV()));
    assertEquals("LE6MSMNMBICG9U57T0S8UA8A91TNPU107OKA07F2", session.authenticationDigest());
  }

  @Test
  void derivesKeysFromTheSignedProtocolNotTheFirstCandidate() throws GeneralSecurityException {
    var session =
        KeyExchange.accept(serverKeys(), SALT, CLIENT_PUBLIC, SIGNATURE, NAME, 779, PROTOCOL)
            .orElseThrow();

    // The protocol is part of the key derivation, so these differ for any other candidate.
    assertEquals(
        "7d63e6e0dccbed43f8eef4e16c5f0777",
        HEX.formatHex(session.serverToClientKey().getEncoded()));
    assertEquals(
        "be0ea5097218e55044d7d4a35e6e3314",
        HEX.formatHex(session.clientToServerKey().getEncoded()));
  }

  @Test
  void acceptsAClientProtocolOnEitherSideOfTheServers() throws GeneralSecurityException {
    // A translator lets in clients both older and newer than the server.
    for (int server : new int[] {PROTOCOL - 1, PROTOCOL, PROTOCOL + 1}) {
      var candidates = KeyExchange.signedProtocols(server);

      assertTrue(
          KeyExchange.accept(serverKeys(), SALT, CLIENT_PUBLIC, SIGNATURE, NAME, candidates)
              .isPresent(),
          "server protocol " + server);
    }
  }

  @Test
  void rejectsAnythingTheClientDidNotSign() throws GeneralSecurityException {
    var keys = serverKeys();
    var tampered = SIGNATURE.clone();
    tampered[0] ^= 1;

    assertTrue(KeyExchange.accept(keys, SALT, CLIENT_PUBLIC, tampered, NAME, PROTOCOL).isEmpty());
    assertTrue(
        KeyExchange.accept(keys, SALT + 1, CLIENT_PUBLIC, SIGNATURE, NAME, PROTOCOL).isEmpty());
    assertTrue(
        KeyExchange.accept(keys, SALT, CLIENT_PUBLIC, SIGNATURE, "Someone", PROTOCOL).isEmpty());
    assertTrue(KeyExchange.accept(keys, SALT, CLIENT_PUBLIC, SIGNATURE, NAME, 779).isEmpty());
  }

  @Test
  void rejectsKeysOfAnotherKind() {
    assertThrows(
        GeneralSecurityException.class,
        () -> KeyExchange.accept(serverKeys(), SALT, new byte[44], SIGNATURE, NAME, PROTOCOL));
  }

  private static KeyPair serverKeys() throws GeneralSecurityException {
    var factory = KeyFactory.getInstance("XDH");
    return new KeyPair(
        factory.generatePublic(new X509EncodedKeySpec(HEX.parseHex(SERVER_PUBLIC))),
        factory.generatePrivate(new PKCS8EncodedKeySpec(HEX.parseHex(SERVER_PRIVATE))));
  }
}
