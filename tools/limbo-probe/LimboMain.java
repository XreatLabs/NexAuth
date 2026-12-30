import java.net.InetSocketAddress;
import xyz.xreatlabs.nexauth.velocity.limbo.*;

/** Runs the plugin's embedded limbo on its own. args: port [max players] */
public class LimboMain {
  public static void main(String[] args) throws Exception {
    int maxPlayers = args.length > 1 ? Integer.parseInt(args[1]) : 100;
    new LimboServer(new LimboSettings(maxPlayers, "probe", 3, 30, Forwarding.Mode.NONE, new byte[0]))
        .start(new InetSocketAddress("127.0.0.1", Integer.parseInt(args[0])));
    LimboServer.warmUp(); // as the plugin does when it starts
    Thread.sleep(600_000);
  }
}
