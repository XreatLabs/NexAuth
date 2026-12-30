/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.premium;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import xyz.xreatlabs.nexauth.api.premium.PremiumException;
import xyz.xreatlabs.nexauth.api.premium.PremiumUser;
import xyz.xreatlabs.nexauth.api.util.ThrowableFunction;
import xyz.xreatlabs.nexauth.common.TestNexAuth;

class AuthenticPremiumProviderTest {

  private final Locale defaultLocale = Locale.getDefault();

  @AfterEach
  void restoreLocale() {
    Locale.setDefault(defaultLocale);
  }

  @Test
  void normalizesNamesWithStableLocale() throws Exception {
    Locale.setDefault(Locale.forLanguageTag("tr-TR"));
    var observedNames = new ArrayList<String>();
    var provider =
        providerWithFetchers(
            name -> {
              observedNames.add(name);
              return null;
            });

    provider.getUserForName("ILKER");

    assertEquals(List.of("ilker"), observedNames);
  }

  @Test
  void failsClosedWhenAuthoritativeLookupFailsAndFallbacksMiss() throws Exception {
    var provider =
        providerWithFetchers(
            name -> {
              throw new PremiumException(
                  PremiumException.Issue.SERVER_EXCEPTION, "Mojang unavailable");
            },
            name -> null,
            name -> null);

    var exception = assertThrows(PremiumException.class, () -> provider.getUserForName("Steve"));

    assertEquals(PremiumException.Issue.SERVER_EXCEPTION, exception.getIssue());
  }

  @Test
  void allowsFallbackPremiumMatchAfterAuthoritativeLookupFails() throws Exception {
    var premium = new PremiumUser(UUID.randomUUID(), "Steve", false);
    var provider =
        providerWithFetchers(
            name -> {
              throw new PremiumException(
                  PremiumException.Issue.SERVER_EXCEPTION, "Mojang unavailable");
            },
            name -> premium);

    assertSame(premium, provider.getUserForName("Steve"));
  }

  @SafeVarargs
  private static AuthenticPremiumProvider providerWithFetchers(
      ThrowableFunction<String, PremiumUser, PremiumException>... fetchers) throws Exception {
    var provider = new AuthenticPremiumProvider(new TestNexAuth());
    Field field = AuthenticPremiumProvider.class.getDeclaredField("fetchers");
    field.setAccessible(true);
    @SuppressWarnings("unchecked")
    var configuredFetchers =
        (List<ThrowableFunction<String, PremiumUser, PremiumException>>) field.get(provider);
    configuredFetchers.clear();
    configuredFetchers.addAll(List.of(fetchers));
    return provider;
  }

  @Test
  void remembersPlayersAndUnusedNames() throws Exception {
    var lookups = new ArrayList<String>();
    var premium = new PremiumUser(UUID.randomUUID(), "Steve", true);
    var provider =
        providerWithFetchers(
            name -> {
              lookups.add(name);
              return name.equals("steve") ? premium : null;
            });

    for (int i = 0; i < 3; i++) {
      assertSame(premium, provider.getUserForName("Steve"));
      assertNull(provider.getUserForName("Nobody"));
    }
    assertEquals(List.of("steve", "nobody"), lookups);
  }

  @Test
  void knownPlayersCanJoinWhileTheServicesAreDown() throws Exception {
    var premium = new PremiumUser(UUID.randomUUID(), "Steve", true);
    var down = new AtomicBoolean();
    var lookups = new AtomicInteger();
    var provider =
        providerWithFetchers(
            name -> {
              lookups.incrementAndGet();
              if (down.get()) {
                throw new PremiumException(PremiumException.Issue.THROTTLED, "Slow down");
              }
              return premium;
            });

    provider.getUserForName("Steve");
    down.set(true);
    assertThrows(PremiumException.class, () -> provider.getUserForName("Alex"));
    assertThrows(PremiumException.class, () -> provider.getUserForName("Alex"));
    assertEquals(2, lookups.get(), "the services are left alone for a while after a failure");
    assertSame(premium, provider.getUserForName("Steve"), "but cached answers stay available");
  }

  @Test
  void unexpectedAnswersFailTheLookup() throws Exception {
    var provider =
        providerWithFetchers(
            name -> {
              throw new IllegalStateException("not what Mojang usually sends");
            },
            name -> null);

    assertThrows(PremiumException.class, () -> provider.getUserForName("Steve"));
  }
}
