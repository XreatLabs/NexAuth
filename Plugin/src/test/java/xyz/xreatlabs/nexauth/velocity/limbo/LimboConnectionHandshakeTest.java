/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Drives the limbo's state machine packet by packet through an embedded channel. */
class LimboConnectionHandshakeTest {

  private static final String MOTD = "NexAuth \"Limbo\" \\ test";
  private static final int STATUS = 1;
  private static final int LOGIN = 2;
  private static final int TRANSFER = 3;

  private final List<EmbeddedChannel> channels = new ArrayList<>();
  private LimboServer server = server(Forwarding.Mode.NONE, 100);

  @AfterEach
  void tearDown() {
    channels.forEach(EmbeddedChannel::finishAndReleaseAll);
    server.close();
  }

  private static LimboServer server(Forwarding.Mode mode, int maxPlayers) {
    // Never started: these tests only need its settings and player count.
    return new LimboServer(new LimboSettings(maxPlayers, MOTD, 5, 30, mode, "token".getBytes()));
  }

  private void use(Forwarding.Mode mode, int maxPlayers) {
    server.close();
    server = server(mode, maxPlayers);
  }

  private EmbeddedChannel connect() {
    var channel = new EmbeddedChannel(new LimboConnection(server));
    channels.add(channel);
    return channel;
  }

  private static void send(EmbeddedChannel channel, int id, Consumer<ByteBuf> body) {
    ByteBuf buf = Unpooled.buffer();
    Buf.writeVarInt(buf, id);
    body.accept(buf);
    channel.writeInbound(buf);
  }

  private static void handshake(EmbeddedChannel channel, int protocol, String host, int intent) {
    send(
        channel,
        0x00,
        buf -> {
          Buf.writeVarInt(buf, protocol);
          Buf.writeString(buf, host);
          buf.writeShort(25565);
          Buf.writeVarInt(buf, intent);
        });
  }

  private static void loginStart(EmbeddedChannel channel) {
    send(channel, 0x00, buf -> Buf.writeString(buf, "Kraters"));
  }

  /** Everything sent so far, split into packets without their length. */
  private static List<ByteBuf> packets(EmbeddedChannel channel) {
    ByteBuf all = Unpooled.buffer();
    for (ByteBuf out = channel.readOutbound(); out != null; out = channel.readOutbound()) {
      all.writeBytes(out);
      out.release();
    }
    List<ByteBuf> packets = new ArrayList<>();
    while (all.isReadable()) {
      packets.add(all.readSlice(Buf.readVarInt(all)));
    }
    return packets;
  }

  private static ByteBuf onlyPacket(EmbeddedChannel channel, int expectedId) {
    var packets = packets(channel);
    assertEquals(1, packets.size(), "expected exactly one packet");
    assertEquals(expectedId, Buf.readVarInt(packets.getFirst()));
    return packets.getFirst();
  }

  private static List<Integer> ids(EmbeddedChannel channel) {
    return packets(channel).stream().map(Buf::readVarInt).toList();
  }

  private static void assertDisconnected(EmbeddedChannel channel, String reason) {
    String json = Buf.readString(onlyPacket(channel, 0x00), 32767);
    assertEquals(reason, JsonParser.parseString(json).getAsJsonObject().get("text").getAsString());
    assertFalse(channel.isOpen(), "the limbo must close the connection");
  }

  private static int id(PacketRegistry.Out packet, int protocol) {
    return PacketRegistry.id(packet, protocol);
  }

  @Test
  void statusIsValidJsonAndPingIsEchoed() {
    var channel = connect();
    handshake(channel, 766, "localhost", STATUS);
    send(channel, 0x00, buf -> {});

    var json =
        JsonParser.parseString(Buf.readString(onlyPacket(channel, 0x00), 32767)).getAsJsonObject();
    assertEquals(
        MOTD, json.getAsJsonObject("description").get("text").getAsString(), json.toString());
    assertEquals(766, json.getAsJsonObject("version").get("protocol").getAsInt());
    assertEquals(100, json.getAsJsonObject("players").get("max").getAsInt());
    assertEquals(0, json.getAsJsonObject("players").get("online").getAsInt());

    send(channel, 0x01, buf -> buf.writeLong(0xCAFEBABEL));
    assertEquals(0xCAFEBABEL, onlyPacket(channel, 0x01).readLong());
    assertFalse(channel.isOpen());
  }

