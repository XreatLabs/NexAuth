/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.config;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.xreatlabs.nexauth.common.TestNexAuth;

class ConfigurationMigrationTest {

  @TempDir Path folder;

  private TestNexAuth plugin;

  @AfterEach
  void tearDown() throws Exception {
    if (plugin != null) plugin.stop();
  }

  @Test
  void keepsSettingsOfAConfigurationWithoutRevision() throws Exception {
    var old =
        """
        limbo=["waiting"]
        max-login-attempts=7
        allowed-commands-while-unauthorized=["login","2faconfirm"]
        mail.username="user"
        """;
    Files.writeString(folder.resolve("config.conf"), old);
    plugin = TestNexAuth.boot(folder);
    var configuration = plugin.getConfiguration();

    assertEquals(List.of("waiting"), configuration.get(ConfigurationKeys.LIMBO));
    assertEquals(7, configuration.get(ConfigurationKeys.MAX_LOGIN_ATTEMPTS));
    assertEquals(
        List.of("login", "2faconfirm", "resetpassword", "confirmpasswordreset"),
        configuration.get(ConfigurationKeys.ALLOWED_COMMANDS_WHILE_UNAUTHORIZED));
    assertEquals(old, Files.readString(folder.resolve("config.conf")));
  }

  @Test
  void migratesOldSettings() throws Exception {
    Files.writeString(
        folder.resolve("config.conf"),
        """
        revision=0
        limbo="waiting"
        pass-through=["lobby"]
        kick-on-wrong-password=true
        mail.username="sender@example.com"
        """);
    plugin = TestNexAuth.boot(folder);
    var configuration = plugin.getConfiguration();

    assertEquals(List.of("waiting"), configuration.get(ConfigurationKeys.LIMBO));
    assertTrue(configuration.get(ConfigurationKeys.LOBBY).get("root").contains("lobby"));
    assertEquals(1, configuration.get(ConfigurationKeys.MAX_LOGIN_ATTEMPTS));
    assertEquals("sender@example.com", configuration.get(ConfigurationKeys.MAIL_EMAIL));
  }

  @Test
  void aMissingMessageIsReplacedByItsKey() throws Exception {
    plugin = TestNexAuth.start(folder);

    assertEquals(
        "no-such-message",
        PlainTextComponentSerializer.plainText()
            .serialize(plugin.getMessages().getMessage("no-such-message", "%a%", "b")));
  }
}
