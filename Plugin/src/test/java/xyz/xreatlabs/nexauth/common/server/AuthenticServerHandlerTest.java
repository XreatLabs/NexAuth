/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.server;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.xreatlabs.nexauth.common.TestNexAuth;
import xyz.xreatlabs.nexauth.common.TestNexAuth.TestPlayer;

class AuthenticServerHandlerTest {

  @TempDir Path folder;

  private TestNexAuth plugin;
  private AuthenticServerHandler<TestPlayer, String> handler;
  private final TestPlayer player = new TestPlayer(UUID.randomUUID(), "Player", "10.0.0.1");

  private void start(boolean ping, String... offline) throws Exception {
    plugin = TestNexAuth.start(folder, "ping-servers=" + ping, "limbo=['limbo']", "lobby.root=[]");
    plugin.offline.addAll(List.of(offline));
    handler = new AuthenticServerHandler<>(plugin);
    handler.getLobbyServers().clear();
    handler.registerLobbyServer("one", "root");
    handler.registerLobbyServer("two", "root");
  }

  @AfterEach
  void tearDown() throws Exception {
    if (plugin != null) plugin.stop();
  }

  private String lobby() {
    return handler.chooseLobbyServer(null, player, true, false);
  }

  @Test
  void choosesTheLeastCrowdedServer() throws Exception {
    start(true);
    plugin.servers.put("one", 5);
    assertEquals("two", lobby());
    plugin.servers.put("two", 6);
    assertEquals("one", lobby());
    plugin.servers.put("one", 100);
    assertEquals("two", lobby());
    plugin.servers.put("two", 100);
    assertNull(lobby(), "both are full");
  }

  @Test
  void skipsOfflineServersUnlessPingsAreDisabled() throws Exception {
    start(true, "one");
    plugin.servers.put("two", 50);
    assertEquals("two", lobby());
    plugin.stop();

    start(false, "one");
    plugin.servers.put("two", 50);
    assertEquals("one", lobby());
  }

  @Test
  void noticesAServerComingUpBeforeGivingUp() throws Exception {
    start(true, "one", "two");
    assertNull(lobby());

    plugin.offline.remove("two");
    Thread.sleep(1100);
    assertEquals("two", lobby());
  }
}
