/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity;

import static xyz.xreatlabs.nexauth.common.config.ConfigurationKeys.DEBUG;

import co.aikar.commands.CommandIssuer;
import co.aikar.commands.CommandManager;
import co.aikar.commands.VelocityCommandIssuer;
import co.aikar.commands.VelocityCommandManager;
import com.google.inject.Inject;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.plugin.PluginDescription;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ConnectionRequestBuilder;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bstats.charts.CustomChart;
import org.bstats.velocity.Metrics;
import org.jetbrains.annotations.Nullable;
import xyz.xreatlabs.nexauth.api.Logger;
import xyz.xreatlabs.nexauth.api.PlatformHandle;
import xyz.xreatlabs.nexauth.api.database.User;
import xyz.xreatlabs.nexauth.api.event.exception.EventCancelledException;
import xyz.xreatlabs.nexauth.api.integration.LimboIntegration;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.SLF4JLogger;
import xyz.xreatlabs.nexauth.common.config.ConfigurationKeys;
import xyz.xreatlabs.nexauth.common.image.AuthenticImageProjector;
import xyz.xreatlabs.nexauth.common.image.protocolize.ProtocolizeImageProjector;
import xyz.xreatlabs.nexauth.common.util.CancellableTask;
import xyz.xreatlabs.nexauth.velocity.integration.LimboIntegrationVelocity;

public class VelocityNexAuth extends AuthenticNexAuth<Player, RegisteredServer> {

  private final VelocityBootstrap bootstrap;
  @Inject private org.slf4j.Logger logger;
  @Inject @DataDirectory private Path dataDir;
  @Inject private ProxyServer server;
  @Inject private Metrics.Factory factory;
  @Inject private PluginDescription description;
  @Nullable private VelocityRedisBungeeIntegration redisBungee;
  @Nullable private LimboIntegrationVelocity limboIntegration;

  public VelocityNexAuth(VelocityBootstrap bootstrap) {
    this.bootstrap = bootstrap;
  }

  @Override
  protected void disable() {
    if (limboIntegration != null) {
      limboIntegration.close();
      limboIntegration = null;
    }
    super.disable();
  }

  public ProxyServer getServer() {
    return server;
  }

  static {
    System.setProperty("auth.forceSecureProfiles", "false");
  }

  @Override
  protected PlatformHandle<Player, RegisteredServer> providePlatformHandle() {
    return new VelocityPlatformHandle(this);
  }

  @Override
  protected Logger provideLogger() {
    return new SLF4JLogger(logger, () -> getConfiguration().get(DEBUG));
  }

  @Override
  public CommandManager<?, ?, ?, ?, ?, ?> provideManager() {
    return new VelocityCommandManager(server, bootstrap);
  }

  @Override
  public Player getPlayerFromIssuer(CommandIssuer issuer) {
    return ((VelocityCommandIssuer) issuer).getPlayer();
  }

  @Override
  public void authorize(Player player, User user, Audience audience) {
    try {
      var lobby = getServerHandler().chooseLobbyServer(user, player, true, false);
      if (lobby == null) {
        player.disconnect(getMessages().getMessage("kick-no-lobby"));
        return;
      }
      var origin = player.getCurrentServer();
      player
          .createConnectionRequest(lobby)
          .connect()
          .whenComplete(
              (result, throwable) -> {
                if (throwable == null
                    && (result.isSuccessful()
                        || result.getStatus() == ConnectionRequestBuilder.Status.ALREADY_CONNECTED))
                  return;
                var name = lobby.getServerInfo().getName();
                var reason = throwable == null ? result.getReasonComponent().orElse(null) : null;
                if (throwable != null) {
                  getLogger()
                      .error(
                          "Could not connect %s to %s".formatted(player.getUsername(), name),
                          throwable);
                } else {
                  getLogger()
                      .warn(
                          "Could not connect %s to %s: %s"
                              .formatted(
                                  player.getUsername(),
                                  name,
                                  reason == null
                                      ? result.getStatus()
                                      : PlainTextComponentSerializer.plainText()
                                          .serialize(reason)));
                }
                // Only if they are stuck: another plugin may have moved them meanwhile.
                if (origin.isPresent()
                    && player
                        .getCurrentServer()
                        .filter(current -> current.getServer().equals(origin.get().getServer()))
                        .isPresent()) {
                  player.disconnect(
                      reason != null ? reason : getMessages().getMessage("kick-no-lobby"));
                }
              });
    } catch (EventCancelledException ignored) {
    }
  }

