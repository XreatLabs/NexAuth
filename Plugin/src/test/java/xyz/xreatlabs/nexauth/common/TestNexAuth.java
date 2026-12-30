/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common;

import co.aikar.commands.CommandIssuer;
import co.aikar.commands.CommandManager;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bstats.charts.CustomChart;
import xyz.xreatlabs.nexauth.api.Logger;
import xyz.xreatlabs.nexauth.api.PlatformHandle;
import xyz.xreatlabs.nexauth.api.database.ReadWriteDatabaseProvider;
import xyz.xreatlabs.nexauth.api.database.User;
import xyz.xreatlabs.nexauth.api.server.ServerPing;
import xyz.xreatlabs.nexauth.common.authorization.AuthenticAuthorizationProvider;
import xyz.xreatlabs.nexauth.common.event.AuthenticEventProvider;
import xyz.xreatlabs.nexauth.common.image.AuthenticImageProjector;
import xyz.xreatlabs.nexauth.common.util.CancellableTask;

/**
 * The plugin on a platform that only exists in memory. {@link #start} gives it real configuration,
 * messages and an SQLite database in a directory; without it, nothing is loaded.
 */
public class TestNexAuth extends AuthenticNexAuth<TestNexAuth.TestPlayer, String> {

  /** Compared by identity, like the players of a proxy: rejoining gives another one. */
  public static final class TestPlayer {
    public final UUID uuid;
    public final String name;
    public final String ip;
    public final List<String> kicks = new ArrayList<>();

    public TestPlayer(UUID uuid, String name, String ip) {
      this.uuid = uuid;
      this.name = name;
      this.ip = ip;
    }
  }

  private static final Logger LOGGER =
      (Logger)
          java.lang.reflect.Proxy.newProxyInstance(
              Logger.class.getClassLoader(),
              new Class[] {Logger.class},
              (proxy, method, args) -> null);

  private final File dataFolder;

  /** Players on each server. A server without an entry is empty. */
  public final Map<String, Integer> servers = new ConcurrentHashMap<>();

  /** Servers that do not answer pings. */
  public final Set<String> offline = ConcurrentHashMap.newKeySet();

  /** Replaces the database, for example by one that fails. */
  public ReadWriteDatabaseProvider database;

  public TestNexAuth() {
    this(Path.of("build/test-nexauth"));
  }

  private TestNexAuth(Path dataFolder) {
    this.dataFolder = dataFolder.toFile();
  }

  public static TestNexAuth start(Path dataFolder, String... settings) throws Exception {
    Files.writeString(
        dataFolder.resolve("config.toml"), "revision=1\n" + String.join("\n", settings));
    return boot(dataFolder);
  }

  public static TestNexAuth boot(Path dataFolder) throws Exception {
    var plugin = new TestNexAuth(dataFolder);
    plugin.logger = LOGGER;
    plugin.set("eventProvider", new AuthenticEventProvider<>(plugin));
    plugin.registerCryptoProvider(
        new xyz.xreatlabs.nexauth.common.crypto.MessageDigestCryptoProvider("SHA-256"));
    plugin.registerCryptoProvider(new xyz.xreatlabs.nexauth.common.crypto.BCrypt2ACryptoProvider());
    plugin.call("setupDB");
    plugin.call("loadConfigs");
    plugin.call("connectToDB");
    plugin.set("authorizationProvider", new AuthenticAuthorizationProvider<>(plugin));
    return plugin;
  }

  private void set(String field, Object value) throws ReflectiveOperationException {
    var declared = AuthenticNexAuth.class.getDeclaredField(field);
    declared.setAccessible(true);
    declared.set(this, value);
  }

  private void call(String method) throws ReflectiveOperationException {
    var declared = AuthenticNexAuth.class.getDeclaredMethod(method);
    declared.setAccessible(true);
    declared.invoke(this);
  }

  public void stop() throws Exception {
    getRuntimeDatabaseConnector().disconnect();
  }

