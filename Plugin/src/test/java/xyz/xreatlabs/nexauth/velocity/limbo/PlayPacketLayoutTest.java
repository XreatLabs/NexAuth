/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.HexFormat;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Play state layouts that changed during 26.x. The expected field orders were checked against the
 * vanilla client's codecs for 26.1.2 through 26.4.1; a client disconnects on any deviation.
 */
class PlayPacketLayoutTest {

  private static final String DIMENSION = "minecraft:the_end";

  @ParameterizedTest
  @ValueSource(ints = {775, 776, 777, 778, 779})
  void joinGameMatchesTheClientLayout(int protocol) throws IOException {
    ByteBuf buf = Unpooled.buffer();
    new JoinGameData(RegistryData.get()).write(buf, protocol);

    assertEquals(0, buf.readInt(), "entity id");
    assertFalse(buf.readBoolean(), "hardcore");
    assertEquals(1, Buf.readVarInt(buf), "world count");
    assertEquals(DIMENSION, Buf.readString(buf, 64));
    assertEquals(100, Buf.readVarInt(buf), "max players");
    assertEquals(0, Buf.readVarInt(buf), "view distance");
    assertEquals(0, Buf.readVarInt(buf), "simulation distance");
    assertTrue(buf.readBoolean(), "reduced debug info");
    assertTrue(buf.readBoolean(), "respawn screen");
    assertFalse(buf.readBoolean(), "limited crafting");
    assertEquals(RegistryData.get().dimensionId(protocol, DIMENSION), Buf.readVarInt(buf));
    assertEquals(DIMENSION, Buf.readString(buf, 64));
    if (protocol < 778) {
      assertEquals(0L, buf.readLong(), "hashed seed");
    }
    if (protocol >= 777) {
      assertEquals(2, Buf.readVarInt(buf), "gamemode");
      assertEquals(0, Buf.readVarInt(buf), "no previous gamemode");
    } else {
      assertEquals(2, buf.readByte(), "gamemode");
      assertEquals(-1, buf.readByte(), "no previous gamemode");
    }
    if (protocol < 778) {
      assertFalse(buf.readBoolean(), "debug world");
    }
    assertFalse(buf.readBoolean(), "flat");
    assertFalse(buf.readBoolean(), "last death location");
    assertEquals(0, Buf.readVarInt(buf), "portal cooldown");
    assertEquals(0, Buf.readVarInt(buf), "sea level");
    if (protocol >= 776) {
      assertFalse(buf.readBoolean(), "online mode");
    }
    assertFalse(buf.readBoolean(), "secure profile");
    assertFalse(buf.isReadable(), "join game must be fully consumed");
    buf.release();
  }

  @ParameterizedTest
  @ValueSource(ints = {775, 776, 777, 778, 779})
  void emptyChunkEndsWithTheLightDataOfItsVersion(int protocol) {
    ByteBuf buf = Unpooled.buffer();
    new PacketEmptyChunk(0, 0).write(buf, protocol);

    // Four bit sets and two empty update lists; bit sets became byte arrays in 26.3.
    String light = protocol >= 777 ? "00000003ffff030000" : "00000001000000000003ffff0000";
    byte[] tail = new byte[light.length() / 2];
    buf.getBytes(buf.writerIndex() - tail.length, tail);
    assertEquals(light, HexFormat.of().formatHex(tail));
    buf.release();
  }
}
