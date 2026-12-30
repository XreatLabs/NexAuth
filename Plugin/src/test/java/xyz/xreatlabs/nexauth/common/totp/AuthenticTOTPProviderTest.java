/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.totp;

import static org.junit.jupiter.api.Assertions.*;

import dev.samstevens.totp.code.DefaultCodeGenerator;
import org.junit.jupiter.api.Test;
import xyz.xreatlabs.nexauth.common.TestNexAuth;

class AuthenticTOTPProviderTest {

  @Test
  void codesKeepTheirLeadingZeros() {
    assertEquals("000042", AuthenticTOTPProvider.formatCode(42));
    assertEquals("000000", AuthenticTOTPProvider.formatCode(0));
    assertEquals("123456", AuthenticTOTPProvider.formatCode(123456));
  }

  @Test
  void acceptsTheCurrentCodeOnly() throws Exception {
    var secret = "JBSWY3DPEHPK3PXP";
    var provider = new AuthenticTOTPProvider(new TestNexAuth());
    int code =
        Integer.parseInt(
            new DefaultCodeGenerator().generate(secret, System.currentTimeMillis() / 1000 / 30));

    assertTrue(provider.verify(code, secret));
    assertFalse(provider.verify(-1, secret));
    assertFalse(provider.verify(1_000_000 + code, secret));
  }
}
