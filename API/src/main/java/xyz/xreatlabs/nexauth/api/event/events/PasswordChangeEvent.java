/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.api.event.events;

import org.jetbrains.annotations.Nullable;
import xyz.xreatlabs.nexauth.api.crypto.HashedPassword;
import xyz.xreatlabs.nexauth.api.event.PlayerBasedEvent;

/**
 * Fired after the replacement password has been saved, including staff changes and email resets.
 *
 * @param <P> The platform player type
 * @param <S> The platform server or world type
 * @author kyngs
 */
public interface PasswordChangeEvent<P, S> extends PlayerBasedEvent<P, S> {

  /**
   * Gets the player's old password, in hashed form
   *
   * @return the previous hash, or null if there was no password
   */
  @Nullable
  HashedPassword getOldPassword();
}
