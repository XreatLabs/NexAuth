import com.google.gson.*;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.Inflater;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.KnownPacksManager;
import net.minecraft.client.multiplayer.RegistryDataCollector;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.*;
import net.minecraft.network.protocol.configuration.*;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.login.*;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.repository.KnownPack;

/**
 * Joins a server offline and decodes every packet with the vanilla client's own codecs and registry
 * loader, so anything a real client of that version would reject fails here. Without a command it
 * passes on the first keepalive; with one it sends it and expects to be moved to a second server.
 *
 * <p>Like a real client it confirms the vanilla data pack when a server offers it, and then fills in
 * registries sent without contents from its own files. {@code -Dprobe.packs=none} denies having it,
 * so that the server has to send everything.
 *
 * <p>args: port packets.json name [command]
 */
public class Probe {
  static final PrintStream console = System.out;
  static final boolean NO_PACKS = "none".equals(System.getProperty("probe.packs"));
  static InputStream in;
  static OutputStream out;
  static int threshold = -1;
  static JsonObject ids;
  static final Map<String, Integer> seen = new TreeMap<>();

  static int id(String state, String name) {
    return ids.getAsJsonObject(state)
        .getAsJsonObject("serverbound")
        .getAsJsonObject("minecraft:" + name)
        .get("protocol_id")
        .getAsInt();
  }

  public static void main(String[] args) {
    try {
      run(args);
      System.exit(0);
    } catch (Throwable t) {
      console.println("seen " + seen);
      console.println("RESULT FAIL " + t);
      for (Throwable c = t.getCause(); c != null; c = c.getCause())
        console.println("  caused by " + c);
      System.exit(1);
    }
  }

  static void run(String[] args) throws Exception {
    SharedConstants.tryDetectVersion();
    Bootstrap.bootStrap();
    int protocol = SharedConstants.getProtocolVersion();
    int port = Integer.parseInt(args[0]);
    ids = JsonParser.parseString(Files.readString(Path.of(args[1]))).getAsJsonObject();
    String name = args[2];
    String command = args.length > 3 ? args[3] : null;

    var socket = new Socket("127.0.0.1", port);
    socket.setSoTimeout(20000);
    in = new BufferedInputStream(socket.getInputStream());
    out = socket.getOutputStream();
    var b = new Body();
    b.varInt(protocol);
    b.string("localhost");
    b.d.writeShort(port);
    b.varInt(2);
    send(0, b);
    b = new Body();
    b.string(name);
    b.d.writeLong(1);
    b.d.writeLong(2);
    send(0, b);

    int pendingThreshold = -1;
    var login = LoginProtocols.CLIENTBOUND.codec();
    while (true) {
      Object p = decode(login);
      record("login", p);
      if (p.getClass().getSimpleName().contains("Compression")) {
        int value = (int) member(p, "compressionThreshold", "getCompressionThreshold");
        if (protocol >= 778) pendingThreshold = value;
        else threshold = value;
      } else if (p instanceof ClientboundLoginDisconnectPacket d) {
        throw new IOException("disconnected: " + d.reason());
      } else if (p instanceof ClientboundLoginFinishedPacket) {
        break;
      }
    }
    send(3, new Body()); // login_acknowledged
    if (pendingThreshold >= 0) threshold = pendingThreshold;

    RegistryAccess.Frozen registries = configure();
    var play =
        GameProtocols.CLIENTBOUND_TEMPLATE
            .bind(RegistryFriendlyByteBuf.decorator(registries))
            .codec();
    long end = System.currentTimeMillis() + 14000;
    boolean commandSent = false;
    int joins = 0;
    long joinedAt = 0;
    while (System.currentTimeMillis() < end) {
      Object p = decode(play);
      String type = record("play", p);
      if (type.equals("ClientboundLoginPacket")) {
        joins++;
        joinedAt = System.currentTimeMillis();
        console.println("joined world #" + joins);
      } else if (p
          instanceof net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket c) {
        // The client parses the section data after decoding the packet.
        var data =
            (net.minecraft.network.FriendlyByteBuf)
                member(member(c, "chunkData", "getChunkData"), "getReadBuffer");
        var factory = net.minecraft.world.level.chunk.PalettedContainerFactory.create(registries);
        for (int section = 0; section < 24; section++) {
          new net.minecraft.world.level.chunk.LevelChunkSection(factory).read(data);
        }
        if (data.isReadable())
          throw new IOException(data.readableBytes() + " bytes of chunk data unread");
      } else if (p instanceof ClientboundKeepAlivePacket k) {
        var body = new Body();
        body.d.writeLong(k.getId());
        send(id("play", "keep_alive"), body);
        if (command == null && joins > 0) break;
      } else if (p instanceof ClientboundDisconnectPacket d) {
        throw new IOException("disconnected: " + d.reason().getString());
      } else if (type.equals("ClientboundSystemChatPacket")) {
        console.println(
            "chat "
                + p.getClass()
                    .getMethod("content")
                    .invoke(p)
                    .getClass()
                    .getMethod("getString")
                    .invoke(p.getClass().getMethod("content").invoke(p)));
      } else if (p.getClass().getSimpleName().equals("ClientboundStartConfigurationPacket")) {
        console.println("server switch: reconfiguring");
        send(id("play", "configuration_acknowledged"), new Body());
        registries = configure();
        play =
            GameProtocols.CLIENTBOUND_TEMPLATE
                .bind(RegistryFriendlyByteBuf.decorator(registries))
                .codec();
      }
      if (command != null
          && !commandSent
          && joins == 1
          && System.currentTimeMillis() - joinedAt > 500) {
        var body = new Body();
        body.string(command);
        send(id("play", "chat_command"), body);
        commandSent = true;
      }
      if (command != null && joins >= 2 && System.currentTimeMillis() - joinedAt > 3000) break;
    }
    if (joins < (command == null ? 1 : 2))
      throw new IOException("only joined " + joins + " world(s)");
    console.println("seen " + seen);
    console.println("RESULT OK protocol " + protocol);
  }

