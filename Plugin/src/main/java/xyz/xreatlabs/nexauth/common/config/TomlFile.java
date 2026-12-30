/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.io.ParsingException;
import com.electronwill.nightconfig.core.io.ParsingMode;
import com.electronwill.nightconfig.toml.TomlFormat;
import com.electronwill.nightconfig.toml.TomlParser;
import com.electronwill.nightconfig.toml.TomlWriter;
import java.io.IOException;
import java.io.LineNumberReader;
import java.io.StringReader;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import xyz.xreatlabs.nexauth.api.Logger;
import xyz.xreatlabs.nexauth.api.configuration.CorruptedConfigurationException;

/** One pending file update. Nothing is written until both settings and messages validate. */
record TomlFile(Path path, CommentedConfig data, boolean fresh, boolean changed, boolean imported) {
  private static final String REVISION = "revision";

  static CommentedConfig empty() {
    return TomlFormat.newConfig(LinkedHashMap::new);
  }

  static CommentedConfig parse(String text, String name) throws CorruptedConfigurationException {
    var config = empty();
    var reader = new LineNumberReader(new StringReader(text));
    try {
      new TomlParser().parse(reader, config, ParsingMode.REPLACE);
      return config;
    } catch (ParsingException | IllegalArgumentException e) {
      // Parser diagnostics can include passwords. Never relay the offending line to chat.
      throw new CorruptedConfigurationException(
          name
              + " contains invalid TOML near line "
              + (reader.getLineNumber() + 1)
              + ". Check quoting, table names and duplicate keys.");
    }
  }

  static TomlFile load(Path folder, String name, CommentedConfig defaults, boolean startup)
      throws IOException, CorruptedConfigurationException {
    var path = folder.resolve(name + ".toml");
    var legacy = folder.resolve(name + ".conf");
    boolean missing = Files.notExists(path);
    if (missing && !startup) throw new IOException("Missing " + path);
    boolean imported = missing && !Files.notExists(legacy);
    if (missing && !imported) return new TomlFile(path, defaults, true, true, false);

    var source =
        imported
            ? LegacyConfig.read(legacy, "messages".equals(name))
            : parse(Files.readString(path), name + ".toml");
    if (!imported && source.isEmpty())
      throw new CorruptedConfigurationException(path.getFileName() + " is empty.");
    int revision = revision(source, path, defaults.getInt(REVISION));
    boolean changed = missing || revision < defaults.getInt(REVISION);
    source.remove(REVISION);
    changed |= overlay(defaults, source, "");
    return new TomlFile(path, defaults, false, changed, imported);
  }

  static int revision(CommentedConfig data, Path path, int latest)
      throws CorruptedConfigurationException {
    Object value = data.get(REVISION);
    if (value == null) return 0;
    if (!(value instanceof Integer || value instanceof Long)
        || ((Number) value).longValue() < 0
        || ((Number) value).longValue() > latest) {
      throw new CorruptedConfigurationException(
          path.getFileName() + " has an invalid or newer revision. Expected 0 to " + latest + ".");
    }
    return ((Number) value).intValue();
  }

  /** Overlay user values in template order, including custom keys and literal dotted hostnames. */
  private static boolean overlay(CommentedConfig target, CommentedConfig source, String prefix)
      throws CorruptedConfigurationException {
    boolean missing =
        target.entrySet().stream()
            .anyMatch(
                entry ->
                    !REVISION.equals(entry.getKey()) && !source.contains(List.of(entry.getKey())));
    for (var entry : source.entrySet()) {
      var key = List.of(entry.getKey());
      var path = prefix + entry.getKey();
      Object expected = target.get(key);
      Object value = entry.getValue();
      if (expected instanceof CommentedConfig table) {
        if (!(value instanceof CommentedConfig supplied))
          throw new CorruptedConfigurationException("Expected a table at " + path);
        // A supplied host map replaces the examples, including when root is deliberately absent.
        if ("lobby".equals(path)) target.set(key, supplied);
        else missing |= overlay(table, supplied, path + ".");
      } else {
        if (expected != null && value instanceof CommentedConfig)
          throw new CorruptedConfigurationException("Unexpected table at " + path);
        target.set(key, value);
      }
      if (entry.getComment() != null) target.setComment(key, entry.getComment());
    }
    return missing;
  }

  void save(Logger logger) throws IOException, CorruptedConfigurationException {
    if (!changed) return;
    var filename = Objects.requireNonNull(path.getFileName()).toString();
    var folder = Objects.requireNonNull(path.toAbsolutePath().getParent());
    var writer = new TomlWriter();
    writer.setIndent("");
    writer.setNewline("\n");
    writer.setWriteStringMultilinePredicate(s -> false);
    var text = writer.writeToString(data);
    if (!parse(text, filename).equals(data)) {
      throw new IOException("Could not safely serialize " + path);
    }
    var temp = Files.createTempFile(folder, filename, ".tmp");
    try {
      Files.writeString(temp, text);
      if (!fresh && !imported) {
        var backup = Files.createTempFile(folder, filename + ".", ".bak");
        Files.write(backup, Files.readAllBytes(path));
        logger.info("Saved the previous " + path.getFileName() + " as " + backup.getFileName());
      }
      try {
        Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } catch (AtomicMoveNotSupportedException ignored) {
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
      }
      logger.info(
          (imported ? "Imported legacy settings into " : "Wrote ")
              + path.getFileName()
              + (imported ? ". The original .conf file is unchanged." : ""));
    } finally {
      Files.deleteIfExists(temp);
    }
  }
}
