import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Load test for the embedded limbo: many clients log in at once, walk through configuration and hold
 * the play state. Speaks the raw protocol, so it can compare two builds of the plugin.
 *
 * <pre>
 * ./gradlew shadowJar
 * CP=Plugin/build/libs/NexAuth.jar:run/velocity/server.jar
 * javac -d /tmp/limbo-bench -cp $CP tools/limbo-probe/LimboMain.java tools/limbo-bench/LimboBench.java
 * java -cp /tmp/limbo-bench:$CP LimboMain 30500 0 &
 * java -cp /tmp/limbo-bench LimboBench 30500 $! 779 2000 200
 * </pre>
 *
 * args: port, server pid (0 to skip CPU figures), protocol, joins, concurrency
 */
public class LimboBench {
  static final AtomicLong received = new AtomicLong();
  static final AtomicLong reads = new AtomicLong();

  public static void main(String[] args) throws Exception {
    int port = Integer.parseInt(args[0]);
    long pid = Long.parseLong(args[1]);
    int protocol = Integer.parseInt(args[2]);
    int joins = Integer.parseInt(args[3]);
    int concurrency = Integer.parseInt(args[4]);

    long first = join(port, protocol, "First");
    run(port, protocol, joins, concurrency); // warm-up
    received.set(0);
    reads.set(0);
    long cpuBefore = cpuMillis(pid);
    long start = System.nanoTime();
    long[] latencies = run(port, protocol, joins, concurrency);
    double seconds = (System.nanoTime() - start) / 1e9;
    long cpu = cpuMillis(pid) - cpuBefore;
    Arrays.sort(latencies);
    System.out.printf(
        Locale.ROOT,
        "protocol %d: first join %.1f ms | %d joins, %d at once: %.0f joins/s, p50 %.2f ms, p99"
            + " %.2f ms | server CPU %.3f ms/join | %d bytes, %.1f socket reads per join%n",
        protocol,
        first / 1e6,
        joins,
        concurrency,
        joins / seconds,
        latencies[latencies.length / 2] / 1e6,
        latencies[(int) (latencies.length * 0.99)] / 1e6,
        cpu / (double) joins,
        received.get() / joins,
        reads.get() / (double) joins);
  }

  static long[] run(int port, int protocol, int joins, int concurrency) throws Exception {
    var latencies = new long[joins];
    var next = new AtomicInteger();
    var workers = new ArrayList<Future<?>>();
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      for (int i = 0; i < concurrency; i++) {
        workers.add(
            pool.submit(
                () -> {
                  for (int n; (n = next.getAndIncrement()) < joins; ) {
                    latencies[n] = join(port, protocol, "Bench" + n);
                  }
                  return null;
                }));
      }
      for (var worker : workers) worker.get();
    }
    return latencies;
  }

  /** Nanoseconds from connecting until the last play packet of the join arrived. */
  static long join(int port, int protocol, String name) throws Exception {
    long start = System.nanoTime();
    try (var socket = new Socket("127.0.0.1", port)) {
      socket.setTcpNoDelay(true);
      socket.setSoTimeout(20000);
      var in = new DataInputStream(new BufferedInputStream(new Counting(socket), 65536));
      var out = socket.getOutputStream();
      var handshake = new Body(0);
      handshake.varInt(protocol);
      handshake.string("localhost");
      handshake.data.writeShort(port);
      handshake.varInt(2);
      var login = new Body(0);
      login.string(name);
      if (protocol >= 764) {
        login.data.writeLong(1);
        login.data.writeLong(2);
      }
      var opening = new ByteArrayOutputStream();
      opening.write(handshake.frame());
      opening.write(login.frame());
      out.write(opening.toByteArray());

      expect(in, 2); // login success
      if (protocol >= 764) {
        out.write(new Body(3).frame()); // login acknowledged
        if (protocol >= 766) {
          read(in); // known packs
          var packs = new Body(7);
          packs.varInt(0);
          out.write(packs.frame());
        }
        while (read(in).length > 1) {} // registries and tags; finish configuration has no body
        out.write(new Body(protocol >= 766 ? 3 : 2).frame());
      }
      // The keepalive is the only play packet of this size: an id and a long (or less, earlier).
      int keepAlive = protocol >= 340 ? 9 : 0;
      while (true) {
        int length = read(in).length;
        if (keepAlive == 0 ? length <= 6 && length > 3 : length == keepAlive) break;
      }
    }
    return System.nanoTime() - start;
  }

  static void expect(DataInputStream in, int id) throws IOException {
    var packet = read(in);
    if (packet[0] != id) {
      throw new IOException("expected " + id + ": " + new String(packet, StandardCharsets.UTF_8));
    }
  }

  static byte[] read(DataInputStream in) throws IOException {
    int length = 0;
    for (int shift = 0; ; shift += 7) {
      int b = in.readUnsignedByte();
      length |= (b & 0x7F) << shift;
      if ((b & 0x80) == 0) break;
    }
    var packet = new byte[length];
    in.readFully(packet);
    return packet;
  }

  /** User and kernel time of the server process, 10 ms resolution. */
  static long cpuMillis(long pid) throws IOException {
    if (pid == 0) return 0;
    var stat = Files.readString(Path.of("/proc/" + pid + "/stat"));
    var fields = stat.substring(stat.lastIndexOf(')') + 2).split(" ");
    return (Long.parseLong(fields[11]) + Long.parseLong(fields[12])) * 10;
  }

  static final class Counting extends FilterInputStream {
    Counting(Socket socket) throws IOException {
      super(socket.getInputStream());
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
      int n = super.read(b, off, len);
      reads.incrementAndGet();
      if (n > 0) received.addAndGet(n);
      return n;
    }
  }

  static final class Body {
    final ByteArrayOutputStream raw = new ByteArrayOutputStream();
    final DataOutputStream data = new DataOutputStream(raw);

    Body(int id) throws IOException {
      varInt(id);
    }

    void varInt(int value) throws IOException {
      while ((value & ~0x7F) != 0) {
        data.write(value & 0x7F | 0x80);
        value >>>= 7;
      }
      data.write(value);
    }

    void string(String value) throws IOException {
      var bytes = value.getBytes(StandardCharsets.UTF_8);
      varInt(bytes.length);
      data.write(bytes);
    }

    byte[] frame() throws IOException {
      var framed = new ByteArrayOutputStream();
      int length = raw.size();
      while ((length & ~0x7F) != 0) {
        framed.write(length & 0x7F | 0x80);
        length >>>= 7;
      }
      framed.write(length);
      raw.writeTo(framed);
      return framed.toByteArray();
    }
  }
}
