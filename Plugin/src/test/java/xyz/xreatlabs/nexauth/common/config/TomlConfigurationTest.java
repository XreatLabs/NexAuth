/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.config;

import static org.junit.jupiter.api.Assertions.*;
import static xyz.xreatlabs.nexauth.common.config.ConfigurationKeys.*;
import static xyz.xreatlabs.nexauth.common.config.PluginConfiguration.Scope.*;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import xyz.xreatlabs.nexauth.api.configuration.CorruptedConfigurationException;
import xyz.xreatlabs.nexauth.common.TestNexAuth;

class TomlConfigurationTest {
  @TempDir Path folder;
  private TestNexAuth plugin;

  @AfterEach
  void stop() throws Exception {
    if (plugin != null) plugin.stop();
  }

  @Test
  void onlyFreshInstallStopsAndWritesBothFiles() throws Exception {
    var ex = assertThrows(InvocationTargetException.class, () -> TestNexAuth.boot(folder));
    assertTrue(ex.getCause().getMessage().endsWith("code 0"));
    assertTrue(Files.exists(folder.resolve("config.toml")));
    assertTrue(Files.exists(folder.resolve("messages.toml")));
    assertFalse(Files.exists(folder.resolve("config.conf")));
    assertFalse(Files.exists(folder.resolve("messages.conf")));
    plugin = TestNexAuth.boot(folder);
    assertEquals(List.of("limbo0", "limbo1"), plugin.getConfiguration().get(LIMBO));
    assertEquals(0L, plugin.getConfiguration().get(SESSION_TIMEOUT));
    assertTrue(plugin.getMessages().snapshot().size() >= 164);
  }

  @Test
  void upgradesBothLegacyFilesAndOnlyReadsTomlOnTheNextBoot() throws Exception {
    var conf =
        """
        limbo="waiting"
        pass-through { root=[home], "play§example§net"=[survival] }
        mail.username="me@example.org"
        mail.email="from@example.org"
        mail.password=123456
        database.properties.mysql.port="3307"
        custom.feature=true
        """;
    var text =
        """
        info-automatically-logged-in="Welcome"
        info-session-logged-in="Welcome back"
        kick-no-server="Offline"
        totp-show-info="Scan this!"
        syntax.login="secret"
        autocomplete.login="pass"
        prompt-login="&a<bold>Olá %name%!</bold>"
        email-password-reset-content="Hello %name%\\n%code%"
        custom.text="使用 /login"
        """;
    Files.writeString(folder.resolve("config.conf"), conf);
    Files.writeString(folder.resolve("messages.conf"), text);
    plugin = TestNexAuth.boot(folder);
    assertEquals(conf, Files.readString(folder.resolve("config.conf")));
    assertEquals(text, Files.readString(folder.resolve("messages.conf")));
    assertEquals(List.of("waiting"), plugin.getConfiguration().get(LIMBO));
    assertTrue(plugin.getConfiguration().get(LOBBY).containsEntry("play.example.net", "survival"));
    assertEquals("from@example.org", plugin.getConfiguration().get(MAIL_EMAIL));
    assertEquals("123456", plugin.getConfiguration().get(MAIL_PASSWORD));
    assertEquals(
        "3307", plugin.getConfiguration().snapshot().get("database.properties.mysql.port"));
    var settings = folder.resolve("config.toml");
    var messages = folder.resolve("messages.toml");
    assertTrue(Files.readString(settings).contains("feature = true"));
    assertTrue(Files.readString(settings).contains("\"play.example.net\""));
    plugin.stop();
    plugin = null;
    Files.writeString(folder.resolve("config.conf"), "invalid {");
    Files.writeString(folder.resolve("messages.conf"), "invalid {");
    Files.writeString(
        settings, Files.readString(settings).replace("debug = false", "debug = true"));
    var past = FileTime.fromMillis(1000000000);
    Files.setLastModifiedTime(settings, past);
    Files.setLastModifiedTime(messages, past);
    plugin = TestNexAuth.boot(folder);
    assertEquals(past, Files.getLastModifiedTime(settings));
    assertEquals(past, Files.getLastModifiedTime(messages));
    assertTrue(plugin.getConfiguration().get(DEBUG));
    assertTrue(plugin.getConfiguration().get(LOBBY).containsEntry("play.example.net", "survival"));
    var m = plugin.getMessages();
    assertEquals("Welcome", m.getRawMessage("info-premium-logged-in"));
    assertEquals("Welcome back", m.getRawMessage("info-session-logged-in"));
    assertEquals("Offline", m.getRawMessage("kick-no-lobby"));
    assertEquals("Scan this!", m.getRawMessage("totp-show-info"));
    assertEquals("secret", m.getRawMessage("syntax.login"));
    assertEquals("pass", m.getRawMessage("autocomplete.login"));
    assertEquals("Hello %name%\n%code%", m.getRawMessage("email-password-reset-content"));
    assertEquals("使用 /login", m.getRawMessage("custom.text"));
    assertEquals(
        "Olá <red>Alex!",
        PlainTextComponentSerializer.plainText()
            .serialize(m.getMessage("prompt-login", "%name%", "<red>Alex")));
  }

