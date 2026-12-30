/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.command.commands.premium;

import co.aikar.commands.annotation.*;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import net.kyori.adventure.audience.Audience;
import xyz.xreatlabs.nexauth.api.event.events.WrongPasswordEvent.AuthenticationSource;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.command.InvalidCommandArgument;

@CommandAlias("premium|autologin")
public class PremiumEnableCommand<P> extends PremiumCommand<P> {

  public PremiumEnableCommand(AuthenticNexAuth<P, ?> plugin) {
    super(plugin);
  }

  @Default
  @Syntax("{@@syntax.premium}")
  @CommandCompletion("%autocomplete.premium")
  public CompletionStage<Void> onPremium(
      Audience sender, UUID uuid, P player, @Single String password) {
    return runAsync(
        () -> {
          checkAuthorized(player);
          plugin.getLoginTryListener().ensureCanAttempt(player);
          var user = getUser(player);
          if (!user.isRegistered())
            throw new InvalidCommandArgument(getMessage("error-not-registered"));
          checkCracked(user);

          checkPassword(user, player, password, AuthenticationSource.PREMIUM_ENABLE);

          plugin.getCommandProvider().registerConfirm(uuid);

          sender.sendMessage(getMessage("prompt-confirm"));
        });
  }
}
