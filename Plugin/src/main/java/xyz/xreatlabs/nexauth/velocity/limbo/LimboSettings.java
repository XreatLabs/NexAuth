/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.limbo;

/**
 * @param maxPlayers how many players fit, zero or less for no limit
 * @param motd plain text shown in the status response
 * @param keepAliveIntervalSeconds how often to ping playing clients
 * @param readTimeoutSeconds when to give up on a connection that sends nothing
 * @param forwardingMode how the proxy identifies players to its servers
 * @param forwardingSecret key or token of the forwarding mode, empty when it has none
 */
public record LimboSettings(
    int maxPlayers,
    String motd,
    int keepAliveIntervalSeconds,
    int readTimeoutSeconds,
    Forwarding.Mode forwardingMode,
    byte[] forwardingSecret) {}