  @Override
  public ReadWriteDatabaseProvider getDatabaseProvider() {
    return database != null ? database : super.getDatabaseProvider();
  }

  @Override
  public User getUserForPlayer(TestPlayer player) {
    return getDatabaseProvider().getByUUID(player.uuid);
  }

  @Override
  protected void shutdownProxy(int code) {
    throw new IllegalStateException("The plugin wanted to stop the server with code " + code);
  }

  @Override
  protected PlatformHandle<TestPlayer, String> providePlatformHandle() {
    return new TestPlatform();
  }

  private final class TestPlatform implements PlatformHandle<TestPlayer, String> {
    @Override
    public Audience getAudienceForPlayer(TestPlayer player) {
      return Audience.empty();
    }

    @Override
    public UUID getUUIDForPlayer(TestPlayer player) {
      return player.uuid;
    }

    @Override
    public CompletableFuture<Throwable> movePlayer(TestPlayer player, String to) {
      return CompletableFuture.completedFuture(null);
    }

    @Override
    public void kick(TestPlayer player, Component reason) {
      player.kicks.add(PlainTextComponentSerializer.plainText().serialize(reason));
    }

    @Override
    public String getServer(String name, boolean limbo) {
      return name;
    }

    @Override
    public Class<String> getServerClass() {
      return String.class;
    }

    @Override
    public Class<TestPlayer> getPlayerClass() {
      return TestPlayer.class;
    }

    @Override
    public String getIP(TestPlayer player) {
      return player.ip;
    }

    @Override
    public ServerPing ping(String server) {
      return offline.contains(server) ? null : new ServerPing(100);
    }

    @Override
    public Collection<String> getServers() {
      return List.of();
    }

    @Override
    public String getServerName(String server) {
      return server;
    }

    @Override
    public int getConnectedPlayers(String server) {
      return servers.getOrDefault(server, 0);
    }

    @Override
    public String getPlayersServerName(TestPlayer player) {
      return null;
    }

    @Override
    public String getPlayersVirtualHost(TestPlayer player) {
      return null;
    }

    @Override
    public String getUsernameForPlayer(TestPlayer player) {
      return player.name;
    }

    @Override
    public String getPlatformIdentifier() {
      return "test";
    }

    @Override
    public ProxyData getProxyData() {
      return new ProxyData("test", List.of(), List.of(), List.of(), List.of());
    }
  }

  @Override
  protected Logger provideLogger() {
    return LOGGER;
  }

  @Override
  public Logger getLogger() {
    return LOGGER;
  }

  @Override
  public InputStream getResourceAsStream(String name) {
    return getClass().getClassLoader().getResourceAsStream(name);
  }

  @Override
  public File getDataFolder() {
    return dataFolder;
  }

  @Override
  public String getVersion() {
    return "0.0.0-test";
  }

  @Override
  public boolean isPresent(UUID uuid) {
    return false;
  }

  @Override
  public boolean multiProxyEnabled() {
    return false;
  }

  @Override
  public TestPlayer getPlayerForUUID(UUID uuid) {
    return null;
  }

  @Override
  public CommandManager<?, ?, ?, ?, ?, ?> provideManager() {
    return null;
  }

  @Override
  public TestPlayer getPlayerFromIssuer(CommandIssuer issuer) {
    return null;
  }

  @Override
  public void authorize(TestPlayer player, User user, Audience audience) {}

  @Override
  public CancellableTask delay(Runnable runnable, long delayInMillis) {
    if (delayInMillis == 0) runnable.run();
    return () -> {};
  }

  @Override
  public CancellableTask repeat(Runnable runnable, long delayInMillis, long repeatInMillis) {
    return () -> {};
  }

  @Override
  public boolean pluginPresent(String pluginName) {
    return false;
  }

  @Override
  protected AuthenticImageProjector<TestPlayer, String> provideImageProjector() {
    return null;
  }

  @Override
  protected void initMetrics(CustomChart... charts) {}

  @Override
  public Audience getAudienceFromIssuer(CommandIssuer issuer) {
    return null;
  }
}
