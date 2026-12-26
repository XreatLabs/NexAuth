/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.paper;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.util.Optional;

/** Reflective access to the {@code hasJoinedServer} call of the server's own session service. */
final class PaperSessionService {

  private PaperSessionService() {}

  /**
   * @return whether the player joined, or empty when this server exposes no session service with a
   *     compatible signature
   * @throws IOException when the session service could not answer
   */
  static Optional<Boolean> hasJoined(
      Object minecraftServer, String username, String serverHash, InetAddress ip)
      throws IOException {
    if (minecraftServer == null) {
      return Optional.empty();
    }

    Object service;
    Method hasJoinedServer;
    try {
      Object owner = minecraftServer;
      Method accessor;
      try {
        // 1.21.9+: MinecraftServer.services().sessionService()
        owner = minecraftServer.getClass().getMethod("services").invoke(minecraftServer);
        accessor = owner.getClass().getMethod("sessionService");
      } catch (NoSuchMethodException e) {
        owner = minecraftServer;
        accessor = minecraftServer.getClass().getMethod("getSessionService");
      }
      service = accessor.invoke(owner);
      // Looked up on the declared interface, since the instance may be a proxy.
      hasJoinedServer =
          accessor
              .getReturnType()
              .getMethod("hasJoinedServer", String.class, String.class, InetAddress.class);
    } catch (ReflectiveOperationException e) {
      return Optional.empty();
    }

    try {
      return Optional.of(hasJoinedServer.invoke(service, username, serverHash, ip) != null);
    } catch (InvocationTargetException e) {
      throw new IOException("Session service could not verify " + username, e.getCause());
    } catch (IllegalAccessException e) {
      throw new IOException("Session service is not accessible", e);
    }
  }
}