  @Override
  public CancellableTask delay(Runnable runnable, long delayInMillis) {
    var task =
        server
            .getScheduler()
            .buildTask(bootstrap, runnable)
            .delay(delayInMillis, TimeUnit.MILLISECONDS)
            .schedule();
    return task::cancel;
  }

  @Override
  public CancellableTask repeat(Runnable runnable, long delayInMillis, long repeatInMillis) {
    var task =
        server
            .getScheduler()
            .buildTask(bootstrap, runnable)
            .delay(delayInMillis, TimeUnit.MILLISECONDS)
            .repeat(repeatInMillis, TimeUnit.MILLISECONDS)
            .schedule();

    return task::cancel;
  }

  @Override
  public boolean pluginPresent(String pluginName) {
    return server.getPluginManager().getPlugin(pluginName).isPresent();
  }

  @Override
  protected AuthenticImageProjector<Player, RegisteredServer> provideImageProjector() {
    if (pluginPresent("protocolize")) {
      var projector = new ProtocolizeImageProjector<>(this);
      var maxProtocol = ProtocolVersion.MAXIMUM_VERSION.getProtocol();

      if (maxProtocol == 760) {
        // I hate this so much
        try {
          var split = server.getVersion().getVersion().split("-");
          var build = Integer.parseInt(split[split.length - 1].replace("b", ""));

          if (build < 172) {
            logger.warn(
                "Detected protocolize, but in order for the integration to work properly, you must"
                    + " be running Velocity build 172 or newer!");
            return null;
          }
        } catch (Exception e) {
          // I guess it's probably fine
        }
      }

      if (!projector.compatible()) {
        getLogger()
            .warn(
                "Detected protocolize, however, with incompatible version (2.2.2), please upgrade"
                    + " or downgrade.");
        return null;
      }
      getLogger().info("Detected Protocolize, enabling 2FA...");
      return projector;
    } else {
      logger.warn("Protocolize not found, some features (e.g. 2FA) will not work!");
      return null;
    }
  }

  @Override
  protected void enable() {
    if (pluginPresent("redisbungee")) {
      redisBungee = new VelocityRedisBungeeIntegration();
    }
    super.enable();
    getLogger().info("NexAuth version " + getVersion() + " enabled!");
  }

  @Override
  public String getVersion() {
    return description.getVersion().orElseThrow();
  }

  @Override
  public boolean isPresent(UUID uuid) {
    return redisBungee != null ? redisBungee.isPlayerOnline(uuid) : getPlayerForUUID(uuid) != null;
  }

  @Override
  public boolean multiProxyEnabled() {
    return redisBungee != null;
  }

  @Override
  public Player getPlayerForUUID(UUID uuid) {
    return server.getPlayer(uuid).orElse(null);
  }

  @Override
  protected void initMetrics(CustomChart... charts) {
    var metrics = factory.make(bootstrap, 17981);

    for (CustomChart chart : charts) {
      metrics.addCustomChart(chart);
    }
  }

  @Override
  public Audience getAudienceFromIssuer(CommandIssuer issuer) {
    return ((VelocityCommandIssuer) issuer).getIssuer();
  }

  @Override
  public InputStream getResourceAsStream(String name) {
    return getClass().getClassLoader().getResourceAsStream(name);
  }

  @Override
  public File getDataFolder() {
    return dataDir.toFile();
  }

  @Nullable
  @Override
  public LimboIntegration<RegisteredServer> getLimboIntegration() {
    if (limboIntegration == null) {
      limboIntegration =
          new LimboIntegrationVelocity(
              server,
              getLogger(),
              getConfiguration().get(ConfigurationKeys.LIMBO_PORT_RANGE),
              getConfiguration().get(ConfigurationKeys.LIMBO_MAX_PLAYERS));
    }
    return limboIntegration;
  }
}
