/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import java.util.List;
import java.util.Map;

/**
 * The vanilla data pack a 1.20.5+ client already has. When the client confirms it runs the same
 * version, registries can be sent as bare entry names, which shrinks a join from up to 280 KB to
 * about a tenth of that.
 *
 * <p>Only versions whose client contains every entry of the bundled registry data may be listed: a
 * client rejects a name it cannot find. {@code tools/registry-capture/check_known_packs.py} checks
 * that against Mojang's own jars.
 */
final class KnownPacks {

  static final String NAMESPACE = "minecraft";
  static final String ID = "core";

  /** Matches the limit vanilla puts on a client's answer. */
  private static final int MAX_PACKS = 64;

  private static final Map<Integer, List<String>> VERSIONS =
      Map.ofEntries(
          Map.entry(766, List.of("1.20.5", "1.20.6")),
          Map.entry(767, List.of("1.21", "1.21.1")),
          Map.entry(768, List.of("1.21.2", "1.21.3")),
          Map.entry(769, List.of("1.21.4")),
          Map.entry(770, List.of("1.21.5")),
          Map.entry(771, List.of("1.21.6")),
          Map.entry(772, List.of("1.21.7", "1.21.8")),
          Map.entry(773, List.of("1.21.9", "1.21.10")),
          Map.entry(774, List.of("1.21.11")),
          Map.entry(775, List.of("26.1", "26.1.1", "26.1.2")),
          Map.entry(776, List.of("26.2")),
          Map.entry(777, List.of("26.3")),
          Map.entry(778, List.of("26.4")),
          Map.entry(779, List.of("26.4.1")));

  private KnownPacks() {}

  /** Versions to offer; empty for a protocol without a release, which then gets full registries. */
  static List<String> versions(int protocol) {
    return VERSIONS.getOrDefault(protocol, List.of());
  }

  /** Reads the client's answer and tells whether it has one of the packs offered to it. */
  static boolean readConfirmation(ByteBuf buf, int protocol) {
    int count = Buf.readVarInt(buf);
    if (count < 0 || count > MAX_PACKS) {
      throw new DecoderException("Bad known pack count: " + count);
    }
    List<String> offered = versions(protocol);
    boolean confirmed = false;
    for (int i = 0; i < count; i++) {
      String namespace = Buf.readString(buf, 32767);
      String id = Buf.readString(buf, 32767);
      String version = Buf.readString(buf, 32767);
      confirmed |= NAMESPACE.equals(namespace) && ID.equals(id) && offered.contains(version);
    }
    return confirmed;
  }
}
