/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.paper;

import static xyz.xreatlabs.nexauth.paper.protocol.ProtocolUtil.getServerVersion;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.util.reflection.Reflection;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientEncryptionResponse;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientLoginStart;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerApplyOptions;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerEncryptionRequest;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.crypto.*;
import javax.crypto.spec.IvParameterSpec;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.spigotmc.event.player.PlayerSpawnLocationEvent;
import xyz.xreatlabs.nexauth.api.database.User;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.config.ConfigurationKeys;
import xyz.xreatlabs.nexauth.common.config.MessageKeys;
import xyz.xreatlabs.nexauth.common.listener.AuthenticListeners;
import xyz.xreatlabs.nexauth.common.util.GeneralUtil;
import xyz.xreatlabs.nexauth.paper.protocol.ClientPublicKey;
import xyz.xreatlabs.nexauth.paper.protocol.EncryptionUtil;
import xyz.xreatlabs.nexauth.paper.protocol.KeyExchange;
import xyz.xreatlabs.nexauth.paper.protocol.LoginDisconnect;
import xyz.xreatlabs.nexauth.paper.protocol.ProtocolUtil;

public class PaperListeners extends AuthenticListeners<PaperNexAuth, Player, World>
    implements Listener {

  private static Method encryptMethod;
  private static Method cipherMethod;
  private static Method keyExchangeEncryptMethod;

  private final KeyPair keyPair = EncryptionUtil.generateKeyPair();
  private final Random random = new SecureRandom();
  private final Cache<String, EncryptionData> encryptionDataCache =
      Caffeine.newBuilder().expireAfterWrite(2, TimeUnit.MINUTES).build();
  // 26.4+: verified logins waiting for the client to say it is ready to encrypt.
  private final Cache<String, PendingEncryption> awaitingAcknowledgement =
      Caffeine.newBuilder().expireAfterWrite(2, TimeUnit.MINUTES).build();
  private final FloodgateHelper floodgateHelper;
  private final Cache<Player, String> ipCache;
  private final Cache<UUID, User> readOnlyUserCache;
  private final Cache<Player, Location> spawnLocationCache;

  public PaperListeners(PaperNexAuth plugin) {
    super(plugin);

    floodgateHelper = this.plugin.floodgateEnabled() ? new FloodgateHelper() : null;

    ipCache = Caffeine.newBuilder().expireAfterWrite(2, TimeUnit.MINUTES).build();

    readOnlyUserCache = Caffeine.newBuilder().expireAfterWrite(2, TimeUnit.MINUTES).build();

    spawnLocationCache = Caffeine.newBuilder().expireAfterWrite(2, TimeUnit.MINUTES).build();
  }

  public Cache<Player, Location> getSpawnLocationCache() {
    return spawnLocationCache;
  }

  @EventHandler
  public void onQuit(PlayerQuitEvent event) {
    GeneralUtil.runAsync(() -> onPlayerDisconnect(event.getPlayer()));
  }

  @EventHandler(priority = EventPriority.HIGHEST)
  public void onPostLogin(PlayerLoginEvent event) {
    ipCache.put(event.getPlayer(), event.getAddress().getHostAddress());
  }

  @EventHandler(priority = EventPriority.LOWEST)
  public void onJoin(PlayerJoinEvent event) {
    var data = readOnlyUserCache.getIfPresent(event.getPlayer().getUniqueId());
    if (data == null && !plugin.fromFloodgate(event.getPlayer().getName())) {
      event.getPlayer().kick(Component.text("Internal error, please try again later."));
      return;
    }
    readOnlyUserCache.invalidate(event.getPlayer().getUniqueId());

    // Hide inventory for unauthenticated players
    if (plugin.getInventoryListener() != null) {
      plugin.getInventoryListener().hideInventory(event.getPlayer());
    }

    onPostLogin(event.getPlayer(), data);
  }

  @EventHandler(priority = EventPriority.LOWEST)
  public void onPreLogin(AsyncPlayerPreLoginEvent event) {
    if (plugin.fromFloodgate(event.getName())) return;

    var user = plugin.getDatabaseProvider().getByName(event.getName());

    if (user == null) {
      plugin
          .getLogger()
          .error(
              "Failed to retrieve profile for user: "
                  + event.getName()
                  + " - database unavailable");
      event.disallow(
          AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
          Component.text("Authentication service temporarily unavailable. Please try again."));
      return;
    }

    var newProfile = Bukkit.createProfileExact(user.getUuid(), event.getName());

    event.setPlayerProfile(newProfile);

    readOnlyUserCache.put(user.getUuid(), user);
  }

  @EventHandler(priority = EventPriority.HIGHEST)
  public void chooseWorld(PlayerSpawnLocationEvent event) {
    var ip = ipCache.getIfPresent(event.getPlayer());
    if (ip == null) {
      event.getPlayer().kick(Component.text("Internal error, please try again later."));
      return;
    }
    var world =
        chooseServer(
            event.getPlayer(), ip, readOnlyUserCache.getIfPresent(event.getPlayer().getUniqueId()));
    ipCache.invalidate(event.getPlayer());
    spawnLocationCache.invalidate(event.getPlayer());
    if (world.value() == null) {
      event
          .getPlayer()
          .kick(plugin.getMessages().getMessage("kick-no-" + (world.key() ? "lobby" : "limbo")));
    } else {
      if (event.getPlayer().getHealth() == 0) {
        // Fixes bug where player is dead when logging in
        event.getPlayer().setHealth(event.getPlayer().getMaxHealth());
        var bed = event.getPlayer().getBedSpawnLocation();
        event.setSpawnLocation(bed == null ? world.value().getSpawnLocation() : bed);
      }
      // This is terrible, but should work
      if (event.getPlayer().hasPlayedBefore()
          && !plugin
              .getConfiguration()
              .get(ConfigurationKeys.LIMBO)
              .contains(event.getSpawnLocation().getWorld().getName())) {
        if (plugin
            .getConfiguration()
            .get(ConfigurationKeys.LIMBO)
            .contains(world.value().getName())) {
          spawnLocationCache.put(event.getPlayer(), event.getSpawnLocation());
        } else {
          return;
        }
      }

      event.setSpawnLocation(world.value().getSpawnLocation());
    }
  }

  /* Commented out when migrating to PacketEvents
  //Unused, might be useful in the future
  public void setUUID(Player player, String username) {
      var profile = plugin.getDatabaseProvider().getByName(username);

      try {
          var network = getNetworkManager(player);

          var clazz = network.getClass();
          var accessor = Accessors.getFieldAccessorOrNull(clazz, "spoofedUUID", UUID.class);
          accessor.set(network, profile.getUuid());
      } catch (Exception e) {
          e.printStackTrace();
          kickPlayer("Internal error", player);
      }
  }*/

  public void asyncPacketReceive(PacketReceiveEvent event) {
    var user = event.getUser();
    var type = event.getPacketType();

    plugin
        .getLogger()
        .debug(
            "Packet received "
                + type
                + " from "
                + user.getName()
                + " ("
                + user.getAddress().toString()
                + ")");

    if (type == PacketType.Login.Client.LOGIN_START) {
      var packet = new WrapperLoginClientLoginStart(event);
      var sessionKey = user.getAddress().toString();

      encryptionDataCache.invalidate(sessionKey);
      awaitingAcknowledgement.invalidate(sessionKey);

      if (plugin.floodgateEnabled()) {
        var success = floodgateHelper.processFloodgateTasks(event, packet);
        // don't continue execution if the player was kicked by Floodgate
        if (!success) {
          return;
        }
      }
      var username = packet.getUsername();

      Optional<ClientPublicKey> clientKey;

      if (getServerVersion().isNewerThanOrEquals(ServerVersion.V_1_19_3)) {
        clientKey = Optional.empty();
      } else {
        var signature = packet.getSignatureData();

        clientKey =
            signature.map(
                data -> {
                  var expires = data.getTimestamp();
                  var key = data.getPublicKey();
                  var signatureData = data.getSignature();

                  return new ClientPublicKey(expires, key, signatureData);
                });
      }

      if (Bukkit.getPlayer(username) != null) {
        kickPlayer(plugin.getMessages().getMessage(MessageKeys.KICK_ALREADY_CONNECTED.key()), user);
        return;
      }

      if (plugin.fromFloodgate(username)) {
        // Floodgate player, do not handle, only retransmit the packet. The UUID will be set by
        // Floodgate
        receiveFakeStartPacket(
            username, clientKey.orElse(null), event.getChannel(), UUID.randomUUID());
        return;
      }
      var preLoginResult = onPreLogin(username, user.getAddress().getAddress());
      switch (preLoginResult.state()) {
        case DENIED -> {
          assert preLoginResult.message() != null;
          kickPlayer(preLoginResult.message(), user);
        }
        case FORCE_ONLINE -> {
          try {
            var uuid = preLoginResult.user().getUuid();
            WrapperLoginServerEncryptionRequest newPacket;
            EncryptionData data;
            if (usesKeyExchange()) {
              var exchangeKeys = KeyExchange.generateKeyPair();
              var salt = random.nextLong();
              data =
                  new EncryptionData(
                      username, uuid, clientKey.orElse(null), null, exchangeKeys, salt);
              newPacket =
                  new WrapperLoginServerEncryptionRequest(
                      salt, KeyExchange.SERVER_NAME, exchangeKeys.getPublic(), true);
            } else {
              var token = EncryptionUtil.generateVerifyToken(random);
              data = new EncryptionData(username, uuid, clientKey.orElse(null), token, null, 0);
              newPacket = new WrapperLoginServerEncryptionRequest("", keyPair.getPublic(), token);
            }

            encryptionDataCache.put(sessionKey, data);
            PacketEvents.getAPI().getProtocolManager().sendPacket(event.getChannel(), newPacket);
          } catch (Exception e) {
            plugin
                .getLogger()
                .error(
                    "Failed to send encryption begin packet for player "
                        + username
                        + "! Kicking player.");
            e.printStackTrace();
            kickPlayer("Internal error", user);
          }
        }
        default -> {
          // The original event has been cancelled, so we need to send a fake start packet. It
          // should be safe to set a random UUID as it will be replaced by the real one later
          receiveFakeStartPacket(
              username, clientKey.orElse(null), event.getChannel(), UUID.randomUUID());
        }
      }
    } else {
      // Only the 26.4+ exchange gets here; see onPacketReceive.
      var sessionKey = user.getAddress().toString();
      var data = encryptionDataCache.asMap().remove(sessionKey);

      if (data == null) {
        kickPlayer("Illegal encryption state", user);
        return;
      }

      var packet = new WrapperLoginClientEncryptionResponse(event);
      Optional<KeyExchange.Session> session;
      try {
        session =
            KeyExchange.accept(
                data.exchangeKeys(),
                data.salt(),
                packet.getClientKeyBytes(),
                packet.getSignature(),
                data.username(),
                signedProtocols(user));
      } catch (GeneralSecurityException | RuntimeException e) {
        kickPlayer("Invalid key exchange", user);
        return;
      }

      if (session.isEmpty()) {
        kickPlayer("Invalid key exchange", user);
        return;
      }

      if (!verifySession(data.username(), session.get().authenticationDigest(), user)) {
        return;
      }

      // Stored first: a protocol translator can acknowledge while the packet is still being sent.
      awaitingAcknowledgement.put(sessionKey, new PendingEncryption(data, session.get()));
      PacketEvents.getAPI()
          .getProtocolManager()
          .sendPacket(event.getChannel(), new WrapperLoginServerApplyOptions((byte) 1));
    }
  }

  public void onPacketReceive(PacketReceiveEvent event) {
    var type = event.getPacketType();
    var user = event.getUser();

    // Ciphers are installed before this method returns. ViaVersion rearranges the server's cipher
    // handlers as soon as the packet it forwarded has been handled, and the client may encrypt
    // anything it sends after these packets.
    if (type == PacketType.Login.Client.OPTIONS_APPLIED) {
      var pending = awaitingAcknowledgement.asMap().remove(user.getAddress().toString());
      if (pending == null) return; // Not part of our exchange, leave it to the server

      event.setCancelled(true);
      finishKeyExchange(pending, user, event.getChannel());
      return;
    }

    event.setCancelled(true);

    if (type == PacketType.Login.Client.ENCRYPTION_RESPONSE && !usesKeyExchange()) {
      handleEncryptionResponse(event);
      return;
    }

    var copy = event.clone();

    AuthenticNexAuth.EXECUTOR.execute(
        () -> {
          try {
            asyncPacketReceive(copy);
          } finally {
            copy.cleanUp();
          }
        });
  }

  /** Encryption response of the RSA handshake used before 26.4. */
  private void handleEncryptionResponse(PacketReceiveEvent event) {
    var user = event.getUser();
    var channel = event.getChannel();
    var data = encryptionDataCache.asMap().remove(user.getAddress().toString());

    if (data == null) {
      kickPlayer("Illegal encryption state", user);
      return;
    }

    var packet = new WrapperLoginClientEncryptionResponse(event);

    if (!verifyNonce(packet, data.publicKey(), data.token().clone())) {
      kickPlayer("Invalid nonce", user);
      return;
    }

    SecretKey loginKey;

    try {
      loginKey =
          EncryptionUtil.decryptSharedKey(keyPair.getPrivate(), packet.getEncryptedSharedSecret());
    } catch (GeneralSecurityException securityEx) {
      kickPlayer("Cannot decrypt shared secret", user);
      return;
    }

    try {
      if (!enableEncryption(loginKey, user, channel)) {
        return;
      }
    } catch (Exception e) {
      kickPlayer("Cannot decrypt shared secret", user);
      return;
    }

    var serverId = EncryptionUtil.getServerIdHashString("", loginKey, keyPair.getPublic());

    AuthenticNexAuth.EXECUTOR.execute(
        () -> {
          if (verifySession(data.username(), serverId, user)) {
            receiveFakeStartPacket(data.username(), data.publicKey(), channel, data.uuid());
          }
        });
  }

  /** Asks Mojang whether the player really joined, kicking them when that cannot be confirmed. */
  private boolean verifySession(
      String username,
      String serverHash,
      com.github.retrooper.packetevents.protocol.player.User user) {
    try {
      if (hasJoined(username, serverHash, user.getAddress().getAddress())) {
        return true;
      }
      kickPlayer("Invalid session", user);
    } catch (IOException e) {
      if (e instanceof SocketTimeoutException) {
        plugin.getLogger().warn("Session verification timed out (5 seconds) for " + username);
      }
      kickPlayer("Cannot verify session", user);
    }
    return false;
  }

  private void finishKeyExchange(
      PendingEncryption pending,
      com.github.retrooper.packetevents.protocol.player.User user,
      Object channel) {
    var session = pending.session();
    try {
      if (keyExchangeEncryptMethod == null) {
        keyExchangeEncryptMethod =
            Reflection.getMethod(
                SpigotReflectionUtil.getNetworkManagers().get(0).getClass(),
                "setEncryptionKey",
                SecretKey.class,
                IvParameterSpec.class,
                SecretKey.class,
                IvParameterSpec.class);
      }
      // Argument order is the server's: inbound key and IV first, then outbound.
      keyExchangeEncryptMethod.invoke(
          ProtocolUtil.findNetworkManager(channel),
          session.clientToServerKey(),
          session.clientToServerIv(),
          session.serverToClientKey(),
          session.serverToClientIv());
    } catch (Exception e) {
      e.printStackTrace();
      kickPlayer("Couldn't enable encryption", user);
      return;
    }

    var data = pending.data();
    AuthenticNexAuth.EXECUTOR.execute(
        () -> receiveFakeStartPacket(data.username(), data.publicKey(), channel, data.uuid()));
  }

  private static boolean usesKeyExchange() {
    return getServerVersion().isNewerThanOrEquals(ServerVersion.V_26_4);
  }

  /**
   * Protocol numbers the client may have signed. That is the server's own, also when ViaVersion
   * answers for an older client; a newer patch release behind a translator would sign its own.
   */
  private static int[] signedProtocols(
      com.github.retrooper.packetevents.protocol.player.User user) {
    int server = getServerVersion().getProtocolVersion();
    int client = user.getClientVersion().getProtocolVersion();
    return client > server ? new int[] {server, client} : new int[] {server};
  }

  /**
   * fake a new login packet in order to let the server handle all the other stuff
   *
   * @author games647 and FastLogin contributors
   */
  private void receiveFakeStartPacket(
      String username, ClientPublicKey clientKey, Object channel, UUID uuid) {
    WrapperLoginClientLoginStart startPacket;
    if (getServerVersion().isNewerThanOrEquals(ServerVersion.V_1_20)) {
      startPacket =
          new WrapperLoginClientLoginStart(
              getServerVersion().toClientVersion(),
              username,
              clientKey == null ? null : clientKey.toSignatureData(),
              uuid);
    } else if (getServerVersion().isNewerThanOrEquals(ServerVersion.V_1_19)) {
      startPacket =
          new WrapperLoginClientLoginStart(
              getServerVersion().toClientVersion(),
              username,
              clientKey == null ? null : clientKey.toSignatureData());
    } else {
      startPacket =
          new WrapperLoginClientLoginStart(getServerVersion().toClientVersion(), username);
    }
    PacketEvents.getAPI().getProtocolManager().receivePacketSilently(channel, startPacket);
  }

  public boolean hasJoined(String username, String serverHash, InetAddress hostIp)
      throws IOException {
    boolean sendIp =
        !(hostIp instanceof Inet6Address
            || plugin.getConfiguration().get(ConfigurationKeys.ALLOW_PROXY_CONNECTIONS));

    // Prefer the server's own session service: ViaVersion hooks it to translate the hash of clients
    // on the other side of the 26.4 handshake change.
    var viaServer =
        PaperSessionService.hasJoined(
            minecraftServer(), username, serverHash, sendIp ? hostIp : null);
    if (viaServer.isPresent()) {
      return viaServer.get();
    }

    String url =
        String.format(
            "https://sessionserver.mojang.com/session/minecraft/hasJoined?username=%s&serverId=%s",
            username, serverHash);
    if (sendIp) {
      url += "&ip=" + URLEncoder.encode(hostIp.getHostAddress(), StandardCharsets.UTF_8);
    }

    var conn = (HttpURLConnection) new URL(url).openConnection();
    conn.setConnectTimeout(5000);
    conn.setReadTimeout(5000);
    conn.connect();
    try {
      return PaperSessionVerifier.isJoinedResponse(conn.getResponseCode());
    } finally {
      conn.disconnect();
    }
  }

  private static Object minecraftServer() {
    try {
      return Bukkit.getServer().getClass().getMethod("getServer").invoke(Bukkit.getServer());
    } catch (ReflectiveOperationException e) {
      return null;
    }
  }

  /**
   * @author games647 and FastLogin contributors, kyngs
   */
  private boolean enableEncryption(
      SecretKey loginKey,
      com.github.retrooper.packetevents.protocol.player.User user,
      Object channel)
      throws IllegalArgumentException {
    // Initialize method reflections
    if (encryptMethod == null) {
      Class<?> networkManagerClass = SpigotReflectionUtil.getNetworkManagers().get(0).getClass();

      // Try to get the old (pre MC 1.16.4) encryption method
      encryptMethod = Reflection.getMethod(networkManagerClass, "setupEncryption", SecretKey.class);

      if (encryptMethod == null) {
        // Try to get the new encryption method
        encryptMethod =
            Reflection.getMethod(networkManagerClass, "setEncryptionKey", SecretKey.class);
      }

      if (encryptMethod == null) {
        // Get the 1.16.4-1.21.0 encryption method
        encryptMethod =
            Reflection.getMethod(
                networkManagerClass, "setEncryptionKey", Cipher.class, Cipher.class);

        // Get the needed Cipher helper method (used to generate ciphers from login key)
        var encryptionClass = resolveEncryptionClass();
        cipherMethod = Reflection.getMethod(encryptionClass, "a", int.class, Key.class);
        if (cipherMethod == null) {
          cipherMethod = Reflection.getMethod(encryptionClass, "getCipher", int.class, Key.class);
        }
      }
    }

    try {
      Object networkManager = ProtocolUtil.findNetworkManager(channel);

      // If cipherMethod is null - use old encryption (pre MC 1.16.4), otherwise use the new cipher
      // one
      if (cipherMethod == null) {
        // Encrypt/decrypt packet flow, this behaviour is expected by the client
        encryptMethod.invoke(networkManager, loginKey);
      } else {
        // Create ciphers from login key
        Object decryptionCipher = cipherMethod.invoke(null, Cipher.DECRYPT_MODE, loginKey);
        Object encryptionCipher = cipherMethod.invoke(null, Cipher.ENCRYPT_MODE, loginKey);

        // Encrypt/decrypt packet flow, this behaviour is expected by the client
        encryptMethod.invoke(networkManager, decryptionCipher, encryptionCipher);
      }
    } catch (Exception ex) {
      kickPlayer("Couldn't enable encryption", user);
      ex.printStackTrace();
      return false;
    }

    return true;
  }

  private static Class<?> resolveEncryptionClass() {
    for (String className :
        new String[] {"net.minecraft.util.MinecraftEncryption", "net.minecraft.util.Crypt"}) {
      try {
        return Class.forName(className);
      } catch (ClassNotFoundException ignored) {
      }
    }

    throw new IllegalStateException("Unable to find Minecraft encryption utility class");
  }

  private void kickPlayer(
      String reason, com.github.retrooper.packetevents.protocol.player.User player) {
    kickPlayer(Component.text(reason), player);
  }

  private void kickPlayer(
      Component reason, com.github.retrooper.packetevents.protocol.player.User player) {
    // Cannot use Player#kick(Component) because it doesn't work in the login state
    var kickPacket = new LoginDisconnect(reason);
    try {
      // send kick packet at login state
      PacketEvents.getAPI().getProtocolManager().sendPacket(player.getChannel(), kickPacket);
    } finally {
      // tell the server that we want to close the connection
      player.closeConnection();
    }
  }

  /**
   * @author games647 and FastLogin contributors
   */
  private boolean verifyNonce(
      WrapperLoginClientEncryptionResponse packet,
      ClientPublicKey clientPublicKey,
      byte[] expectedToken) {
    try {
      if (getServerVersion().isNewerThanOrEquals(ServerVersion.V_1_19)
          && !getServerVersion().isNewerThanOrEquals(ServerVersion.V_1_19_3)) {
        if (clientPublicKey == null) {
          return EncryptionUtil.verifyNonce(
              expectedToken, keyPair.getPrivate(), packet.getEncryptedVerifyToken().get());
        } else {
          PublicKey publicKey = clientPublicKey.key();
          var optSignature = packet.getSaltSignature();
          if (optSignature.isEmpty()) {
            return false;
          }
          var signature = optSignature.get();

          return EncryptionUtil.verifySignedNonce(
              expectedToken, publicKey, signature.getSalt(), signature.getSignature());
        }
      } else {
        byte[] nonce = packet.getEncryptedVerifyToken().get();
        return EncryptionUtil.verifyNonce(expectedToken, keyPair.getPrivate(), nonce);
      }
    } catch (NoSuchAlgorithmException
        | InvalidKeyException
        | SignatureException
        | NoSuchPaddingException
        | IllegalBlockSizeException
        | BadPaddingException signatureEx) {
      return false;
    }
  }
}