  @Test
  void loginBeforeTheConfigurationStateSpawnsRightAway() {
    var channel = connect();
    handshake(channel, 754, "localhost", LOGIN);
    loginStart(channel);

    var packets = packets(channel);
    ByteBuf success = packets.get(0);
    assertEquals(0x02, Buf.readVarInt(success));
    // Always the limbo's own profile, never the connecting player's.
    success.skipBytes(2 * Long.BYTES);
    assertEquals("NexAuth", Buf.readString(success, 256));
    assertFalse(success.isReadable(), "no trailing bytes at 754");

    ByteBuf joinGame = packets.get(1);
    assertEquals(id(PacketRegistry.Out.JOIN_GAME, 754), Buf.readVarInt(joinGame));
    assertEquals(0, joinGame.readInt(), "entity id is 0");
    assertEquals(id(PacketRegistry.Out.KEEP_ALIVE, 754), Buf.readVarInt(packets.getLast()));
    assertEquals(1, server.connectionCount());

    channel.close();
    assertEquals(0, server.connectionCount());
  }

  @ParameterizedTest
  @ValueSource(ints = {-1, 0, 3, 99999, Integer.MIN_VALUE, Integer.MAX_VALUE})
  void unsupportedProtocolsAreToldSo(int protocol) {
    var channel = connect();
    handshake(channel, protocol, "localhost", LOGIN);
    loginStart(channel);
    assertDisconnected(channel, "Unsupported client version");
  }

  @ParameterizedTest
  @ValueSource(ints = {766, 779})
  void configurationHappensOnceAndInOrder(int protocol) {
    var channel = connect();
    handshake(channel, protocol, "localhost", TRANSFER);
    send(channel, 0x03, buf -> {}); // acknowledging a login that has not happened
    assertEquals(List.of(), ids(channel));

    loginStart(channel);
    assertEquals(List.of(0x02), ids(channel));
    loginStart(channel);
    assertEquals(List.of(), ids(channel), "a second login start must be ignored");

    send(channel, 0x03, buf -> {});
    assertEquals(List.of(id(PacketRegistry.Out.SELECT_KNOWN_PACKS, protocol)), ids(channel));
    send(channel, 0x03, buf -> {}); // finishing a configuration that was not sent yet
    assertEquals(List.of(), ids(channel), "configuration must not be skipped");

    send(channel, 0x07, buf -> Buf.writeVarInt(buf, 0));
    var configuration = ids(channel);
    assertEquals(id(PacketRegistry.Out.FINISH_CONFIGURATION, protocol), configuration.getLast());
    send(channel, 0x07, buf -> Buf.writeVarInt(buf, 0));
    assertEquals(List.of(), ids(channel), "registries must not be sent again on request");

    send(channel, 0x03, buf -> {});
    var play = ids(channel);
    assertEquals(id(PacketRegistry.Out.JOIN_GAME, protocol), play.getFirst());
    for (int id = 0; id < 16; id++) {
      send(channel, id, buf -> buf.writeZero(16));
    }
    assertEquals(List.of(), ids(channel), "nothing sent while playing may trigger a response");
    assertEquals(1, server.connectionCount());
  }

  @ParameterizedTest
  @ValueSource(ints = {766, 770, 779})
  void clientsWithTheVanillaPackGetRegistriesWithoutTheirContents(int protocol) {
    var full = registries(protocol, false);
    var slim = registries(protocol, true);

    assertEquals(full.size(), slim.size());
    int fullBytes = full.stream().mapToInt(ByteBuf::readableBytes).sum();
    int slimBytes = slim.stream().mapToInt(ByteBuf::readableBytes).sum();
    assertTrue(slimBytes < fullBytes / 2, slimBytes + " of " + fullBytes + " bytes");
    // Same names in the same order, since the client derives numeric ids from the order.
    for (int i = 0; i < full.size(); i++) {
      assertEquals(names(full.get(i), protocol), names(slim.get(i), protocol));
    }
  }

  private List<ByteBuf> registries(int protocol, boolean knowsPack) {
    var channel = connect();
    handshake(channel, protocol, "localhost", LOGIN);
    loginStart(channel);
    send(channel, 0x03, buf -> {});
    ByteBuf offer = packets(channel).get(1);
    Buf.readVarInt(offer);
    send(
        channel,
        0x07,
        buf -> {
          if (knowsPack) {
            buf.writeBytes(offer);
          } else {
            Buf.writeVarInt(buf, 0);
          }
        });
    int registryData = id(PacketRegistry.Out.REGISTRY_DATA, protocol);
    return packets(channel).stream()
        .filter(packet -> packet.getByte(packet.readerIndex()) == registryData)
        .toList();
  }

  private static List<String> names(ByteBuf packet, int protocol) {
    Buf.readVarInt(packet);
    String registry = Buf.readString(packet, 32767);
    var known =
        RegistryData.get()
            .registryEntries(RegistryData.get().codecConfigurationModern(protocol), registry);
    List<String> names = new ArrayList<>(List.of(registry));
    int count = Buf.readVarInt(packet);
    for (int i = 0; i < count; i++) {
      names.add(Buf.readString(packet, 32767));
      if (packet.readBoolean()) {
        ByteBuf element = Unpooled.buffer();
        Buf.writeNetworkTag(element, known.get(i).element());
        assertEquals(element, packet.readSlice(element.readableBytes()));
      }
    }
    assertFalse(packet.isReadable(), registry + " must be fully consumed");
    return names;
  }