  @Test
  void importsTheOriginalFlatMysqlSection() throws Exception {
    var old = folder.resolve("config.conf");
    Files.writeString(
        old,
        """
        revision = 3
        database {
          host = localhost
          database = players
          user = server
          password = "p#=x"
          port = 3310
          max-life-time = 620000
        }
        migration.on-next-startup=true
        """);
    var settings = LegacyConfig.read(old, false);
    assertEquals("nexauth-mysql", settings.<String>get("database.type"));
    assertEquals("players", settings.<String>get("database.properties.mysql.database"));
    assertEquals("p#=x", settings.<String>get("database.properties.mysql.password"));
    assertEquals(3310, settings.getInt("database.properties.mysql.port"));
    assertFalse(settings.contains("database.host"));
    assertFalse(settings.contains("migration.on-next-startup"));
  }

  @Test
  void doesNotCommitAnUpgradeIfMessagesAreTooNew() throws Exception {
    Files.writeString(folder.resolve("config.conf"), "revision=8");
    Files.writeString(folder.resolve("messages.conf"), "revision=4");
    var error = assertThrows(InvocationTargetException.class, () -> TestNexAuth.boot(folder));
    assertTrue(error.getCause().getMessage().endsWith("code 1"));
    assertFalse(Files.exists(folder.resolve("config.toml")));
    assertFalse(Files.exists(folder.resolve("messages.toml")));
  }

  @Test
  void loadsAMixedInstallAndValidatesMultilineMessages() throws Exception {
    Files.writeString(folder.resolve("config.toml"), "debug = true");
    Files.writeString(folder.resolve("messages.conf"), "revision=3\ninfo-registered=Welcome");
    plugin = TestNexAuth.boot(folder);
    assertTrue(plugin.getConfiguration().get(DEBUG));
    assertEquals("Welcome", plugin.getMessages().getRawMessage("info-registered"));
    var file = folder.resolve("messages.toml");
    Files.writeString(file, "prompt-login = \"\"\"First line\nSecond line\"\"\"");
    plugin.getMessages().reload(plugin);
    plugin.getConfiguration().reload(ALL);
    assertEquals("First line\nSecond line", plugin.getMessages().getRawMessage("prompt-login"));
    Files.writeString(file, "syntax = 1");
    assertThrows(
        PluginConfiguration.InvalidMessages.class, () -> plugin.getConfiguration().reload(ALL));
    assertEquals("First line\nSecond line", plugin.getMessages().getRawMessage("prompt-login"));
  }

