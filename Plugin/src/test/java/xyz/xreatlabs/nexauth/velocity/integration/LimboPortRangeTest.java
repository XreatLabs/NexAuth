/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.velocity.integration;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import xyz.xreatlabs.nexauth.velocity.integration.LimboIntegrationVelocity.PortRange;

class LimboPortRangeTest {

  @Test
  void parsesRangesAndSinglePorts() {
    assertEquals(new PortRange(30000, 40000), PortRange.parse("30000-40000"));
    assertEquals(new PortRange(30000, 40000), PortRange.parse(" 30000 - 40000 "));
    assertEquals(new PortRange(25570, 25570), PortRange.parse("25570"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "abc", "30000-", "-1", "0", "40000-30000", "1-65536", "1-2-3"})
  void rejectsAnythingElseWithTheOptionName(String range) {
    var e = assertThrows(IllegalArgumentException.class, () -> PortRange.parse(range));
    assertTrue(e.getMessage().contains("limbo-port-range"), e.getMessage());
  }
}
