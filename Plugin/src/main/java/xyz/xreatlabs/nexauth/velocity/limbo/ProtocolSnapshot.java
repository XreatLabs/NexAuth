/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import com.google.common.base.Supplier;
import com.google.common.base.Suppliers;
import io.netty.buffer.ByteBuf;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Everything the limbo sends that is the same for every player of a protocol, framed and ready to
 * write. Each step of a join is one buffer, encoded when the first client needs it and then shared
 * by all connections, so a join costs four writes and no serialization.
 */
final class ProtocolSnapshot {

  private static final ConcurrentMap<Integer, ProtocolSnapshot> SNAPSHOTS =
      new ConcurrentHashMap<>();

  private final Supplier<ByteBuf> loginSuccess;
  private final Supplier<ByteBuf> configuration;
  private final Supplier<ByteBuf> fullRegistries;
  private final Supplier<ByteBuf> knownRegistries;
  private final Supplier<ByteBuf> spawn;

  private ProtocolSnapshot(int protocol) {
    loginSuccess = Suppliers.memoize(() -> encodeLoginSuccess(protocol));
    configuration = Suppliers.memoize(() -> encodeConfiguration(protocol));
    fullRegistries = Suppliers.memoize(() -> encodeRegistries(protocol, true));
    knownRegistries = Suppliers.memoize(() -> encodeRegistries(protocol, false));
    spawn = Suppliers.memoize(() -> encodeSpawn(protocol));
  }

  /** The number of snapshots is bounded by the protocols {@link PacketRegistry} supports. */
  static ProtocolSnapshot of(int protocol) {
    if (!PacketRegistry.supported(protocol)) {
      throw new IllegalArgumentException("Unsupported protocol " + protocol);
    }
    return SNAPSHOTS.computeIfAbsent(protocol, ProtocolSnapshot::new);
  }

  /** Encodes everything a vanilla client of this protocol will ask for. */
  void warmUp(int protocol) {
    loginSuccess.get();
    if (protocol >= PacketRegistry.CONFIGURATION_PROTOCOL) {
      configuration.get();
    }
    if (protocol >= PacketRegistry.KNOWN_PACKS_PROTOCOL) {
      knownRegistries.get();
    }
    spawn.get();
  }

  ByteBuf loginSuccess() {
    return loginSuccess.get().duplicate();
  }

  /** What opens the configuration state: the known packs offer, or before 1.20.5 all of it. */
  ByteBuf configuration() {
    return configuration.get().duplicate();
  }

  /** Registries, tags and the end of the configuration state (1.20.5+). */
  ByteBuf registries(boolean clientKnowsPack) {
    return (clientKnowsPack ? knownRegistries : fullRegistries).get().duplicate();
  }

  ByteBuf spawn() {
    return spawn.get().duplicate();
  }

  private static ByteBuf encodeLoginSuccess(int protocol) {
    return new PacketFrames.Batch(protocol)
        .add(PacketRegistry.Out.LOGIN_SUCCESS, buf -> LimboPackets.loginSuccess(buf, protocol))
        .build();
  }

  private static ByteBuf encodeConfiguration(int protocol) {
    var batch = new PacketFrames.Batch(protocol);
    if (protocol >= PacketRegistry.KNOWN_PACKS_PROTOCOL) {
      batch.add(
          PacketRegistry.Out.SELECT_KNOWN_PACKS,
          buf -> LimboPackets.selectKnownPacks(buf, KnownPacks.versions(protocol)));
    } else {
      batch
          .add(PacketRegistry.Out.REGISTRY_DATA, buf -> LimboPackets.registryCodec(buf, protocol))
          .add(PacketRegistry.Out.FINISH_CONFIGURATION, buf -> {});
    }
    return batch.build();
  }

  private static ByteBuf encodeRegistries(int protocol, boolean withContents) {
    var batch = new PacketFrames.Batch(protocol);
    for (String registry : RegistryData.get().codecConfigurationModern(protocol).keySet()) {
      batch.add(
          PacketRegistry.Out.REGISTRY_DATA,
          buf -> LimboPackets.registry(buf, protocol, registry, withContents));
    }
    return batch
        .add(PacketRegistry.Out.UPDATE_TAGS, buf -> LimboPackets.updateTags(buf, protocol))
        .add(PacketRegistry.Out.FINISH_CONFIGURATION, buf -> {})
        .build();
  }

  private static ByteBuf encodeSpawn(int protocol) {
    var batch =
        new PacketFrames.Batch(protocol)
            .add(PacketRegistry.Out.JOIN_GAME, buf -> JoinGameData.write(buf, protocol))
            .add(PacketRegistry.Out.PLAYER_ABILITIES, LimboPackets::playerAbilities)
            .add(
                PacketRegistry.Out.POSITION_LOOK,
                buf -> LimboPackets.positionAndLook(buf, protocol));
    if (protocol >= 761) { // 1.19.3+ keeps the loading screen up without it
      batch.add(
          PacketRegistry.Out.SPAWN_POSITION, buf -> LimboPackets.spawnPosition(buf, protocol));
    }
    if (protocol == 754) { // only 1.16.4 needs its own tab list entry
      batch.add(PacketRegistry.Out.PLAYER_INFO, LimboPackets::playerInfo);
    }
    batch.add(PacketRegistry.Out.DECLARE_COMMANDS, LimboPackets::declareCommands);
    if (protocol >= 765) { // 1.20.3+ waits for the chunks around the player
      batch.add(PacketRegistry.Out.START_WAITING_CHUNKS, LimboPackets::startWaitingForChunks);
      for (int x = -1; x <= 1; x++) {
        for (int z = -1; z <= 1; z++) {
          int chunkX = x;
          int chunkZ = z;
          batch.add(
              PacketRegistry.Out.CHUNK_DATA,
              buf -> LimboPackets.emptyChunk(buf, protocol, chunkX, chunkZ));
        }
      }
    }
    return batch.build();
  }
}
