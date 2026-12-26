/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.paper;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.InetAddress;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PaperSessionServiceTest {

  public interface Sessions {
    Object hasJoinedServer(String name, String serverHash, InetAddress ip) throws IOException;
  }

  public record Services(Sessions sessionService) {}

  /** Shape of 1.21.9+ servers. */
  public record ModernServer(Services services) {}

  /** Shape of older servers. */
  public record OlderServer(Sessions getSessionService) {}

  private static final InetAddress ADDRESS = InetAddress.getLoopbackAddress();

  private static final Sessions KNOWS_ALICE =
      (name, hash, ip) ->
          name.equals("Alice") && hash.equals("h") && ADDRESS.equals(ip) ? new Object() : null;

  @Test
  void asksTheSessionServiceOfEitherServerShape() throws IOException {
    for (Object server :
        new Object[] {new ModernServer(new Services(KNOWS_ALICE)), new OlderServer(KNOWS_ALICE)}) {
      assertEquals(Optional.of(true), PaperSessionService.hasJoined(server, "Alice", "h", ADDRESS));
      // Each argument has to arrive as it was passed.
      assertEquals(Optional.of(false), PaperSessionService.hasJoined(server, "Bob", "h", ADDRESS));
      assertEquals(
          Optional.of(false), PaperSessionService.hasJoined(server, "Alice", "x", ADDRESS));
      assertEquals(Optional.of(false), PaperSessionService.hasJoined(server, "Alice", "h", null));
    }
  }

  @Test
  void leavesUnknownServersToTheCaller() throws IOException {
    assertEquals(Optional.empty(), PaperSessionService.hasJoined(new Object(), "Alice", "h", null));
    assertEquals(Optional.empty(), PaperSessionService.hasJoined(null, "Alice", "h", null));
  }

  @Test
  void failsClosedWhenTheSessionServiceIsUnavailable() {
    var server =
        new OlderServer(
            (name, hash, ip) -> {
              throw new IOException("down");
            });

    assertThrows(
        IOException.class, () -> PaperSessionService.hasJoined(server, "Alice", "h", null));
  }
}