  @SuppressWarnings({"unchecked", "rawtypes"})
  static RegistryAccess.Frozen configure() throws Exception {
    var config = ConfigurationProtocols.CLIENTBOUND.codec();
    var collector = new RegistryDataCollector();
    var packs = new KnownPacksManager();
    while (true) {
      Object p = decode(config);
      record("configuration", p);
      if (p instanceof ClientboundSelectKnownPacks offer) {
        var known = NO_PACKS ? List.<KnownPack>of() : packs.trySelectingPacks(offer.knownPacks());
        console.println("known packs: " + known.size() + " of " + offer.knownPacks().size());
        var body = new Body();
        body.varInt(known.size());
        for (var pack : known) {
          body.string(pack.namespace());
          body.string(pack.id());
          body.string(pack.version());
        }
        send(id("configuration", "select_known_packs"), body);
      } else if (p instanceof ClientboundRegistryDataPacket r) {
        collector.appendContents(r.registry(), r.entries());
      } else if (p instanceof ClientboundUpdateTagsPacket t) {
        collector.appendTags((Map) member(t, "tags", "getTags"));
      } else if (p instanceof ClientboundKeepAlivePacket k) {
        var body = new Body();
        body.d.writeLong(k.getId());
        send(id("configuration", "keep_alive"), body);
      } else if (p instanceof ClientboundDisconnectPacket d) {
        throw new IOException("disconnected: " + d.reason().getString());
      } else if (p instanceof ClientboundFinishConfigurationPacket) {
        var registries =
            collector.collectGameRegistries(
                NO_PACKS ? location -> Optional.empty() : packs.createResourceManager(),
                RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY),
                false);
        console.println(
            "registries loaded by the client loader: " + registries.listRegistryKeys().count());
        send(id("configuration", "finish_configuration"), new Body());
        return registries;
      }
    }
  }

  /** Accessor names changed between 26.x releases. */
  static Object member(Object target, String... names) throws Exception {
    for (var name : names) {
      for (var method : target.getClass().getMethods()) {
        if (method.getName().equals(name) && method.getParameterCount() == 0)
          return method.invoke(target);
      }
    }
    throw new NoSuchMethodException(String.join("/", names));
  }

  static String record(String state, Object packet) {
    var type = packet.getClass().getSimpleName();
    seen.merge(state + "/" + type, 1, Integer::sum);
    return type;
  }

  @SuppressWarnings({"unchecked", "rawtypes"})
  static Object decode(net.minecraft.network.codec.StreamCodec codec) throws Exception {
    byte[] frame = read();
    ByteBuf buf = Unpooled.wrappedBuffer(frame);
    try {
      Object packet = codec.decode(buf);
      if (buf.isReadable()) {
        throw new IOException(
            packet.getClass().getSimpleName() + " left " + buf.readableBytes() + " bytes unread");
      }
      return packet;
    } catch (Exception e) {
      throw new IOException(
          "cannot decode frame " + HexFormat.of().formatHex(frame, 0, Math.min(frame.length, 24)),
          e);
    }
  }

  static final class Body {
    final ByteArrayOutputStream raw = new ByteArrayOutputStream();
    final DataOutputStream d = new DataOutputStream(raw);

    void varInt(int v) throws IOException {
      writeVarInt(d, v);
    }

    void string(String s) throws IOException {
      var v = s.getBytes(StandardCharsets.UTF_8);
      varInt(v.length);
      d.write(v);
    }
  }

  static void writeVarInt(OutputStream o, int v) throws IOException {
    while ((v & ~0x7F) != 0) {
      o.write(v & 0x7F | 0x80);
      v >>>= 7;
    }
    o.write(v);
  }

  static int readVarInt(InputStream i) throws IOException {
    int v = 0, s = 0, c;
    do {
      c = i.read();
      if (c < 0) throw new EOFException("connection closed");
      v |= (c & 0x7F) << s;
      s += 7;
    } while ((c & 0x80) != 0);
    return v;
  }

  static void send(int id, Body body) throws IOException {
    var f = new ByteArrayOutputStream();
    if (threshold >= 0) writeVarInt(f, 0);
    writeVarInt(f, id);
    f.write(body.raw.toByteArray());
    var framed = new ByteArrayOutputStream();
    writeVarInt(framed, f.size());
    f.writeTo(framed);
    out.write(framed.toByteArray());
    out.flush();
  }

  static byte[] read() throws Exception {
    int len = readVarInt(in);
    var data = new byte[len];
    new DataInputStream(in).readFully(data);
    if (threshold >= 0) {
      var src = new ByteArrayInputStream(data);
      int size = readVarInt(src);
      var rest = src.readAllBytes();
      if (size > 0) {
        var z = new Inflater();
        z.setInput(rest);
        data = new byte[size];
        z.inflate(data);
      } else data = rest;
    }
    return data;
  }
}