  @Test
  void fillsInMissingKeysAndKeepsTheOriginalAsABackup() throws Exception {
    String partial =
        """
        revision = 0
        # Custom setting
        debug = true
        session-timeout = 4294967296
        [lobby]
        "example.com" = ["game"]
        [mail]
        password = 'x#="\\'
        [custom]
        saved = [1, 2, 3]
        """;
    Files.writeString(folder.resolve("config.toml"), partial);
    Files.writeString(
        folder.resolve("messages.toml"),
        """
        prompt-login = "New prompt"
        [syntax]
        login = ""
        """);
    plugin = TestNexAuth.boot(folder);
    assertTrue(plugin.getConfiguration().get(DEBUG));
    assertEquals(4294967296L, plugin.getConfiguration().get(SESSION_TIMEOUT));
    assertEquals("x#=\"\\", plugin.getConfiguration().get(MAIL_PASSWORD));
    assertFalse(plugin.getConfiguration().get(LOBBY).containsKey("root"));
    assertEquals("New prompt", plugin.getMessages().getRawMessage("prompt-login"));
    assertEquals("", plugin.getMessages().getRawMessage("syntax.login"));
    assertNotNull(plugin.getMessages().getRawMessage("syntax.register"));
    var updated = Files.readString(folder.resolve("config.toml"));
    assertTrue(updated.contains("# Custom setting"));
    assertTrue(updated.contains("limbo-max-players"));
    assertTrue(updated.contains("saved = [1, 2, 3]"));
    assertTrue(updated.contains("revision = 1"));
    assertFalse(plugin.getConfiguration().reload(ALL));
    try (var backups = Files.newDirectoryStream(folder, "config.toml.*.bak")) {
      assertEquals(partial, Files.readString(backups.iterator().next()));
    }
    try (var files = Files.list(folder)) {
      assertEquals(2, files.filter(p -> p.toString().endsWith(".bak")).count());
    }
  }

  @Test
  void reloadIsAllOrNothingAndSupportsIndependentScopes() throws Exception {
    plugin = TestNexAuth.start(folder);
    var c = plugin.getConfiguration();
    var m = plugin.getMessages();
    var previous = m.snapshot();
    Path settings = folder.resolve("config.toml"), messages = folder.resolve("messages.toml");
    Files.writeString(settings, "debug=true");
    Files.writeString(messages, "prompt-login=123");
    assertThrows(CorruptedConfigurationException.class, () -> c.reload(ALL));
    assertFalse(c.get(DEBUG));
    assertSame(previous, m.snapshot());
    assertEquals("debug=true", Files.readString(settings));
    c.reload(SETTINGS);
    assertTrue(c.get(DEBUG));
    Files.writeString(messages, "prompt-login='Changed'");
    Files.writeString(settings, "debug=false");
    m.reload(plugin);
    assertEquals("Changed", m.getRawMessage("prompt-login"));
    assertTrue(c.get(DEBUG));
    c.reload(ALL);
    assertFalse(c.get(DEBUG));
    Files.delete(settings);
    assertThrows(IOException.class, () -> c.reload(ALL));
    assertFalse(Files.exists(settings));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "debug='false'",
        "debug=true\ndebug=false",
        "mail=1",
        "security.login.lockout.enabled='yes'",
        "revision=200",
        "session-timeout=2.5",
        "limbo=[1]",
        "limbo-port-range='30000-29999'",
        "limbo-max-players=-1",
        "limbo=['same']\nlobby.root=['same']",
        "lobby.root='lobby'",
        "database.properties.mysql.port=70000",
        "database.type='wrong'",
        "new-uuid-creator='wrong'",
        "default-crypto-provider='wrong'",
        "mail.password=\"private"
      })
  void rejectsBadSettingsWithoutOverwritingOrLeakingThem(String text) throws Exception {
    plugin = TestNexAuth.start(folder);
    var file = folder.resolve("config.toml");
    Files.writeString(file, text);
    var error =
        assertThrows(
            CorruptedConfigurationException.class, () -> plugin.getConfiguration().reload(ALL));
    assertFalse(error.getMessage().contains("private"));
    assertEquals(text, Files.readString(file));
    assertFalse(plugin.getConfiguration().get(DEBUG));
  }

  @ParameterizedTest
  @ValueSource(strings = {"bad {", "revision=9", "revision=-1", "revision=8\nmail.port=bad"})
  void badLegacyFileDoesNotGenerateReplacementDefaults(String text) throws Exception {
    Files.writeString(folder.resolve("config.conf"), text);
    assertThrows(InvocationTargetException.class, () -> TestNexAuth.boot(folder));
    assertFalse(Files.exists(folder.resolve("config.toml")));
    assertFalse(Files.exists(folder.resolve("messages.toml")));
    assertEquals(text, Files.readString(folder.resolve("config.conf")));
  }
}
