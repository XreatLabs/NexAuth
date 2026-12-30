/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.database.connector;

/** Thrown when no connection to the database could be obtained, so nothing is known about users. */
public class DatabaseUnavailableException extends IllegalStateException {

  public DatabaseUnavailableException(Throwable cause) {
    super("The database is not available", cause);
  }
}
