/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.netty.buffer.ByteBuf;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Player-info forwarding verification for the embedded limbo: MODERN (Velocity modern forwarding),
 * LEGACY (BungeeCave-style host split), BUNGEEGUARD and NONE (offline UUID derivation).
 */
public final class Forwarding {

  public enum Mode {
    NONE,
    LEGACY,
    MODERN,
    BUNGEEGUARD
  }

  /** Result of a verified forwarding payload; address, uuid and username in wire order. */
  public record Profile(String address, UUID uuid, String username) {}

  private Forwarding() {}

  /**
   * Verifies a modern-forwarding {@code velocity:player_info} payload and reads the profile. The
   * buffer arrives mid-packet (packet id, message id and success boolean already consumed), so the
   * 32-byte signature starts at the current reader index and the signed body follows it.
   */
  public static Profile verifyModern(ByteBuf data, byte[] secret) {
    if (data.readableBytes() < 32 || secret == null || secret.length == 0) {
      return null;
    }

    int bodyIndex = data.readerIndex() + 32;
    byte[] signature = new byte[32];
    data.readBytes(signature);
    byte[] remaining = new byte[data.readableBytes()];
    data.getBytes(bodyIndex, remaining);

    byte[] mySignature;
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret, "HmacSHA256"));
      mySignature = mac.doFinal(remaining);
    } catch (InvalidKeyException | NoSuchAlgorithmException e) {
      throw new AssertionError(e);
    }

    if (!MessageDigest.isEqual(signature, mySignature)) {
      return null;
    }

    data.readerIndex(bodyIndex);
    if (Buf.readVarInt(data) != 1) {
      return null;
    }

    String address = Buf.readString(data, 32767);
    UUID uuid = Buf.readUuid(data);
    String username = Buf.readString(data, 32767);
    return new Profile(address, uuid, username);
  }

  /** Player address and UUID taken from a LEGACY handshake host. */
  public record LegacyHost(String host, UUID uuid) {}

  /** Splits a LEGACY forwarding host, or returns null when it does not come from a proxy. */
  public static LegacyHost splitLegacy(String handshakeHost) {
    String[] split = handshakeHost.split("\00");
    if (split.length != 3 && split.length != 4) {
      return null;
    }
    UUID uuid = parseUuid(split[2]);
    return uuid == null ? null : new LegacyHost(split[1], uuid);
  }

  /**
   * Verifies a BUNGEEGUARD handshake host: {@code host\0address\0uuid\0json-properties}. Returns
   * the profile when the {@code bungeeguard-token} property matches the token, null otherwise.
   */
  public static Profile verifyBungeeGuard(String handshakeHost, byte[] token) {
    String[] split = handshakeHost.split("\00");
    if (split.length != 4 || token == null || token.length == 0) {
      return null;
    }

    UUID uuid = parseUuid(split[2]);
    String presented = bungeeGuardToken(split[3]);
    if (uuid == null
        || presented == null
        || !MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), token)) {
      return null;
    }
    return new Profile(split[1], uuid, "");
  }

  private static String bungeeGuardToken(String properties) {
    try {
      for (JsonElement element : JsonParser.parseString(properties).getAsJsonArray()) {
        var property = element.getAsJsonObject();
        if (property.has("name")
            && "bungeeguard-token".equals(property.get("name").getAsString())) {
          return property.get("value").getAsString();
        }
      }
    } catch (JsonParseException
        | IllegalStateException
        | UnsupportedOperationException
        | NullPointerException e) {
      // Not the list of properties a proxy sends.
    }
    return null;
  }

  private static UUID parseUuid(String str) {
    try {
      return uuidFromString(str);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  /** Offline-mode UUID as derived by a vanilla/Bukkit {@code OfflinePlayer}. */
  public static UUID offlineUuid(String username) {
    return UUID.nameUUIDFromBytes(("OfflinePlayer:" + username).getBytes(StandardCharsets.UTF_8));
  }

  /** Parses a dashed or 32-hex-digit UUID the way BungeeCord forwards them. */
  public static UUID uuidFromString(String str) {
    if (str.contains("-")) {
      return UUID.fromString(str);
    }
    return UUID.fromString(
        str.replaceFirst(
            "(\\p{XDigit}{8})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}+)",
            "$1-$2-$3-$4-$5"));
  }
}
