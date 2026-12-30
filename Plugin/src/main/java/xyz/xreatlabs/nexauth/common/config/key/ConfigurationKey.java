/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.config.key;

import java.util.Objects;

/** The default supplies both the value for new installs and the type used during validation. */
public record ConfigurationKey<T>(String key, T defaultValue, String comment) {
  public ConfigurationKey {
    Objects.requireNonNull(key);
    Objects.requireNonNull(defaultValue);
    Objects.requireNonNull(comment);
  }
}
