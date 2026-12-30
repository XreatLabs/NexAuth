/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.crypto;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import xyz.xreatlabs.nexauth.api.crypto.CryptoProvider;
import xyz.xreatlabs.nexauth.api.crypto.HashedPassword;

public class MessageDigestCryptoProvider implements CryptoProvider {

  private final SecureRandom random;
  private final String algorithm;
  private final String identifier;

  public MessageDigestCryptoProvider(String identifier) {
    this(identifier, identifier);
  }

  public MessageDigestCryptoProvider(String identifier, String md) {
    this.identifier = identifier;

    random = new SecureRandom();

    algorithm = md;
    newDigest(); // fail early if it does not exist
  }

  /** Digests keep state, so every calculation needs its own. */
  private MessageDigest newDigest() {
    try {
      return MessageDigest.getInstance(algorithm);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalArgumentException(e);
    }
  }

  /** Compares in a time that does not depend on how much of the hash is right. */
  protected static boolean hashEquals(String calculated, String stored) {
    return stored != null
        && MessageDigest.isEqual(
            calculated.getBytes(StandardCharsets.UTF_8), stored.getBytes(StandardCharsets.UTF_8));
  }

  protected String randomSalt() {
    byte[] bytes = new byte[16];
    this.random.nextBytes(bytes);
    return String.format("%016x", new BigInteger(1, bytes));
  }

  protected String plainHash(String input) {
    byte[] inputBytes = input.getBytes(StandardCharsets.UTF_8);
    byte[] hashedBytes = newDigest().digest(inputBytes);
    return String.format("%064x", new BigInteger(1, hashedBytes));
  }

  @Override
  public HashedPassword createHash(String password) {
    var salt = randomSalt();
    var plain = plainHash(password);
    var hash = plainHash(plain + salt);
    return new HashedPassword(hash, salt, getIdentifier());
  }

  @Override
  public boolean matches(String input, HashedPassword password) {
    var salt = password.salt();
    var hash = password.hash();
    var hashedInput = salt == null ? plainHash(input) : plainHash(plainHash(input) + salt);
    return hashEquals(hashedInput, hash);
  }

  @Override
  public String getIdentifier() {
    return identifier;
  }
}
