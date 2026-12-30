/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.doctor;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.xreatlabs.nexauth.common.TestNexAuth;

class MessageKeySmokeTest {
  @Test
  void loadsDoctorAndStatusMessageKeys(@TempDir Path folder) throws Exception {
    var plugin = TestNexAuth.start(folder);
    try {
      var messages = plugin.getMessages().getMessages();
      for (var key :
          List.of(
              "info-status-header",
              "info-status-entry",
              "info-status-metrics",
              "info-doctor-header",
              "info-doctor-entry",
              "info-doctor-detail",
              "info-doctor-summary",
              "syntax.status",
              "syntax.doctor",
              "autocomplete.status",
              "autocomplete.doctor")) assertTrue(messages.containsKey(key), key);
    } finally {
      plugin.stop();
    }
  }
}
