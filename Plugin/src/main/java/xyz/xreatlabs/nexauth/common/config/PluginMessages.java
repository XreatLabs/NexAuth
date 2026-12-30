/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import xyz.kyngs.utils.legacymessage.LegacyMessage;
import xyz.xreatlabs.nexauth.api.Logger;
import xyz.xreatlabs.nexauth.api.NexAuthPlugin;
import xyz.xreatlabs.nexauth.api.configuration.CorruptedConfigurationException;
import xyz.xreatlabs.nexauth.api.configuration.Messages;
import xyz.xreatlabs.nexauth.common.util.GeneralUtil;

/** Chat templates are parsed once. Email templates and reload diffs use their original text. */
public final class PluginMessages implements Messages {
  private static final MiniMessage SERIALIZER = MiniMessage.miniMessage();
  private final PluginConfiguration configuration;
  private final Logger logger;

  record Catalog(Map<String, String> raw, Map<String, TextComponent> components) {}

  public PluginMessages(PluginConfiguration configuration, Logger logger) {
    this.configuration = configuration;
    this.logger = logger;
  }

  static CommentedConfig defaults() throws IOException, CorruptedConfigurationException {
    try (var stream = PluginMessages.class.getResourceAsStream("/nexauth/messages.toml")) {
      if (stream == null) throw new IOException("Missing bundled messages.toml");
      return TomlFile.parse(
          new String(stream.readAllBytes(), StandardCharsets.UTF_8), "Bundled messages.toml");
    }
  }

  static Catalog compile(TomlFile file) throws CorruptedConfigurationException {
    var raw = new LinkedHashMap<String, String>();
    collect(file.data(), "", raw, file.imported());
    var components = new HashMap<String, TextComponent>();
    for (var entry : raw.entrySet()) {
      try {
        components.put(
            entry.getKey(),
            Component.empty()
                .append(SERIALIZER.deserialize(LegacyMessage.fromLegacy(entry.getValue(), "&"))));
      } catch (RuntimeException e) {
        throw new CorruptedConfigurationException(
            "Cannot format " + entry.getKey() + " in messages.toml");
      }
    }
    return new Catalog(Map.copyOf(raw), Map.copyOf(components));
  }

  private static void collect(
      CommentedConfig data, String prefix, Map<String, String> raw, boolean legacy)
      throws CorruptedConfigurationException {
    for (var entry : data.entrySet()) {
      var path = prefix + entry.getKey();
      if ("revision".equals(path)) continue;
      Object value = entry.getValue();
      if (value instanceof CommentedConfig table) {
        collect(table, path + ".", raw, legacy);
        continue;
      }
      if (legacy && LegacyConfig.isScalar(value)) {
        value = value.toString();
        entry.setValue(value);
      }
      if (!(value instanceof String text) || raw.put(path, text) != null)
        throw new CorruptedConfigurationException(
            "Expected a unique string for " + path + " in messages.toml");
    }
  }

  public Map<String, TextComponent> getMessages() {
    return configuration.catalog().components;
  }

  public Map<String, String> snapshot() {
    return configuration.catalog().raw;
  }

  public String getRawMessage(String key) {
    return snapshot().get(key);
  }

  @Override
  public TextComponent getMessage(String key, String... replacements) {
    var message = getMessages().get(key);
    if (message == null) {
      logger.warn("The message " + key + " is missing in messages.toml");
      return Component.text(key);
    }
    if (replacements.length == 0) return message;
    var values = new HashMap<String, String>();
    for (int i = 1; i < replacements.length; i += 2)
      values.put(replacements[i - 1], replacements[i]);
    return GeneralUtil.formatComponent(message, values);
  }

  @Override
  public void reload(NexAuthPlugin<?, ?> plugin)
      throws IOException, CorruptedConfigurationException {
    configuration.reload(PluginConfiguration.Scope.MESSAGES);
  }
}