  @Test
  void sharedSnapshotsSurviveConnections() {
    for (int i = 0; i < 3; i++) {
      assertEquals(
          registries(779, true).size(), registries(779, true).size(), "every client gets them all");
    }
    channels.forEach(EmbeddedChannel::close);
    assertEquals(1, ProtocolSnapshot.of(779).spawn().refCnt());
    assertTrue(ProtocolSnapshot.of(779).spawn().isReadable());
  }

  @Test
  void fullLimboTurnsPlayersAwayUntilSomeoneLeaves() {
    use(Forwarding.Mode.NONE, 1);
    var first = connect();
    handshake(first, 754, "localhost", LOGIN);
    loginStart(first);
    assertEquals(1, server.connectionCount());

    var second = connect();
    handshake(second, 754, "localhost", LOGIN);
    loginStart(second);
    assertDisconnected(second, "Too many players connected");
    assertEquals(1, server.connectionCount(), "a refused player must not free or take a slot");

    first.close();
    var third = connect();
    handshake(third, 754, "localhost", LOGIN);
    loginStart(third);
    assertTrue(third.isOpen());
    assertEquals(1, server.connectionCount());
  }

  @Test
  void zeroMaxPlayersMeansNoLimit() {
    use(Forwarding.Mode.NONE, 0);
    for (int i = 0; i < 150; i++) {
      var channel = connect();
      handshake(channel, 754, "localhost", LOGIN);
      loginStart(channel);
      assertTrue(channel.isOpen());
    }
    assertEquals(150, server.connectionCount());
  }

  @Test
  void modernForwardingRequiresASignedAnswer() {
    use(Forwarding.Mode.MODERN, 100);
    var channel = connect();
    int messageId = requestForwarding(channel);

    loginStart(channel);
    send(channel, 0x03, buf -> {});
    assertEquals(List.of(), ids(channel), "nothing but the answer moves the login along");
    answer(channel, messageId + 1, false, 0);
    assertEquals(List.of(), ids(channel), "answers to other requests are ignored");

    answer(channel, messageId, false, 0);
    assertDisconnected(channel, "You need to connect with Velocity");

    var forged = connect();
    int forgedId = requestForwarding(forged);
    answer(forged, forgedId, true, 64);
    assertDisconnected(forged, "Can't verify forwarded player info");
    assertEquals(0, server.connectionCount());
  }

  private static void answer(
      EmbeddedChannel channel, int messageId, boolean understood, int dataBytes) {
    send(
        channel,
        0x02,
        buf -> {
          Buf.writeVarInt(buf, messageId);
          buf.writeBoolean(understood).writeZero(dataBytes);
        });
  }

  private static int requestForwarding(EmbeddedChannel channel) {
    handshake(channel, 766, "localhost", LOGIN);
    loginStart(channel);
    ByteBuf request = onlyPacket(channel, 0x04);
    int messageId = Buf.readVarInt(request);
    assertEquals("velocity:player_info", Buf.readString(request, 32767));
    assertFalse(request.isReadable(), "request carries no data");
    return messageId;
  }

  @Test
  void modernForwardingIsImpossibleBeforeLoginPluginMessages() {
    use(Forwarding.Mode.MODERN, 100);
    var channel = connect();
    handshake(channel, 340, "localhost", LOGIN);
    loginStart(channel);
    assertDisconnected(channel, "Modern player info forwarding requires Minecraft 1.13 or newer");
  }

  @ParameterizedTest
  @EnumSource(
      value = Forwarding.Mode.class,
      names = {"LEGACY", "BUNGEEGUARD"})
  void handshakeForwardingRefusesDirectConnections(Forwarding.Mode mode) {
    use(mode, 100);
    var direct = connect();
    handshake(direct, 766, "localhost", LOGIN);
    assertFalse(direct.isOpen());
    assertEquals(1, packets(direct).size(), "the reason must be sent before closing");

    var proxied = connect();
    String host = "localhost\0" + "10.0.0.5\0" + UUID.randomUUID();
    if (mode == Forwarding.Mode.BUNGEEGUARD) {
      host += "\0[{\"name\":\"bungeeguard-token\",\"value\":\"token\"}]";
    }
    handshake(proxied, 766, host, LOGIN);
    loginStart(proxied);
    assertEquals(List.of(0x02), ids(proxied));
  }

  @Test
  void malformedHandshakesCloseTheConnection() {
    var tooShort = connect();
    send(tooShort, 0x00, buf -> buf.writeByte(1));
    assertFalse(tooShort.isOpen());

    var unknownIntent = connect();
    handshake(unknownIntent, 766, "localhost", 9);
    assertFalse(unknownIntent.isOpen());
  }
}
