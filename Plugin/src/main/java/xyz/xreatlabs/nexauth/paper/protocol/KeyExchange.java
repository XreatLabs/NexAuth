/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.paper.protocol;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.XECPublicKey;
import java.security.spec.NamedParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Optional;
import java.util.Random;
import java.util.stream.IntStream;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Server side of the login key exchange Minecraft 26.4 introduced in place of the RSA encryption
 * handshake: an X25519 agreement, keys derived with HKDF-SHA256, and an HMAC from the client over
 * the negotiated parameters.
 *
 * <p>Mirrors {@code net.minecraft.util.crypto.SessionKeyExchange}. That class needs Java 25's KDF
 * API; this one is written against Java 21.
 */
public final class KeyExchange {

  /** Name the server sends as its server id; both sides mix it into the derived keys. */
  public static final String SERVER_NAME = "server";

  private static final byte[] HKDF_SALT =
      ByteBuffer.allocate(24)
          .putLong(3195254534265565831L)
          .putLong(8302438179253405948L)
          .putLong(6794457759077931664L)
          .array();
  private static final char[] BASE_32_HEX = "0123456789ABCDEFGHIJKLMNOPQRSTUV".toCharArray();
  private static final byte SEPARATOR = '+';
  private static final String HMAC = "HmacSHA256";

  /** 26.4, the first release with this exchange. */
  private static final int FIRST_PROTOCOL = 778;

  /** How many releases past the server a client let in by a translator may be. */
  private static final int NEWER_PROTOCOLS = 32;

  /**
   * Result of an accepted exchange.
   *
   * @param authenticationDigest the value the client registered with Mojang's session server, which
   *     takes the place of the old server id hash
   */
  public record Session(
      SecretKey serverToClientKey,
      IvParameterSpec serverToClientIv,
      SecretKey clientToServerKey,
      IvParameterSpec clientToServerIv,
      String authenticationDigest) {}

  private KeyExchange() {}

  public static KeyPair generateKeyPair() {
    try {
      var generator = KeyPairGenerator.getInstance("XDH");
      generator.initialize(NamedParameterSpec.X25519);
      return generator.generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("X25519 is not available", e);
    }
  }

  /**
   * Protocol numbers the client may have signed, likeliest first.
   *
   * <p>That is the server's own for a vanilla client, and when ViaVersion answers for a client
   * older than 26.4. A client with the exchange built in signs its own, even if a translator sits
   * in between, and ViaVersion rewrites the handshake so the server never sees that number. All
   * that could be it are tried: only the holder of the shared secret can sign any of them.
   */
  public static int[] signedProtocols(int serverProtocol) {
    return IntStream.concat(
            IntStream.of(serverProtocol),
            IntStream.rangeClosed(FIRST_PROTOCOL, serverProtocol + NEWER_PROTOCOLS)
                .filter(protocol -> protocol != serverProtocol))
        .toArray();
  }

