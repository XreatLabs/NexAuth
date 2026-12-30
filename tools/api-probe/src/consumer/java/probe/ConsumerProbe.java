package probe;

import java.util.Objects;
import xyz.xreatlabs.nexauth.api.provider.NexAuthProvider;

/** Compiled with only the API dependency, without Paper, Velocity or the plugin implementation. */
public final class ConsumerProbe {
  public static <P, S> Runnable attach(Object instance, Class<P> playerType, Class<S> serverType) {
    var api = NexAuthProvider.require(instance, playerType, serverType);
    Objects.requireNonNull(api.getParsedVersion());
    Objects.requireNonNull(api.getDefaultCryptoProvider());
    Objects.requireNonNull(api.getMessages().getMessage("info-registered"));
    if (api.getServerHandler().getLobbyServers().isEmpty()) {
      throw new IllegalStateException("Empty lobby list");
    }
    var events = api.getEventProvider();
    var listener = events.subscribe(api.getEventTypes().authenticated, event -> {
      var player = Objects.requireNonNull(event.getPlayer());
      if (event.getPlugin() != api || !event.getUUID().equals(event.getUser().getUuid())
          || !api.getAuthorizationProvider().isAuthorized(player)) {
        throw new IllegalStateException("Inconsistent login event");
      }
      Objects.requireNonNull(event.getAudience());
      api.getLogger().info("API_PROBE " + event.getReason() + " " + event.getUser().getLastNickname());
    });
    api.getLogger().info("API_PROBE READY " + api.getVersion());
    return () -> events.unsubscribe(listener);
  }
}
