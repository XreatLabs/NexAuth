/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.config;

import static xyz.xreatlabs.nexauth.common.config.ConfigurationKeys.*;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.Multimap;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import xyz.xreatlabs.nexauth.api.BiHolder;
import xyz.xreatlabs.nexauth.api.NexAuthPlugin;
import xyz.xreatlabs.nexauth.api.configuration.CorruptedConfigurationException;
import xyz.xreatlabs.nexauth.common.authorization.ProfileConflictResolutionStrategy;
import xyz.xreatlabs.nexauth.common.config.key.ConfigurationKey;
import xyz.xreatlabs.nexauth.common.reliability.FailurePolicyMode;
import xyz.xreatlabs.nexauth.common.util.GeneralUtil;

/** Readers always see a complete, validated snapshot. Only loading and saving take the lock. */
public final class PluginConfiguration {
  public enum Scope {
    ALL,
    SETTINGS,
    MESSAGES
  }

  private record Snapshot(Map<String, Object> settings, PluginMessages.Catalog catalog) {}

  private volatile Snapshot current;
  private final Map<String, ConfigurationKey<?>> keys = new LinkedHashMap<>();
  private final NexAuthPlugin<?, ?> plugin;

  public PluginConfiguration(
      NexAuthPlugin<?, ?> plugin, Collection<BiHolder<Class<?>, String>> connectors) {
    this.plugin = plugin;
    register(ConfigurationKeys.class, "");
    connectors.stream()
        .sorted(java.util.Comparator.comparing(BiHolder::value))
        .forEach(c -> register(c.key(), c.value()));
  }

  private void register(Class<?> type, String prefix) {
    for (var key : GeneralUtil.extractKeys(type)) keys.put(prefix + key.key(), key);
  }

  /** Only a first install needs the operator to edit generated settings and restart. */
  public synchronized boolean reload(Scope scope)
      throws IOException, CorruptedConfigurationException {
    var folder = plugin.getDataFolder().toPath();
    boolean startup = current == null;
    if (startup && scope != Scope.ALL)
      throw new IllegalStateException("Load both files before reloading one");
    var settings =
        scope == Scope.MESSAGES ? null : TomlFile.load(folder, "config", defaults(), startup);
    var values = settings == null ? current.settings : validate(settings);
    var catalog = scope == Scope.SETTINGS ? current.catalog : loadMessages(folder, startup);
    if (settings != null) settings.save(plugin.getLogger());
    current = new Snapshot(values, catalog);
    return settings != null && settings.fresh();
  }

  public static final class InvalidMessages extends CorruptedConfigurationException {
    private InvalidMessages(String reason) {
      super(reason);
    }
  }

  private PluginMessages.Catalog loadMessages(Path folder, boolean startup)
      throws IOException, InvalidMessages {
    try {
      var file = TomlFile.load(folder, "messages", PluginMessages.defaults(), startup);
      var catalog = PluginMessages.compile(file);
      file.save(plugin.getLogger());
      return catalog;
    } catch (CorruptedConfigurationException e) {
      throw new InvalidMessages(e.getMessage());
    }
  }

  private CommentedConfig defaults() {
    var data = TomlFile.empty();
    data.set("revision", 1);
    data.setComment(
        "revision",
        " NexAuth settings. Leave the revision unchanged.\n"
            + " Restart after changing servers, storage or integrations.");
    boolean paper = "paper".equals(plugin.getPlatformHandle().getPlatformIdentifier());
    keys.forEach(
        (path, key) -> {
          Object value = key.defaultValue();
          if (paper && key == LIMBO) value = List.of("limbo");
          if (value instanceof Multimap<?, ?> servers) {
            var lobby = data.createSubConfig();
            servers
                .asMap()
                .forEach(
                    (host, names) ->
                        lobby.set(
                            List.of(host.toString()),
                            paper ? List.of("world") : List.copyOf(names)));
            value = lobby;
          }
          data.set(path, tomlNumber(value));
          data.setComment(path, " " + key.comment().replace("\n", "\n "));
        });
    return data;
  }

  // NightConfig reads small integers as Integer, including values of long settings.
  // Match that representation for the round-trip check before replacing a file.
  private static Object tomlNumber(Object value) {
    if (value instanceof Long number && number.intValue() == number) return number.intValue();
    return value;
  }

