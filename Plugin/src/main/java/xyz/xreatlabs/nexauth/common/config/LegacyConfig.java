/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.spongepowered.configurate.ConfigurateException;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.hocon.HoconConfigurationLoader;
import xyz.xreatlabs.nexauth.api.configuration.CorruptedConfigurationException;

/**
 * Read-only importer for all released HOCON revisions. Apply renames before adding any defaults.
 */
final class LegacyConfig {
  private LegacyConfig() {}

  static CommentedConfig read(Path path, boolean messages)
      throws IOException, CorruptedConfigurationException {
    CommentedConfig config;
    try {
      var root = HoconConfigurationLoader.builder().path(path).build().load();
      if (!root.isMap() || root.empty())
        throw new CorruptedConfigurationException(
            path.getFileName() + " is empty or not an object.");
      config = table(root);
    } catch (ConfigurateException e) {
      throw new CorruptedConfigurationException(
          "Cannot read " + path.getFileName() + ". Check the HOCON syntax.");
    }
    int revision = TomlFile.revision(config, path, messages ? 3 : 8);
    config.remove("revision");
    if (messages) upgradeMessages(config, revision);
    else upgradeSettings(config, revision);
    return config;
  }

  private static void upgradeMessages(CommentedConfig config, int revision) {
    if (revision < 1) {
      copy(config, "info-automatically-logged-in", "info-premium-logged-in");
      move(config, "info-automatically-logged-in", "info-session-logged-in");
    }
    // Retain translations of totp-show-info even when upgrading from the pre-QR workflow.
    if (revision < 3) move(config, "kick-no-server", "kick-no-lobby");
  }

  private static CommentedConfig table(ConfigurationNode node) {
    var result = TomlFile.empty();
    node.childrenMap().forEach((key, child) -> result.set(List.of(key.toString()), convert(child)));
    return result;
  }

  private static Object convert(ConfigurationNode node) {
    if (node.isMap()) return table(node);
    if (node.isList()) return node.childrenList().stream().map(LegacyConfig::convert).toList();
    return node.rawScalar();
  }

  private static void upgradeSettings(CommentedConfig data, int revision)
      throws CorruptedConfigurationException {
    if (revision < 1 && data.get("limbo") instanceof String limbo)
      data.set("limbo", List.of(limbo));
    if (revision < 6) upgradeCommands(data, revision);
    if (revision < 4) upgradeDatabase(data);
    upgradeServers(data, revision);
    if (revision < 7 && data.contains("kick-on-wrong-password")) {
      if (!(data.remove("kick-on-wrong-password") instanceof Boolean kick)) {
        throw new CorruptedConfigurationException("Expected a boolean for kick-on-wrong-password");
      }
      data.add("max-login-attempts", kick ? 1 : -1);
    }
    if (revision < 8) copy(data, "mail.username", "mail.email");
  }

  private static void upgradeCommands(CommentedConfig data, int revision) {
    String allowed = "allowed-commands-while-unauthorized";
    if (data.get(allowed) instanceof List<?> commands) {
      var updated = new ArrayList<Object>(commands);
      if (revision < 2 && !updated.contains("2faconfirm")) updated.add("2faconfirm");
      for (String command : List.of("resetpassword", "confirmpasswordreset")) {
        if (!updated.contains(command)) updated.add(command);
      }
      data.set(allowed, updated);
    }
  }

  private static void upgradeDatabase(CommentedConfig data) {
    // The obsolete import format must never trigger an account import on upgrade.
    data.remove("migration");
    if (data.contains("database.host")) {
      for (String key : List.of("host", "database", "password", "port", "user", "max-life-time")) {
        move(data, "database." + key, "database.properties.mysql." + key);
      }
      data.set("database.type", "nexauth-mysql");
    }
  }

  private static void upgradeServers(CommentedConfig data, int revision) {
    if (revision < 3 && data.get("pass-through") instanceof List<?> servers) {
      data.remove("pass-through");
      data.set("pass-through.root", servers);
    }
    if (revision < 5) move(data, "pass-through", "lobby");
    if (data.get("lobby") instanceof CommentedConfig lobby) {
      for (var entry : List.copyOf(lobby.entrySet())) {
        String host = entry.getKey();
        if (host.contains("§")) {
          lobby.set(List.of(host.replace('§', '.')), entry.getValue());
          lobby.remove(List.of(host));
        }
      }
    }
  }

  /** Configurate also accepted quoted numbers and unquoted numeric passwords. */
  static Object coerce(String path, Object raw, Object fallback)
      throws CorruptedConfigurationException {
    if (fallback instanceof String && isScalar(raw)) return raw.toString();
    if (raw instanceof String text) {
      if (fallback instanceof Boolean && isBoolean(text)) return Boolean.valueOf(text);
      try {
        if (fallback instanceof Integer) return Integer.parseInt(text);
        if (fallback instanceof Long) return Long.parseLong(text);
      } catch (NumberFormatException e) {
        throw new CorruptedConfigurationException(
            "Expected an integer for " + path + " in config.conf");
      }
    }
    return raw;
  }

  static boolean isScalar(Object value) {
    return value instanceof Number || value instanceof Boolean;
  }

  private static boolean isBoolean(String text) {
    return "true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text);
  }

  private static void copy(CommentedConfig data, String from, String destination) {
    if (data.contains(from)) data.add(destination, data.get(from));
  }

  private static void move(CommentedConfig data, String from, String destination) {
    copy(data, from, destination);
    data.remove(from);
  }
}
