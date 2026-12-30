/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.api.event.events;

import xyz.xreatlabs.nexauth.api.event.ServerChooseEvent;

/**
 * Allows you to determine to which limbo player should be sent.
 *
 * @param <P> The platform player type
 * @param <S> The platform server or world type
 * @author kyngs
 * @see ServerChooseEvent#setServer
 */
public interface LimboServerChooseEvent<P, S> extends ServerChooseEvent<P, S> {}
