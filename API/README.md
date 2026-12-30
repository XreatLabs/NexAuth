# NexAuth developer API

Use the API from the same revision as the server plugin. NexAuth includes the API at runtime. Keep it out of your plugin jar so both plugins use the same classes.

## Compile against 1.0.0

Download [API-1.0.0.jar](https://github.com/XreatLabs/NexAuth/releases/download/1.0.0/API-1.0.0.jar) into your project's `libs/` directory and use `compileOnly(files("libs/API-1.0.0.jar"))` alongside the platform API.

To use Maven coordinates, install the [API jar and POM](https://github.com/XreatLabs/NexAuth/releases/tag/1.0.0) with the following command. You can also run `./gradlew :API:publishToMavenLocal` from the `1.0.0` checkout with JDK 25.

```bash
mvn install:install-file -Dfile=API-1.0.0.jar -DpomFile=API-1.0.0.pom
```

```kotlin
repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    compileOnly("xyz.xreatlabs.nexauth:API:1.0.0")
}
```

For Maven, use the same coordinates with `<scope>provided</scope>`. Keep your platform dependency as well.

## Get the running plugin

Import `xyz.xreatlabs.nexauth.api.provider.NexAuthProvider`. The typed lookup checks availability and the platform classes. For an optional integration, check for the plugin before loading any class that references the API.

### Paper or Purpur

For a Bukkit plugin, add `depend: [NexAuth]` to `plugin.yml`. For a Paper plugin, use the following in `paper-plugin.yml`.

```yaml
dependencies:
  server:
    NexAuth:
      load: BEFORE
      required: true
      join-classpath: true
```

In `onEnable()`, use Bukkit's `Player` and `World` types.

```java
var instance = getServer().getPluginManager().getPlugin("NexAuth");
var api = NexAuthProvider.require(instance, Player.class, World.class);
```

### Velocity

Declare `@Dependency(id = "nexauth")` in your plugin dependencies. Use a late `ProxyInitializeEvent` handler and Velocity's `Player` and `RegisteredServer` types.

```java
var instance = server.getPluginManager().getPlugin("nexauth")
    .orElseThrow().getInstance().orElseThrow();
var api = NexAuthProvider.require(instance, Player.class, RegisteredServer.class);
```

## Listen for logins

```java
var events = api.getEventProvider();
var listener = events.subscribe(api.getEventTypes().authenticated, event -> {
    api.getLogger().info(event.getUUID() + " logged in via " + event.getReason());
});
// Save this callback in a field and run it when your plugin stops.
Runnable unsubscribe = () -> events.unsubscribe(listener);
```

- Check `api.getAuthorizationProvider().isAuthorized(player)` for the live connection. Unknown and disconnected players return false. Login events fire after authorization and can precede the backend transfer.
- Events run synchronously on their caller's thread, which can be a worker. Schedule thread-sensitive platform calls appropriately. Database methods are blocking. Keep them off the main server thread.
- Staff changes can have a null player. Use the event UUID for offline changes. A Floodgate player can have a null user.
- Register custom Velocity limbos with `api.getServerHandler().registerLimboServer(server)` before selecting one in a limbo event. Only registered limbos can receive unauthenticated players. Lobby listeners may override or cancel selection even when a last server is remembered.
- Register custom crypto or database providers needed by startup configuration before NexAuth enables, using the bootstrap's `getNexAuth()` during Paper load or an early Velocity initialization handler. Runtime services become available after enable.

The [standalone test plugin](../tools/api-probe) demonstrates both platforms. Its shared listener compiles with only the Maven API dependency.
