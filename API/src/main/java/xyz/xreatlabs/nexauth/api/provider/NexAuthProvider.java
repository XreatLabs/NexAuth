/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.api.provider;

import xyz.xreatlabs.nexauth.api.NexAuthPlugin;

/**
 * This class is used to obtain the instance of the plugin
 *
 * @param <P> The type of the player
 * @param <S> The type of the server
 */
public interface NexAuthProvider<P, S> {

  /**
   * Gets the instance of the plugin
   *
   * @return the instance of the plugin
   */
  NexAuthPlugin<P, S> getNexAuth();

  /**
   * Gets a typed API from the platform's NexAuth plugin instance. Call after NexAuth has enabled.
   * Depend on NexAuth and use the API as a compile-only dependency so both plugins share its
   * classes.
   *
   * @param instance the plugin instance returned by the platform plugin manager
   * @param playerType the platform's Player interface
   * @param serverType World on Paper or RegisteredServer on Velocity
   * @param <P> the player type
   * @param <S> the server type
   * @return the running API for this platform
   * @throws IllegalStateException if the plugin is unavailable or has not initialized
   * @throws IllegalArgumentException if the platform types do not match
   */
  @SuppressWarnings("unchecked")
  static <P, S> NexAuthPlugin<P, S> require(
      Object instance, Class<P> playerType, Class<S> serverType) {
    if (!(instance instanceof NexAuthProvider<?, ?> provider)) {
      throw new IllegalStateException(
          "NexAuth is unavailable. Check your plugin dependency and do not bundle the API.");
    }
    var api = provider.getNexAuth();
    if (api == null || api.getAuthorizationProvider() == null) {
      throw new IllegalStateException("NexAuth has not initialized yet");
    }
    var platform = api.getPlatformHandle();
    if (platform.getPlayerClass() != playerType || platform.getServerClass() != serverType) {
      throw new IllegalArgumentException(
          "Player or server type does not match the NexAuth platform");
    }
    return (NexAuthPlugin<P, S>) api;
  }
}
