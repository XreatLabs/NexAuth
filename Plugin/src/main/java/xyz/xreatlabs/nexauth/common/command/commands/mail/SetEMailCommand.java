/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.command.commands.mail;

import co.aikar.commands.annotation.*;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.audience.Audience;
import xyz.xreatlabs.nexauth.api.event.events.WrongPasswordEvent.AuthenticationSource;
import xyz.xreatlabs.nexauth.common.AuthenticNexAuth;
import xyz.xreatlabs.nexauth.common.authorization.AuthenticAuthorizationProvider;
import xyz.xreatlabs.nexauth.common.command.InvalidCommandArgument;
import xyz.xreatlabs.nexauth.common.util.GeneralUtil;
import xyz.xreatlabs.nexauth.common.util.RateLimiter;

@CommandAlias("setemail")
public class SetEMailCommand<P> extends EMailCommand<P> {

  private final RateLimiter<UUID> limiter = new RateLimiter<>(1, TimeUnit.MINUTES);

  public SetEMailCommand(AuthenticNexAuth<P, ?> premium) {
    super(premium);
  }

  @Default
  @Syntax("{@@syntax.set-email}")
  @CommandCompletion("%autocomplete.set-email")
  public CompletionStage<Void> onSetMail(
      Audience sender, P player, UUID uuid, String mail, @Single String password) {
    return runAsync(
        () -> {
          checkAuthorized(player);
          plugin.getLoginTryListener().ensureCanAttempt(player);
          var user = getUser(player);

          checkPassword(user, player, password, AuthenticationSource.SET_EMAIL);

          if (limiter.tryAndLimit(uuid)) {
            throw new InvalidCommandArgument(getMessage("error-mail-throttle"));
          }

          var token = GeneralUtil.generateAlphanumericText(16);

          sender.sendMessage(getMessage("info-mail-sending"));

          try {
            mailHandler.sendVerificationMail(mail, token, user.getLastNickname());
            getAuthorizationProvider()
                .getEmailConfirmCache()
                .put(uuid, new AuthenticAuthorizationProvider.EmailVerifyData(mail, token, uuid));
          } catch (Exception e) {
            getLogger().error("Could not send a mail for " + user.getLastNickname(), e);
            throw new InvalidCommandArgument(getMessage("error-mail-not-sent"));
          }

          sender.sendMessage(getMessage("info-verification-mail-sent"));
        });
  }
}
