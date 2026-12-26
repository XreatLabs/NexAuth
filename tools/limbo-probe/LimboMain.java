import java.net.InetSocketAddress;
import xyz.xreatlabs.nexauth.velocity.limbo.*;

/** Runs the plugin's embedded limbo on its own. */
public class LimboMain {
  public static void main(String[] args) throws Exception {
    new LimboServer(new LimboSettings(100, "probe", 3, 30, Forwarding.Mode.NONE, new byte[0]))
        .start(new InetSocketAddress("127.0.0.1", Integer.parseInt(args[0])));
    Thread.sleep(600_000);
  }
}
