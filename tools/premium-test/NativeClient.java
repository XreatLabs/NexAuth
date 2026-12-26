import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.UUID;
import java.util.zip.Inflater;
import javax.crypto.Cipher;
import net.minecraft.util.crypto.*;

/**
 * A 26.4 premium login performed with Mojang's own client-side key exchange.
 *
 * <p>args: serverPort sessionPort name [ok|nojoin|badsig [protocol]]
 */
public class NativeClient {
  static InputStream in;
  static OutputStream out;
  static int threshold = -1;

  public static void main(String[] args) throws Exception {
    int port = Integer.parseInt(args[0]);
    String sessions = "http://127.0.0.1:" + args[1];
    String name = args[2], mode = args.length > 3 ? args[3] : "ok";
    int protocol = args.length > 4 ? Integer.parseInt(args[4]) : 779;
    var socket = new Socket("127.0.0.1", port);
    socket.setSoTimeout(15000);
    in = socket.getInputStream();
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

    var p = read();
    expect(p, 1);
    long salt = p.d.readLong();
    String serverId = p.string();
    byte[] serverKey = p.bytes();
    boolean auth = p.d.readBoolean();
    System.out.println("KEY serverId=" + serverId + " authenticate=" + auth);
    var pub = KeyFactory.getInstance("XDH").generatePublic(new X509EncodedKeySpec(serverKey));
    var exchange = SessionKeyExchange.createClientSide(name, protocol, salt, auth);
    var keys = exchange.createSessionKeys(new PublicPeerInfo(pub, serverId));
    if (!mode.equals("nojoin")) {
      var json =
          "{\"accessToken\":\"x\",\"selectedProfile\":\"11111111111111111111111111111111\",\"serverId\":\""
              + keys.computeKeysAuthenticationDigest()
              + "\"}";
      HttpClient.newHttpClient()
          .send(
              HttpRequest.newBuilder(URI.create(sessions + "/session/minecraft/join"))
                  .POST(HttpRequest.BodyPublishers.ofString(json))
                  .build(),
              HttpResponse.BodyHandlers.discarding());
    }
    byte[] sig = keys.computeIntegrityDigest();
    var ivs = new StreamCryptoUtils.IVGenerator(sig).generatePair();
    if (mode.equals("badsig")) {
      sig = sig.clone();
      sig[0] ^= 1;
    }
    b = new Body();
    b.bytes(exchange.publicKey().getEncoded());
    b.d.write(sig);
    send(1, b);

    p = read();
    expect(p, 6);
    System.out.println("APPLY_OPTIONS " + p.d.readByte());
    var side = SessionKeyExchange.DEFAULT_CLIENT_SIDE;
    var dec = Cipher.getInstance("AES/CFB8/NoPadding");
    dec.init(Cipher.DECRYPT_MODE, keys.inboundStreamKey(side), ivs.serverToClient());
    var enc = Cipher.getInstance("AES/CFB8/NoPadding");
    enc.init(Cipher.ENCRYPT_MODE, keys.outboundStreamKey(side), ivs.clientToServer());
    var rawIn = in;
    in =
        new FilterInputStream(rawIn) {
          public int read() throws IOException {
            int c = rawIn.read();
            return c < 0 ? c : dec.update(new byte[] {(byte) c})[0] & 0xFF;
          }

          public int read(byte[] data, int off, int len) throws IOException {
            int n = rawIn.read(data, off, len);
            if (n > 0) {
              var plain = dec.update(data, off, n);
              System.arraycopy(plain, 0, data, off, n);
            }
            return n;
          }
        };
    send(5, new Body());
    var rawOut = out;
    out =
        new FilterOutputStream(rawOut) {
          public void write(byte[] data, int off, int len) throws IOException {
            rawOut.write(enc.update(data, off, len));
          }
        };

    // 26.4 starts compressing only once the login is acknowledged.
    p = read();
    int compression = -1;
    if (p.id == 3) {
      compression = p.varInt();
      p = read();
    }
    expect(p, 2);
    var uuid = new UUID(p.d.readLong(), p.d.readLong());
    System.out.println("LOGIN_FINISHED (encrypted) " + uuid + " " + p.string());
    send(3, new Body());
    threshold = compression;
    for (int i = 0; i < 3; i++) {
      p = read();
      System.out.println("CONFIGURATION packet id=" + p.id + " after encrypted acknowledge");
    }
    socket.close();
    System.out.println("RESULT OK");
  }

  static void expect(Packet p, int id) throws IOException {
    if (p.id == id) return;
    if (p.id == 0) {
      System.out.println("RESULT DISCONNECT " + p.string());
      System.exit(3);
    }
    throw new IOException("expected " + id + " got " + p.id);
  }

  static final class Body {
    final ByteArrayOutputStream raw = new ByteArrayOutputStream();
    final DataOutputStream d = new DataOutputStream(raw);

    void varInt(int v) throws IOException {
      writeVarInt(d, v);
    }

    void string(String s) throws IOException {
      bytes(s.getBytes(StandardCharsets.UTF_8));
    }

    void bytes(byte[] v) throws IOException {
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

  static final class Packet {
    final DataInputStream d;
    int id;

    Packet(byte[] data) throws IOException {
      d = new DataInputStream(new ByteArrayInputStream(data));
    }

    int varInt() throws IOException {
      return readVarInt(d);
    }

    byte[] bytes() throws IOException {
      var v = new byte[varInt()];
      d.readFully(v);
      return v;
    }

    String string() throws IOException {
      return new String(bytes(), StandardCharsets.UTF_8);
    }
  }

  static Packet read() throws Exception {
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
    var p = new Packet(data);
    p.id = p.varInt();
    return p;
  }
}
