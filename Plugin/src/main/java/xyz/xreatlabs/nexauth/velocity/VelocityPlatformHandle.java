/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity;

import com.google.common.base.MoreObjects;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import xyz.xreatlabs.nexauth.api.PlatformHandle;
import xyz.xreatlabs.nexauth.api.server.ServerPing;

public class VelocityPlatformHandle implements PlatformHandle<Player, RegisteredServer> {
  private static final int PING_TIMEOUT_SECONDS = 5;

  private final VelocityNexAuth plugin;

  public VelocityPlatformHandle(VelocityNexAuth plugin) {
    this.plugin = plugin;
  }

  @Override
  public Audience getAudienceForPlayer(Player player) {
    return player;
  }

  @Override
  public UUID getUUIDForPlayer(Player player) {
    return player.getUniqueId();
  }

  @Override
  public CompletableFuture<Throwable> movePlayer(Player player, RegisteredServer to) {
    return player
        .createConnectionRequest(to)
        .connect()
        .handle(
            (result, throwable) -> {
              if (throwable != null) return throwable;
              if (result.isSuccessful()) return null;
              return new RuntimeException(
                  result
                      .getReasonComponent()
                      .map(
                          reason ->
                              "Failed to move player: "
                                  + PlainTextComponentSerializer.plainText().serialize(reason))
                      .orElse("Failed to move player: " + result.getStatus()));
            });
  }

  @Override
  public void kick(Player player, Component reason) {
    player.disconnect(reason);
  }

  @Override
  public RegisteredServer getServer(String name, boolean limbo) {
    Optional<RegisteredServer> serverOptional = plugin.getServer().getServer(name);
    if (serverOptional.isPresent()) return serverOptional.get();
    if (!limbo) return null;
    var integration = plugin.getLimboIntegration();
    return integration == null ? null : integration.createLimbo(name);
  }

  @Override
  public Class<RegisteredServer> getServerClass() {
    return RegisteredServer.class;
  }

  @Override
  public Class<Player> getPlayerClass() {
    return Player.class;
  }

  @Override
  public String getIP(Player player) {
    return player.getRemoteAddress().getAddress().getHostAddress();
  }

  @Override
  public ServerPing ping(RegisteredServer server) {
    try {
      var players = server.ping().get(PING_TIMEOUT_SECONDS, TimeUnit.SECONDS).getPlayers();

      return players
          .map(value -> new ServerPing(value.getMax() == -1 ? Integer.MAX_VALUE : value.getMax()))
          .orElse(null);

    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    } catch (ExecutionException | TimeoutException e) {
      plugin.getLogger().debug("Failed to ping server " + getServerName(server), e);
      return null;
    }
  }

  @Override
  public Collection<RegisteredServer> getServers() {
    return plugin.getServer().getAllServers();
  }

  @Override
  public String getServerName(RegisteredServer server) {
    return server.getServerInfo().getName();
  }

  @Override
  public int getConnectedPlayers(RegisteredServer server) {
    return server.getPlayersConnected().size();
  }

  @Override
  public String getPlayersServerName(Player player) {
    var server = player.getCurrentServer();

    return server.map(serverConnection -> serverConnection.getServerInfo().getName()).orElse(null);
  }

  @Override
  public String getPlayersVirtualHost(Player player) {
    var virt = player.getVirtualHost().orElse(null);

    return virt == null ? null : virt.getHostString();
  }

  @Override
  public String getUsernameForPlayer(Player player) {
    return player.getUsername();
  }

  @Override
  public String getPlatformIdentifier() {
    return "velocity";
  }

  @Override
  public ProxyData getProxyData() {
    return new ProxyData(
        plugin.getServer().getVersion().toString(),
        getServers().stream().map(Object::toString).toList(),
        plugin.getServer().getPluginManager().getPlugins().stream()
            .map(
                plugin ->
                    MoreObjects.toStringHelper(plugin.getInstance().orElse(null))
                        .add("desc", plugin.getDescription().toString())
                        .toString())
            .toList(),
        plugin.getServerHandler().getLimboServers().stream().map(Object::toString).toList(),
        plugin.getServerHandler().getLobbyServers().values().stream()
            .map(Object::toString)
            .toList());
  }
}
