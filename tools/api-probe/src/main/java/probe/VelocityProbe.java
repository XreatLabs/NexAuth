package probe;

import com.google.inject.Inject;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;

public final class VelocityProbe {
  private final ProxyServer server;
  private Runnable cleanup;

  @Inject
  public VelocityProbe(ProxyServer server) {
    this.server = server;
  }

  @Subscribe(order = PostOrder.LAST)
  public void start(ProxyInitializeEvent event) {
    var instance = server.getPluginManager().getPlugin("nexauth").orElseThrow()
        .getInstance().orElseThrow();
    cleanup = ConsumerProbe.attach(instance, Player.class, RegisteredServer.class);
  }

  @Subscribe
  public void stop(ProxyShutdownEvent event) {
    if (cleanup != null) cleanup.run();
  }
}
