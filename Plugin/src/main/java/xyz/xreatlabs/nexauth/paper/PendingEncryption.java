/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.paper;

import xyz.xreatlabs.nexauth.paper.protocol.KeyExchange;

/** A verified 26.4+ login waiting for the client to acknowledge that it will encrypt. */
record PendingEncryption(EncryptionData data, KeyExchange.Session session) {}
