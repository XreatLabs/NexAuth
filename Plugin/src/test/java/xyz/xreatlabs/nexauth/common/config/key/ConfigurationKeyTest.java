/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.config.key;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ConfigurationKeyTest {
  @Test
  void keysRequireATypedDefault() {
    assertThrows(NullPointerException.class, () -> new ConfigurationKey<>("key", null, "comment"));
    assertEquals(42, new ConfigurationKey<>("key", 42, "comment").defaultValue());
  }
}
