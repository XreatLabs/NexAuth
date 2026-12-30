/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.api.database;

import java.sql.Timestamp;
import java.util.UUID;

/**
 * This interface is used to read and write to the database.
 *
 * @author kyngs
 */
public interface ReadWriteDatabaseProvider extends ReadDatabaseProvider, WriteDatabaseProvider {
  /**
   * Records a join. Providers should update only the last-seen column to avoid overwriting
   * concurrent account changes.
   *
   * @param uuid account ID
   * @param time join time
   */
  default void updateLastSeen(UUID uuid, Timestamp time) {
    var user = getByUUID(uuid);
    if (user != null) {
      user.setLastSeen(time);
      updateUser(user);
    }
  }

  /**
   * Records a disconnect. Providers should update only the last-server column.
   *
   * @param uuid account ID
   * @param server last server or world
   */
  default void updateLastServer(UUID uuid, String server) {
    var user = getByUUID(uuid);
    if (user != null) {
      user.setLastServer(server);
      updateUser(user);
    }
  }
}
