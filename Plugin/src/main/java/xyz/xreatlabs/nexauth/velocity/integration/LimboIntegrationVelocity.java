/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.integration;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import xyz.xreatlabs.nexauth.api.Logger;
import xyz.xreatlabs.nexauth.api.integration.LimboIntegration;
import xyz.xreatlabs.nexauth.velocity.limbo.Forwarding;
import xyz.xreatlabs.nexauth.velocity.limbo.LimboServer;
import xyz.xreatlabs.nexauth.velocity.limbo.LimboSettings;
import xyz.xreatlabs.nexauth.velocity.limbo.LimboTransport;

/** Starts embedded limbo servers on this machine and registers them with the proxy. */
public class LimboIntegrationVelocity implements LimboIntegration<RegisteredServer>, AutoCloseable {

  private static final String MOTD = "NexAuth Limbo";
  private static final int KEEP_ALIVE_INTERVAL_SECONDS = 10;
  private static final int READ_TIMEOUT_SECONDS = 30;

  private final ProxyServer proxyServer;
  private final Logger logger;
  private final PortRange ports;
  private final int maxPlayers;
  private final List<LimboServer> servers = new ArrayList<>();
  private LimboTransport transport;

  public LimboIntegrationVelocity(
      ProxyServer proxyServer, Logger logger, String portRange, int maxPlayers) {
    this.proxyServer = proxyServer;
    this.logger = logger;
    this.ports = PortRange.parse(portRange);
    this.maxPlayers = maxPlayers;
  }

  @Override
  public synchronized RegisteredServer createLimbo(String serverName) {
    if (transport == null) {
      transport = new LimboTransport();
      CompletableFuture.runAsync(LimboServer::warmUp)
          .exceptionally(
              e -> {
                logger.warn("Could not prepare the limbo ahead of the first player", e);
                return null;
              });
    }

    var server =
        new LimboServer(
            new LimboSettings(
                maxPlayers,
                MOTD,
                KEEP_ALIVE_INTERVAL_SECONDS,
                READ_TIMEOUT_SECONDS,
                forwardingMode(),
                forwardingSecret()),
            transport);
    var address = start(server);
    servers.add(server);
    logger.info("Started limbo %s on %s".formatted(serverName, address));
    return proxyServer.registerServer(new ServerInfo(serverName, address));
  }

  /**
   * Binds the first free port of the range. Only this proxy may reach the limbo, so it listens on
   * the loopback interface: players connecting to it directly would bypass the proxy.
   */
  private InetSocketAddress start(LimboServer server) {
    IOException last = null;
    for (int port = ports.first(); port <= ports.last(); port++) {
      try {
        return server.start(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
      } catch (IOException e) {
        last = e;
      }
    }
    throw new IllegalStateException(
        "Cannot find a free port for the limbo server in " + ports, last);
  }

  private Forwarding.Mode forwardingMode() {
    // The API does not expose forwarding, so ask the proxy's configuration class.
    try {
      return Forwarding.Mode.valueOf(configurationValue("getPlayerInfoForwardingMode").toString());
    } catch (ReflectiveOperationException | RuntimeException e) {
      logger.warn("Cannot read the proxy's forwarding mode, the limbo will not check it", e);
      return Forwarding.Mode.NONE;
    }
  }

  private byte[] forwardingSecret() {
    try {
      return (byte[]) configurationValue("getForwardingSecret");
    } catch (ReflectiveOperationException | RuntimeException e) {
      logger.warn("Cannot read the proxy's forwarding secret", e);
      return new byte[0];
    }
  }

  private Object configurationValue(String getter) throws ReflectiveOperationException {
    Object configuration = proxyServer.getConfiguration();
    return configuration.getClass().getMethod(getter).invoke(configuration);
  }

  /** Disconnects everyone in the limbos and frees their ports and threads. */
  @Override
  public synchronized void close() {
    servers.forEach(LimboServer::close);
    servers.clear();
    if (transport != null) {
      transport.close();
      transport = null;
    }
  }

  /** Ports the limbo may use, both ends included. */
  record PortRange(int first, int last) {

    PortRange {
      if (first < 1 || last > 65535 || first > last) {
        throw new IllegalArgumentException("Invalid limbo-port-range %d-%d".formatted(first, last));
      }
    }

    /** Parses {@code 30000-40000}, or a single port. */
    static PortRange parse(String range) {
      String[] split = range.split("-", 2);
      try {
        int first = Integer.parseInt(split[0].trim());
        return new PortRange(first, split.length == 1 ? first : Integer.parseInt(split[1].trim()));
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException(
            "Invalid limbo-port-range '%s', expected for example 30000-40000".formatted(range), e);
      }
    }

    @Override
    public String toString() {
      return first + "-" + last;
    }
  }
}
