/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.netty.buffer.ByteBuf;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.LongArrayBinaryTag;

/**
 * Payload layouts of every clientbound packet the limbo sends, except join game (see {@link
 * JoinGameData}). Each method writes the packet body for one protocol, without id or length.
 */
final class LimboPackets {

  static final String FORWARDING_CHANNEL = "velocity:player_info";

  /** Every player looks the same to the limbo: the proxy keeps the real profile to itself. */
  static final String PROFILE_NAME = "NexAuth";

  static final UUID PROFILE_UUID = Forwarding.offlineUuid(PROFILE_NAME);

  private static final UUID SESSION_ID = UUID.randomUUID();
  private static final int GAME_MODE_ADVENTURE = 2;
  private static final int TELEPORT_ID = 1;
  private static final int EVENT_START_WAITING_FOR_CHUNKS = 13;

  /** 24 empty sections of 8 bytes. */
  private static final int EMPTY_SECTIONS_BYTES = 24 * 8;

  private static final int HEIGHTMAP_LONGS = 37;

  /** Sky, block, empty-sky and empty-block masks (18 empty sections), then two empty lists. */
  private static final byte[] LIGHT = {0, 0, 0, 1, 0, 0, 0, 0, 0, 3, -1, -1, 0, 0};

  /** The same from 26.3, which writes bit sets as byte arrays instead of long arrays. */
  private static final byte[] LIGHT_BYTE_BIT_SETS = {0, 0, 0, 3, -1, -1, 3, 0, 0};

  private LimboPackets() {}

  // --- status ---

  static void statusResponse(
      ByteBuf buf, int advertisedProtocol, int maxPlayers, int online, String motd) {
    var version = new JsonObject();
    version.addProperty("name", PROFILE_NAME);
    version.addProperty("protocol", advertisedProtocol);

    var players = new JsonObject();
    players.addProperty("max", maxPlayers > 0 ? maxPlayers : -1);
    players.addProperty("online", online);
    players.add("sample", new JsonArray());

    var response = new JsonObject();
    response.add("version", version);
    response.add("players", players);
    response.add("description", text(motd));
    Buf.writeString(buf, response.toString());
  }

  // --- login ---

  static void loginDisconnect(ByteBuf buf, String reason) {
    Buf.writeString(buf, text(reason).toString());
  }

  static void forwardingRequest(ByteBuf buf, int messageId) {
    Buf.writeVarInt(buf, messageId);
    Buf.writeString(buf, FORWARDING_CHANNEL);
  }

  static void loginSuccess(ByteBuf buf, int protocol) {
    if (protocol >= 735) { // 1.16+
      Buf.writeUuid(buf, PROFILE_UUID);
    } else if (protocol >= 5) { // 1.7.6+
      Buf.writeString(buf, PROFILE_UUID.toString());
    } else {
      Buf.writeString(buf, PROFILE_UUID.toString().replace("-", ""));
    }
    Buf.writeString(buf, PROFILE_NAME);
    if (protocol >= 759) { // 1.19+
      Buf.writeVarInt(buf, 0); // properties
    }
    if (protocol >= 766 && protocol < 768) { // 1.20.5-1.21.1
      buf.writeBoolean(true); // strict error handling
    }
    if (protocol >= 776) { // 26.2+
      Buf.writeUuid(buf, SESSION_ID);
    }
    if (protocol >= 778) { // 26.4+
      buf.writeByte(0); // connection options: the limbo never compresses
    }
  }

  // --- configuration ---

  static void selectKnownPacks(ByteBuf buf, List<String> versions) {
    Buf.writeVarInt(buf, versions.size());
    for (String version : versions) {
      Buf.writeString(buf, KnownPacks.NAMESPACE);
      Buf.writeString(buf, KnownPacks.ID);
      Buf.writeString(buf, version);
    }
  }

  /** 1.20.2-1.20.4: every registry in one tag. */
  static void registryCodec(ByteBuf buf, int protocol) {
    Buf.writeCompoundTag(buf, RegistryData.get().codecConfigurationLegacy(), protocol);
  }

  /**
   * 1.20.5+: one registry per packet.
   *
   * @param withContents false when the client reads the entries from its own data pack
   */
  static void registry(ByteBuf buf, int protocol, String registry, boolean withContents) {
    RegistryData data = RegistryData.get();
    var entries = data.registryEntries(data.codecConfigurationModern(protocol), registry);
    Buf.writeString(buf, registry);
    Buf.writeVarInt(buf, entries.size());
    for (RegistryData.Entry entry : entries) {
      Buf.writeString(buf, entry.name());
      boolean write = withContents && entry.element() != null;
      buf.writeBoolean(write);
      if (write) {
        Buf.writeNetworkTag(buf, entry.element());
      }
    }
  }

