/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.api.event.events;

import xyz.xreatlabs.nexauth.api.event.PlayerBasedEvent;

/**
 * Fired when a player or administrator changes automatic login. The user already has the new state
 * and listeners may change it before the database write.
 *
 * @param <P> The platform player type
 * @param <S> The platform server or world type
 * @author kyngs
 */
public interface PremiumLoginSwitchEvent<P, S> extends PlayerBasedEvent<P, S> {}