  private Map<String, Object> validate(TomlFile file) throws CorruptedConfigurationException {
    var values = new LinkedHashMap<String, Object>();
    for (var entry : keys.entrySet()) {
      String path = entry.getKey();
      var fallback = entry.getValue().defaultValue();
      Object raw = file.data().get(path);
      if (file.imported()) {
        raw = LegacyConfig.coerce(path, raw, fallback);
        file.data().set(path, tomlNumber(raw));
      }
      Object value = decode(path, raw, fallback);
      values.put(path, value);
    }
    if (plugin.getCryptoProvider((String) values.get(DEFAULT_CRYPTO_PROVIDER.key())) == null)
      throw new CorruptedConfigurationException("Unknown default-crypto-provider in config.toml");
    if (!plugin.getReadProviders().containsKey(values.get(DATABASE_TYPE.key())))
      throw new CorruptedConfigurationException("Unknown database.type in config.toml");
    var limbos = (List<?>) values.get(LIMBO.key());
    for (Object name : ((Multimap<?, ?>) values.get(LOBBY.key())).values()) {
      if (limbos.contains(name))
        throw new CorruptedConfigurationException(
            "A lobby cannot also be a limbo. Check config.toml.");
    }
    return Map.copyOf(values);
  }

  private static Object decode(String path, Object raw, Object fallback)
      throws CorruptedConfigurationException {
    if (fallback instanceof Multimap && raw instanceof CommentedConfig table) {
      var servers = ImmutableSetMultimap.<String, String>builder();
      for (var entry : table.entrySet()) {
        servers.putAll(entry.getKey(), strings("lobby." + entry.getKey(), entry.getValue()));
      }
      return servers.build();
    }
    if (fallback instanceof List) return strings(path, raw);
    if (raw instanceof Integer || raw instanceof Long) {
      long number = ((Number) raw).longValue();
      if (fallback instanceof Long) return number;
      if (fallback instanceof Integer) return integer(path, number);
    }
    if (raw instanceof String text && fallback instanceof String) return option(path, text);
    if (raw instanceof Boolean && fallback instanceof Boolean) return raw;
    throw new CorruptedConfigurationException(
        "Invalid type for "
            + path
            + " in config.toml. Expected "
            + fallback.getClass().getSimpleName());
  }

  private static int integer(String path, long number) throws CorruptedConfigurationException {
    if (number < Integer.MIN_VALUE || number > Integer.MAX_VALUE)
      throw new CorruptedConfigurationException(path + " is outside the 32-bit integer range");
    if (path.equals("limbo-max-players") && number < 0)
      throw new CorruptedConfigurationException("limbo-max-players must be zero or greater");
    if (path.endsWith(".port") && (number < 1 || number > 65535))
      throw new CorruptedConfigurationException(path + " must be between 1 and 65535");
    return (int) number;
  }

  private static String option(String path, String text) throws CorruptedConfigurationException {
    try {
      return switch (path) {
        case "limbo-port-range" -> PortRange.parse(text).toString();
        case "profile-conflict-resolution-strategy" ->
            ProfileConflictResolutionStrategy.valueOf(text.toUpperCase(Locale.ROOT)).name();
        case "new-uuid-creator" -> NewUUIDCreator.valueOf(text.toUpperCase(Locale.ROOT)).name();
        case "failure-policy.mode" ->
            FailurePolicyMode.valueOf(text.strip().toUpperCase(Locale.ROOT)).name();
        default -> text;
      };
    } catch (IllegalArgumentException e) {
      throw new CorruptedConfigurationException("Invalid option for " + path + " in config.toml");
    }
  }

  private static List<String> strings(String path, Object raw)
      throws CorruptedConfigurationException {
    if (!(raw instanceof List<?> list) || !list.stream().allMatch(String.class::isInstance))
      throw new CorruptedConfigurationException(
          "Expected an array of strings at " + path + " in config.toml");
    return list.stream().map(String.class::cast).toList();
  }

  public NewUUIDCreator getNewUUIDCreator() {
    return NewUUIDCreator.valueOf(get(NEW_UUID_CREATOR));
  }

  public <T> T get(ConfigurationKey<T> key) {
    return get("", key);
  }

  @SuppressWarnings("unchecked")
  public <T> T get(String prefix, ConfigurationKey<T> key) {
    return (T)
        current.settings.getOrDefault(
            prefix.isEmpty() ? key.key() : prefix + key.key(), key.defaultValue());
  }

  PluginMessages.Catalog catalog() {
    return current.catalog;
  }

  public Map<String, String> snapshot() {
    var result = new LinkedHashMap<String, String>();
    var settings = current.settings;
    keys.keySet().forEach(key -> result.put(key, settings.get(key).toString()));
    return result;
  }
}
