/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity;

import static org.junit.jupiter.api.Assertions.*;

import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.lang.reflect.Proxy;
import java.util.List;
import org.junit.jupiter.api.Test;
import xyz.xreatlabs.nexauth.api.authorization.AuthorizationProvider;

class BlockersTest {
  private static <T> T stub(Class<T> type) {
    return type.cast(
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (self, method, args) ->
                switch (method.getName()) {
                  case "equals" -> self == args[0];
                  case "hashCode" -> System.identityHashCode(self);
                  default -> null;
                }));
  }

  @Test
  @SuppressWarnings("unchecked")
  void onlyRegisteredLimbosAreReachableBeforeLoginOrDuringSetup() {
    var player = stub(Player.class);
    var limbo = stub(RegisteredServer.class);
    var lobby = stub(RegisteredServer.class);
    var authorized = new java.util.concurrent.atomic.AtomicBoolean();
    var setup = new java.util.concurrent.atomic.AtomicBoolean();
    var auth =
        (AuthorizationProvider<Player>)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {AuthorizationProvider.class},
                (self, method, args) ->
                    switch (method.getName()) {
                      case "isAuthorized" -> authorized.get();
                      case "isAwaiting2FA" -> setup.get();
                      default -> throw new AssertionError(method);
                    });
    var blockers = new Blockers(auth, null, List.of(limbo));
    var connect = new ServerPreConnectEvent(player, limbo, null);
    blockers.onServerConnect(connect);
    assertTrue(connect.getResult().isAllowed());
    connect.setResult(ServerPreConnectEvent.ServerResult.allowed(lobby));
    blockers.onServerConnect(connect);
    assertFalse(connect.getResult().isAllowed());
    authorized.set(true);
    var transfer = new ServerPreConnectEvent(player, lobby, null);
    blockers.onServerConnect(transfer);
    assertTrue(transfer.getResult().isAllowed());
    setup.set(true);
    blockers.onServerConnect(transfer);
    assertFalse(transfer.getResult().isAllowed());
  }
}