  /**
   * Checks the client's answer and derives the connection keys.
   *
   * @param serverKeys the key pair whose public half was sent to the client
   * @param salt the salt sent alongside it
   * @param clientKey the client's X.509 encoded public key
   * @param signature the client's HMAC over the exchange
   * @param clientName the username from the login start packet
   * @param protocolVersions protocol numbers the client may have signed, tried in order; see {@link
   *     #signedProtocols}
   * @return empty when the signature matches none of them
   * @throws GeneralSecurityException when the client key is not a valid X25519 key
   */
  public static Optional<Session> accept(
      KeyPair serverKeys,
      long salt,
      byte[] clientKey,
      byte[] signature,
      String clientName,
      int... protocolVersions)
      throws GeneralSecurityException {
    var peer = decodePublicKey(clientKey);
    var sharedSecret = agree(serverKeys.getPrivate(), peer);
    var saltBytes = ByteBuffer.allocate(8).putLong(salt).array();
    var pseudoRandomKey = hmac(concat(saltBytes, HKDF_SALT), sharedSecret);

    var names = "a=" + SERVER_NAME + ";b=" + clientName;
    var integrityKey = expand(pseudoRandomKey, "verify;" + names, 32);
    var serverKey = serverKeys.getPublic().getEncoded();
    var encodedPeer = peer.getEncoded();

    for (int protocol : protocolVersions) {
      // The last payload byte is 1 because the server always asks for session authentication.
      var signed =
          concat(
              ByteBuffer.allocate(4).putInt(protocol).array(),
              new byte[] {SEPARATOR},
              saltBytes,
              new byte[] {SEPARATOR, 1, SEPARATOR},
              SERVER_NAME.getBytes(StandardCharsets.UTF_8),
              new byte[] {SEPARATOR},
              serverKey,
              new byte[] {SEPARATOR},
              clientName.getBytes(StandardCharsets.UTF_8),
              new byte[] {SEPARATOR},
              encodedPeer);
      var expected = hmac(integrityKey, signed);
      if (!MessageDigest.isEqual(expected, signature)) {
        continue;
      }

      var connection = names + ";protocol=" + protocol;
      var digest =
          hmac(
              expand(pseudoRandomKey, "authenticate;" + names, 32),
              concat(serverKey, new byte[] {SEPARATOR}, encodedPeer));

      // Both sides seed the IVs the same way from the signature; server-to-client comes first.
      var random = new Random(Arrays.hashCode(expected));
      var serverToClientIv = nextIv(random);
      var clientToServerIv = nextIv(random);

      return Optional.of(
          new Session(
              new SecretKeySpec(expand(pseudoRandomKey, "a_to_b;" + connection, 16), "AES"),
              serverToClientIv,
              new SecretKeySpec(expand(pseudoRandomKey, "b_to_a;" + connection, 16), "AES"),
              clientToServerIv,
              base32Hex(Arrays.copyOf(digest, 25))));
    }
    return Optional.empty();
  }

  static PublicKey decodePublicKey(byte[] encoded) throws GeneralSecurityException {
    var key = KeyFactory.getInstance("XDH").generatePublic(new X509EncodedKeySpec(encoded));
    if (key instanceof XECPublicKey xec
        && xec.getParams() instanceof NamedParameterSpec params
        && NamedParameterSpec.X25519.getName().equalsIgnoreCase(params.getName())) {
      return key;
    }
    throw new GeneralSecurityException("Client key is not an X25519 key");
  }

  private static byte[] agree(PrivateKey own, PublicKey peer) throws GeneralSecurityException {
    var agreement = KeyAgreement.getInstance("XDH");
    agreement.init(own);
    agreement.doPhase(peer, true);
    return agreement.generateSecret();
  }

  /** HKDF-Expand limited to a single block, which covers every length used here. */
  private static byte[] expand(byte[] pseudoRandomKey, String info, int length)
      throws GeneralSecurityException {
    var block =
        hmac(pseudoRandomKey, concat(info.getBytes(StandardCharsets.UTF_8), new byte[] {1}));
    return Arrays.copyOf(block, length);
  }

  private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
    var mac = Mac.getInstance(HMAC);
    mac.init(new SecretKeySpec(key, HMAC));
    return mac.doFinal(data);
  }

  private static IvParameterSpec nextIv(Random random) {
    var iv = new byte[16];
    random.nextBytes(iv);
    return new IvParameterSpec(iv);
  }

  /** Unpadded base32 with the extended hex alphabet, for input lengths that are multiples of 5. */
  private static String base32Hex(byte[] data) {
    var builder = new StringBuilder(data.length * 8 / 5);
    for (int i = 0; i < data.length; i += 5) {
      long group = 0;
      for (int j = 0; j < 5; j++) {
        group = group << 8 | (data[i + j] & 0xFF);
      }
      for (int shift = 35; shift >= 0; shift -= 5) {
        builder.append(BASE_32_HEX[(int) (group >>> shift) & 31]);
      }
    }
    return builder.toString();
  }

  private static byte[] concat(byte[]... parts) {
    var out = new ByteArrayOutputStream();
    for (byte[] part : parts) {
      out.writeBytes(part);
    }
    return out.toByteArray();
  }
}
