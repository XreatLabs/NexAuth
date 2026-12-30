/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.log;

import java.util.logging.Filter;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** {@link LogFilter} for servers that log through {@code java.util.logging}. */
public class SimpleLogFilter implements Filter {

  private final Filter filter;
  private final Logger logger;

  public SimpleLogFilter(Logger logger) {
    filter = logger.getFilter();
    this.logger = logger;
  }

  @Override
  public boolean isLoggable(LogRecord record) {
    if (filter != null && !filter.isLoggable(record)) return false;

    return LogFilter.allows(record.getMessage());
  }

  public void inject() {
    logger.setFilter(this);
  }
}
