/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.command;

import co.aikar.commands.BaseCommand;
import co.aikar.commands.MessageKeys;
import java.util.concurrent.CompletionStage;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.TextComponent;
import xyz.xreatlabs.nexauth.api.Logger;
import xyz.xreatlabs.nexauth.api.configuration.Messages;
import xyz.xreatlabs.nexauth.api.crypto.CryptoProvider;
import xyz.xreatlabs.nexauth.api.crypto.HashedPassword;
import xyz.xreatlabs.nexauth.api.database.ReadWriteDatabaseProvider;
import xyz.xreatlabs.nexauth.api.database.User;
import xyz.xreatlabs.nexauth.api.event.events.WrongPasswordEvent;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.authorization.AuthenticAuthorizationProvider;
import xyz.xreatlabs.nexauth.common.event.events.AuthenticWrongPasswordEvent;
import xyz.xreatlabs.nexauth.common.util.GeneralUtil;

public class Command<P> extends BaseCommand {

  protected final AuthenticNexAuth<P, ?> plugin;

  public Command(AuthenticNexAuth<P, ?> plugin) {
    this.plugin = plugin;
  }

  protected ReadWriteDatabaseProvider getDatabaseProvider() {
    return plugin.getDatabaseProvider();
  }

  protected Logger getLogger() {
    return plugin.getLogger();
  }

  protected Messages getMessages() {
    return plugin.getMessages();
  }

  protected TextComponent getMessage(String key, String... replacements) {
    return getMessages().getMessage(key, replacements);
  }

  protected AuthenticAuthorizationProvider<P, ?> getAuthorizationProvider() {
    return plugin.getAuthorizationProvider();
  }

  protected void checkAuthorized(P player) {
    if (!getAuthorizationProvider().isAuthorized(player)) {
      throw new InvalidCommandArgument(getMessage("error-not-authorized"));
    }
  }

  protected CryptoProvider getCrypto(HashedPassword password) {
    return plugin.getCryptoProvider(password.algo());
  }

  /**
   * Requires the player's current password. A wrong one is reported, so that it counts towards the
   * lockout.
   */
  protected void checkPassword(
      User user, P player, String password, WrongPasswordEvent.AuthenticationSource source) {
    var hashed = user.getHashedPassword();
    if (hashed == null) {
      throw new InvalidCommandArgument(getMessage("error-no-password"));
    }
    var crypto = getCrypto(hashed);
    if (crypto == null) {
      throw new InvalidCommandArgument(getMessage("error-password-corrupted"));
    }
    if (!crypto.matches(password, hashed)) {
      plugin
          .getEventProvider()
          .unsafeFire(
              plugin.getEventTypes().wrongPassword,
              new AuthenticWrongPasswordEvent<>(user, player, plugin, source));
      throw new InvalidCommandArgument(getMessage("error-password-wrong"));
    }
  }

  public CompletionStage<Void> runAsync(Runnable runnable) {
    return GeneralUtil.runAsync(runnable);
  }

  protected User getUser(P player) {
    if (player == null)
      throw new co.aikar.commands.InvalidCommandArgument(MessageKeys.NOT_ALLOWED_ON_CONSOLE, false);

    var uuid = plugin.getPlatformHandle().getUUIDForPlayer(player);

    if (plugin.fromFloodgate(uuid))
      throw new InvalidCommandArgument(getMessage("error-from-floodgate"));

    var user = plugin.getUserForPlayer(player);
    if (user == null) {
      throw new InvalidCommandArgument(getMessage("error-not-registered"));
    }

    return user;
  }

  protected void setPassword(Audience sender, User user, String password, String messageKey) {
    if (!plugin.validPassword(password))
      throw new InvalidCommandArgument(getMessage("error-forbidden-password"));

    sender.sendMessage(getMessage(messageKey));

    var defaultProvider = plugin.getDefaultCryptoProvider();

    var hash = defaultProvider.createHash(password);

    if (hash == null) {
      throw new InvalidCommandArgument(getMessage("error-password-too-long"));
    }

    user.setHashedPassword(hash);
  }
}
