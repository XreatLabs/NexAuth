/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.config;

/** Ports the limbo may use, both ends included. */
public record PortRange(int first, int last) {

  public PortRange {
    if (first < 1 || last > 65535 || first > last) {
      throw new IllegalArgumentException("Invalid limbo-port-range %d-%d".formatted(first, last));
    }
  }

  /** Parses {@code 30000-40000}, or a single port. */
  public static PortRange parse(String range) {
    String[] split = range.split("-", 2);
    try {
      int first = Integer.parseInt(split[0].trim());
      return new PortRange(first, split.length == 1 ? first : Integer.parseInt(split[1].trim()));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(
          "Invalid limbo-port-range '%s', expected for example 30000-40000".formatted(range), e);
    }
  }

  @Override
  public String toString() {
    return first + "-" + last;
  }
}