  static void updateTags(ByteBuf buf, int protocol) {
    RegistryData data = RegistryData.get();
    data.writeTags(buf, data.tags(protocol));
  }

  // --- play ---

  /** Flying with no speed, so the client hangs still in the void. */
  static void playerAbilities(ByteBuf buf) {
    buf.writeByte(0x02);
    buf.writeFloat(0.0F);
    buf.writeFloat(0.1F);
  }

  static void positionAndLook(ByteBuf buf, int protocol) {
    if (protocol >= 768) { // 1.21.2+
      Buf.writeVarInt(buf, TELEPORT_ID);
      buf.writeDouble(0);
      buf.writeDouble(400);
      buf.writeDouble(0);
      buf.writeZero(3 * Double.BYTES); // velocity
      buf.writeZero(2 * Float.BYTES); // yaw and pitch
      buf.writeInt(0x08); // relative yaw
      return;
    }

    double y = protocol < 107 ? 64 : 400;
    if (protocol < 47) {
      y += 1.62F; // 1.7 clients expect the eye position
    }
    buf.writeDouble(0);
    buf.writeDouble(y);
    buf.writeDouble(0);
    buf.writeZero(2 * Float.BYTES); // yaw and pitch
    if (protocol >= 47) {
      buf.writeByte(0x08); // relative yaw
    } else {
      buf.writeBoolean(true); // on ground
    }
    if (protocol >= 107) {
      Buf.writeVarInt(buf, TELEPORT_ID);
    }
    if (protocol >= 755 && protocol <= 761) {
      buf.writeBoolean(false); // dismount vehicle
    }
  }

  static void spawnPosition(ByteBuf buf, int protocol) {
    if (protocol >= 773) { // 1.21.9+
      Buf.writeString(buf, JoinGameData.DIMENSION_NAME);
    }
    buf.writeLong(400); // x and z take the upper bits, both zero
    buf.writeFloat(0);
    if (protocol >= 773) {
      buf.writeFloat(0);
    }
  }

  /** Add-player entry in the format used before 1.19.3; only 1.16.4 clients need it. */
  static void playerInfo(ByteBuf buf) {
    Buf.writeVarInt(buf, 0); // add player
    Buf.writeVarInt(buf, 1); // one entry
    Buf.writeUuid(buf, PROFILE_UUID);
    Buf.writeString(buf, PROFILE_NAME);
    Buf.writeVarInt(buf, 0); // properties
    Buf.writeVarInt(buf, GAME_MODE_ADVENTURE);
    Buf.writeVarInt(buf, 60); // ping
    buf.writeBoolean(false); // no display name
  }

  /** A command tree of nothing but its root; the proxy adds its own commands to it. */
  static void declareCommands(ByteBuf buf) {
    Buf.writeVarInt(buf, 1); // node count
    buf.writeByte(0); // root node
    Buf.writeVarInt(buf, 0); // child count
    Buf.writeVarInt(buf, 0); // root node index
  }

  static void startWaitingForChunks(ByteBuf buf) {
    buf.writeByte(EVENT_START_WAITING_FOR_CHUNKS);
    buf.writeFloat(0);
  }

  static void emptyChunk(ByteBuf buf, int protocol, int x, int z) {
    buf.writeInt(x);
    buf.writeInt(z);

    if (protocol >= 770) { // 1.21.5+
      Buf.writeVarInt(buf, 1); // heightmap count
      Buf.writeVarInt(buf, 4); // motion blocking
      Buf.writeVarInt(buf, HEIGHTMAP_LONGS);
      buf.writeZero(HEIGHTMAP_LONGS * Long.BYTES);
    } else {
      var heightmaps =
          CompoundBinaryTag.builder()
              .put(
                  "MOTION_BLOCKING",
                  LongArrayBinaryTag.longArrayBinaryTag(new long[HEIGHTMAP_LONGS]))
              .build();
      Buf.writeCompoundTag(
          buf, CompoundBinaryTag.builder().put("root", heightmaps).build(), protocol);
    }

    Buf.writeVarInt(buf, EMPTY_SECTIONS_BYTES);
    buf.writeZero(EMPTY_SECTIONS_BYTES);
    Buf.writeVarInt(buf, 0); // block entities
    buf.writeBytes(protocol >= 777 ? LIGHT_BYTE_BIT_SETS : LIGHT);
  }

  static void keepAlive(ByteBuf buf, int protocol, long id) {
    if (protocol >= 340) { // 1.12.2+
      buf.writeLong(id);
    } else if (protocol >= 47) { // 1.8+
      Buf.writeVarInt(buf, (int) id);
    } else {
      buf.writeInt((int) id);
    }
  }

  private static JsonObject text(String content) {
    var component = new JsonObject();
    component.addProperty("text", content);
    return component;
  }
}
