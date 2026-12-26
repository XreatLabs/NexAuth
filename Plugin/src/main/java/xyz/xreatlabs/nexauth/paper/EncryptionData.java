/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.paper;

import java.security.KeyPair;
import java.util.UUID;
import xyz.xreatlabs.nexauth.paper.protocol.ClientPublicKey;

/**
 * A premium login waiting for the client's encryption response. {@code token} belongs to the RSA
 * handshake before 26.4; {@code exchangeKeys} and {@code salt} to the key exchange from 26.4 on.
 */
public record EncryptionData(
    String username,
    UUID uuid,
    ClientPublicKey publicKey,
    byte[] token,
    KeyPair exchangeKeys,
    long salt) {}
