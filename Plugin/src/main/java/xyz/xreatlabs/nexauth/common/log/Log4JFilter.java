/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.common.log;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.filter.AbstractFilter;

/** {@link LogFilter} for servers that log through Log4j, which are Paper and Velocity. */
public class Log4JFilter extends AbstractFilter {

  public void inject() {
    ((Logger) LogManager.getRootLogger()).addFilter(this);
  }

  /** Called for messages that passed the level check only, once their parameters are filled in. */
  @Override
  public Result filter(LogEvent event) {
    return LogFilter.allows(event.getMessage().getFormattedMessage())
        ? Result.NEUTRAL
        : Result.DENY;
  }
}
