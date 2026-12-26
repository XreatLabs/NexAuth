/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.paper.protocol;

import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;

/**
 * The login state disconnect packet, with the reason serialized by the server's Adventure.
 *
 * <p>PacketEvents is shaded with a private copy of Adventure, so its own wrapper cannot take the
 * server's components.
 */
public final class LoginDisconnect extends PacketWrapper<LoginDisconnect> {

  private static final int MAX_REASON_LENGTH = 262144;

  private final String reason;

  public LoginDisconnect(Component reason) {
    super(PacketType.Login.Server.DISCONNECT);
    this.reason = GsonComponentSerializer.gson().serialize(reason);
  }

  @Override
  public void write() {
    writeString(reason, MAX_REASON_LENGTH);
  }
}
