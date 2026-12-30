/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.server;

import static xyz.xreatlabs.nexauth.common.config.ConfigurationKeys.*;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.google.common.collect.HashMultimap;
import com.google.common.collect.Multimap;
import com.google.common.collect.Multimaps;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.Nullable;
import xyz.xreatlabs.nexauth.api.database.User;
import xyz.xreatlabs.nexauth.api.event.exception.EventCancelledException;
import xyz.xreatlabs.nexauth.api.server.ServerHandler;
import xyz.xreatlabs.nexauth.api.server.ServerPing;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.config.ConfigurationKeys;
import xyz.xreatlabs.nexauth.common.event.events.AuthenticLimboServerChooseEvent;
import xyz.xreatlabs.nexauth.common.event.events.AuthenticLobbyServerChooseEvent;

public class AuthenticServerHandler<P, S> implements ServerHandler<P, S> {

  /** How long a server found offline is believed to be, when there is no other to choose. */
  private static final long OFFLINE_NANOS = TimeUnit.SECONDS.toNanos(1);

  /** Null ping: the server did not answer. */
  private record PingResult(@Nullable ServerPing ping, long time) {}

  private final LoadingCache<S, PingResult> pingCache;
  private final AuthenticNexAuth<P, S> plugin;
  private final Collection<S> limboServers;
  private final Multimap<String, S> lobbyServers;

  public AuthenticServerHandler(AuthenticNexAuth<P, S> plugin) {
    this.plugin = plugin;

    this.lobbyServers = Multimaps.synchronizedSetMultimap(HashMultimap.create());
    this.limboServers = new CopyOnWriteArrayList<>();

    this.pingCache =
        Caffeine.newBuilder().build(server -> new PingResult(ping(server), System.nanoTime()));

    plugin.repeat(() -> pingCache.refreshAll(pingCache.asMap().keySet()), 10000, 10000);

    var handle = plugin.getPlatformHandle();

    if (plugin.getConfiguration().get(ConfigurationKeys.PING_SERVERS))
      plugin.getLogger().info("Pinging servers...");

    for (String limbo : plugin.getConfiguration().get(LIMBO)) {
      var server = handle.getServer(limbo, true);
      if (server != null) {
        registerLimboServer(server);
      } else {
        plugin.getLogger().warn("Limbo server/world " + limbo + " not found!");
      }
    }

    plugin
        .getConfiguration()
        .get(ConfigurationKeys.LOBBY)
        .forEach(
            (forced, server) -> {
              var s = handle.getServer(server, false);
              if (s != null) {
                registerLobbyServer(s, forced);
              } else {
                plugin.getLogger().warn("Lobby server/world " + server + " not found!");
              }
            });

    plugin.getLogger().debug("List of registered servers: ");

    for (S server : plugin.getPlatformHandle().getServers()) {
      plugin
          .getLogger()
          .debug("Server: " + plugin.getPlatformHandle().getServerName(server) + " | " + server);
    }

    if (plugin.getConfiguration().get(ConfigurationKeys.PING_SERVERS))
      plugin.getLogger().info("Pinged servers...");
  }

  private ServerPing ping(S server) {
    if (!plugin.getConfiguration().get(ConfigurationKeys.PING_SERVERS))
      return new ServerPing(Integer.MAX_VALUE);

    plugin.getLogger().debug("Pinging server " + server);
    var ping = plugin.getPlatformHandle().ping(server);
    plugin.getLogger().debug("Pinged server " + server + ": " + ping);

    if (ping == null || !plugin.getConfiguration().get(IGNORE_MAX_PLAYERS_FROM_BACKEND_PING))
      return ping;
    return new ServerPing(Integer.MAX_VALUE);
  }

  @Override
  public ServerPing getLatestPing(S server) {
    return pingCache.get(server).ping();
  }

  private boolean isAvailable(S server) {
    var ping = getLatestPing(server);
    return ping != null
        && ping.maxPlayers() > plugin.getPlatformHandle().getConnectedPlayers(server);
  }

  private Optional<S> leastCrowded(Collection<S> servers) {
    return servers.stream()
        .filter(this::isAvailable)
        .min(Comparator.comparingInt(o -> plugin.getPlatformHandle().getConnectedPlayers(o)));
  }

  private S choose(Collection<S> servers) {
    var chosen = leastCrowded(servers);
    if (chosen.isPresent()) return chosen.get();

    // The player is about to be kicked, so make sure those offline have not come up since.
    boolean retry = false;
    for (S server : servers) {
      var result = pingCache.get(server);
      if (result.ping() == null && System.nanoTime() - result.time() > OFFLINE_NANOS) {
        pingCache.asMap().remove(server, result);
        retry = true;
      }
    }
    return retry ? leastCrowded(servers).orElse(null) : null;
  }

  @Override
  public S chooseLobbyServer(@Nullable User user, P player, boolean remember, boolean fallback) {
    return chooseLobbyServerInternal(user, player, remember, fallback);
  }

  public S chooseLobbyServerInternal(
      @Nullable User user, P player, boolean remember, Boolean fallback) {
    if (user != null && remember && plugin.getConfiguration().get(REMEMBER_LAST_SERVER)) {
      var last = user.getLastServer();

      if (last != null) {
        var server = plugin.getPlatformHandle().getServer(last, false);
        if (server != null && isAvailable(server)) return server;
      }
    }

    var event = new AuthenticLobbyServerChooseEvent<>(user, player, plugin, fallback);

    plugin.getEventProvider().fire(plugin.getEventTypes().lobbyServerChoose, event);

    if (event.isCancelled()) throw new EventCancelledException();

    if (event.getServer() != null) return event.getServer();

    var virtual = plugin.getPlatformHandle().getPlayersVirtualHost(player);

    plugin
        .getLogger()
        .debug(
            "Virtual host for player "
                + plugin.getPlatformHandle().getUsernameForPlayer(player)
                + ": "
                + virtual);

    Collection<S> forced;
    Collection<S> root;
    synchronized (lobbyServers) {
      forced = virtual == null ? List.of() : List.copyOf(lobbyServers.get(virtual));
      root = List.copyOf(lobbyServers.get("root"));
    }
    return choose(forced.isEmpty() ? root : forced);
  }

  @Override
  public S chooseLobbyServer(@Nullable User user, P player, boolean remember) {
    return chooseLobbyServerInternal(user, player, remember, null);
  }

  @Override
  public S chooseLimboServer(User user, P player) {
    var event = new AuthenticLimboServerChooseEvent<>(user, player, plugin);

    plugin.getEventProvider().fire(plugin.getEventTypes().limboServerChoose, event);

    if (event.getServer() != null) return event.getServer();

    return choose(limboServers);
  }

  @Override
  public Multimap<String, S> getLobbyServers() {
    return lobbyServers;
  }

  @Override
  public Collection<S> getLimboServers() {
    return limboServers;
  }

  @Override
  public void registerLobbyServer(S server, String forcedHost) {
    getLatestPing(server);
    lobbyServers.put(forcedHost, server);
  }

  @Override
  public void registerLimboServer(S server) {
    getLatestPing(server);
    limboServers.add(server);
  }
}
