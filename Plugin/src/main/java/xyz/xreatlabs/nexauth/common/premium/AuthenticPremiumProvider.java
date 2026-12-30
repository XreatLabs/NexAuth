/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.premium;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import xyz.xreatlabs.nexauth.api.premium.PremiumException;
import xyz.xreatlabs.nexauth.api.premium.PremiumProvider;
import xyz.xreatlabs.nexauth.api.premium.PremiumUser;
import xyz.xreatlabs.nexauth.api.util.ThrowableFunction;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.util.GeneralUtil;

/**
 * Looks up premium accounts at Mojang, or at mirrors of its data while Mojang does not answer.
 *
 * <p>Only Mojang may say that a name is free. If it fails and no mirror knows the name either, the
 * lookup fails too: treating the player as cracked could hand them a premium player's account.
 */
public class AuthenticPremiumProvider implements PremiumProvider {

  private static final Duration FOUND_LIFETIME = Duration.ofMinutes(10);

  /** Short, because a player may buy the game or rename their account at any time. */
  private static final Duration NOT_FOUND_LIFETIME = Duration.ofMinutes(1);

  /** How long to leave the services alone once all of them failed. */
  private static final Duration CIRCUIT_OPEN_TIME = Duration.ofSeconds(30);

  private static final int TIMEOUT_MILLIS = 5000;

  private final Cache<String, Optional<PremiumUser>> userCache;
  private final List<ThrowableFunction<String, PremiumUser, PremiumException>> fetchers;
  private final AuthenticNexAuth<?, ?> plugin;
  private final AtomicLong circuitOpenUntil = new AtomicLong();

  public AuthenticPremiumProvider(AuthenticNexAuth<?, ?> plugin) {
    this.plugin = plugin;
    userCache =
        Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfter(
                Expiry.<String, Optional<PremiumUser>>writing(
                    (name, user) -> user.isPresent() ? FOUND_LIFETIME : NOT_FOUND_LIFETIME))
            .build();
    fetchers = new ArrayList<>(3);
    fetchers.add(this::getUserFromMojang);
    fetchers.add(this::getUserFromPlayerDB);
    fetchers.add(this::getUserFromMinetools);
  }

  @Override
  public PremiumUser getUserForName(String name) throws PremiumException {
    name = name.toLowerCase(Locale.ROOT);

    var cached = userCache.getIfPresent(name);
    if (cached != null) {
      return cached.orElse(null);
    }

    if (circuitOpenUntil.get() > System.currentTimeMillis()) {
      throw new PremiumException(
          PremiumException.Issue.THROTTLED, "Premium provider circuit breaker is open");
    }

    var user = fetch(name);
    userCache.put(name, Optional.ofNullable(user));
    return user;
  }

  private PremiumUser fetch(String name) throws PremiumException {
    PremiumException firstException = null;
    boolean unavailable = false;

    for (int i = 0; i < fetchers.size(); i++) {
      try {
        var user = fetchers.get(i).apply(name);
        // Only the first one, Mojang, is authoritative about names that do not exist.
        if (user != null || i == 0) {
          return user;
        }
      } catch (PremiumException e) {
        if (firstException == null) firstException = e;
        unavailable |= e.getIssue() != PremiumException.Issue.UNDEFINED;
        plugin
            .getLogger()
            .warn(
                switch (e.getIssue()) {
                      case SERVER_EXCEPTION -> "Got a server exception";
                      case THROTTLED -> "Your IP has been rate limited";
                      default -> "Got an unexpected exception";
                    }
                    + " while fetching premium user. Falling back to an alternative API. Player's"
                    + " information might not be up-to-date.",
                e);
      } catch (RuntimeException e) {
        if (firstException == null) {
          firstException = new PremiumException(PremiumException.Issue.UNDEFINED, e);
        }
        plugin.getLogger().warn("Got an unexpected answer while fetching premium user " + name, e);
      }
    }

    if (firstException == null) {
      return null;
    }
    if (unavailable) {
      circuitOpenUntil.set(System.currentTimeMillis() + CIRCUIT_OPEN_TIME.toMillis());
    }
    throw firstException;
  }

  private record Response(int status, String contentType, String body) {

    JsonObject json() throws PremiumException {
      try {
        var json = AuthenticNexAuth.GSON.fromJson(body, JsonObject.class);
        if (json != null) return json;
      } catch (JsonParseException ignored) {
        // Reported below
      }
      throw new PremiumException(
          PremiumException.Issue.UNDEFINED, "Expected a JSON object but got: " + body);
    }

    PremiumException failure() {
      return new PremiumException(
          status == 429
              ? PremiumException.Issue.THROTTLED
              : status >= 500
                  ? PremiumException.Issue.SERVER_EXCEPTION
                  : PremiumException.Issue.UNDEFINED,
          "HTTP %d: %s".formatted(status, body));
    }
  }

  private Response request(String url, String parameter) throws IOException {
    plugin.reportMainThread();
    var connection =
        (HttpURLConnection)
            new URL(url + URLEncoder.encode(parameter, StandardCharsets.UTF_8)).openConnection();
    connection.setConnectTimeout(TIMEOUT_MILLIS);
    connection.setReadTimeout(TIMEOUT_MILLIS);

    int status = connection.getResponseCode();
    // There is no stream at all if an error came without a body.
    try (InputStream stream =
        status >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
      var body = stream == null ? "" : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
      return new Response(status, connection.getContentType(), body);
    }
  }

  private PremiumUser getUserFromMojang(String name) throws PremiumException {
    try {
      var response = request("https://api.mojang.com/users/profiles/minecraft/", name);
      return switch (response.status()) {
        case 200 -> {
          var data = response.json();
          yield data.has("demo")
              ? null
              : new PremiumUser(
                  GeneralUtil.fromUnDashedUUID(data.get("id").getAsString()),
                  data.get("name").getAsString(),
                  true); // Mojang API is always authoritative
        }
        case 204, 404 -> null;
        case 403 ->
            // A web page instead of JSON comes from the firewall in front of the API.
            throw response.contentType() != null && response.contentType().startsWith("text/html")
                ? new PremiumException(PremiumException.Issue.SERVER_EXCEPTION, response.body())
                : response.failure();
        default -> throw response.failure();
      };
    } catch (SocketTimeoutException e) {
      throw new PremiumException(PremiumException.Issue.THROTTLED, "Mojang API timed out");
    } catch (IOException e) {
      throw new PremiumException(PremiumException.Issue.UNDEFINED, e);
    }
  }

  private PremiumUser getUserFromPlayerDB(String name) throws PremiumException {
    try {
      var response = request("https://playerdb.co/api/player/minecraft/", name);
      return switch (response.status()) {
        case 200 -> {
          var player = response.json().getAsJsonObject("data").getAsJsonObject("player");
          var username = player.get("username").getAsString();
          yield new PremiumUser(
              UUID.fromString(player.get("id").getAsString()),
              username,
              username.equalsIgnoreCase(name));
        }
        case 400 -> null;
        default -> throw response.failure();
      };
    } catch (IOException e) {
      throw new PremiumException(PremiumException.Issue.SERVER_EXCEPTION, e);
    }
  }

  private PremiumUser getUserFromMinetools(String name) throws PremiumException {
    try {
      var response = request("https://api.minetools.eu/uuid/", name);
      return switch (response.status()) {
        case 200 -> {
          var data = response.json();
          var id = data.get("id");
          if (id == null || id.isJsonNull()) {
            var error = data.get("error");
            if (error == null || error.getAsString().equals("Invalid UUID or nickname.")) {
              yield null;
            }
            throw new PremiumException(PremiumException.Issue.UNDEFINED, error.getAsString());
          }
          var username = data.get("name").getAsString();
          yield new PremiumUser(
              GeneralUtil.fromUnDashedUUID(id.getAsString()),
              username,
              username.equalsIgnoreCase(name));
        }
        case 400 -> null;
        default -> throw response.failure();
      };
    } catch (SocketTimeoutException e) {
      throw new PremiumException(PremiumException.Issue.THROTTLED, "Minetools API timed out");
    } catch (IOException e) {
      throw new PremiumException(PremiumException.Issue.SERVER_EXCEPTION, e);
    }
  }

  @Override
  public PremiumUser getUserForUUID(UUID uuid) throws PremiumException {
    try {
      var response =
          request("https://sessionserver.mojang.com/session/minecraft/profile/", uuid.toString());
      return switch (response.status()) {
        case 200 ->
            // Mojang API is always authoritative
            new PremiumUser(uuid, response.json().get("name").getAsString(), true);
        case 204, 404 -> null;
        default -> throw response.failure();
      };
    } catch (IOException e) {
      throw new PremiumException(PremiumException.Issue.UNDEFINED, e);
    }
  }
}
