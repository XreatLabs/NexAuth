# NexAuth Agent Index

This file is the project map for coding agents working in this repository. Follow it before making broad changes.

## Project Summary

NexAuth is a Minecraft authentication plugin compiled to Java 21 bytecode with a JDK 25 toolchain. It builds one shaded `NexAuth.jar` from two Gradle modules:

- `API/` exposes public API contracts used by integrations and tests.
- `Plugin/` contains the runtime implementation for Velocity and Paper/Purpur.

BungeeCord and Waterfall support has been removed. Do not reintroduce Bungee platform classes, `bungee.yml`, Bungee loaders, or Bungee-only dependencies unless the user explicitly asks for a new platform effort.

## Supported Runtime Architecture

### Velocity Mode

Velocity mode installs `NexAuth.jar` on the Velocity proxy. Authentication happens before players reach backend servers. The Velocity adapter lives in:

- `Plugin/src/main/java/xyz/xreatlabs/nexauth/velocity/`

Velocity may use:

- `VelocityNexAuth` for lifecycle and platform integration.
- `VelocityListeners` and `Blockers` for login/auth flow.
- `LimboIntegrationVelocity` for local limbo integration.
- `VelocityRedisBungeeIntegration` for optional RedisBungee-compatible multi-proxy presence checks. The name is historical and belongs to the RedisBungee API, not Bungee platform support.

### Paper Mode

Paper mode installs `NexAuth.jar` directly on Paper/Purpur. The server must run offline mode. The Paper adapter lives in:

- `Plugin/src/main/java/xyz/xreatlabs/nexauth/paper/`

Important classes:

- `PaperBootstrap` is the Bukkit/Paper plugin entrypoint.
- `PaperNexAuth` adapts common auth logic to Paper.
- `PaperListeners` handles login/pre-login flow, premium checks, encryption handoff, and spawn routing.
- `paper/protocol/*` contains PacketEvents-based packet handling and inventory hiding.

### Shared Core

Shared auth logic lives in:

- `Plugin/src/main/java/xyz/xreatlabs/nexauth/common/`

This package owns configuration, database providers, commands, metrics, doctor/status diagnostics, mail, premium auth, rate limiting, and shared listener behavior.

Settings use `config.toml` and messages use `messages.toml`. Add typed settings in `common/config/ConfigurationKeys.java` or the corresponding database connector. The message catalog lives in `Plugin/src/main/resources/nexauth/messages.toml`. `TomlFile` adds missing defaults, `LegacyConfig` imports older HOCON files read-only, and `PluginConfiguration` publishes validated snapshots. Cover upgrades and reloads in `TomlConfigurationTest`. Use `TestNexAuth.boot` for existing files and `TestNexAuth.start` for inline TOML settings.

### Embedded Limbo

The embedded limbo/protocol server lives in:

- `Plugin/src/main/java/xyz/xreatlabs/nexauth/velocity/limbo/`

This code handles protocol-level compatibility. Per-version packet ids resolve through the packetevents-api mapping tables via `PacketRegistry`, the single seam to swap if a packetevents bump breaks `PacketType.prepare()`.

How it fits together:

- `LimboPackets` lays out every packet, `ProtocolSnapshot` holds the finished bytes for one protocol, built on first use and shared by all connections.
- `LimboConnection` is the state machine of one player, `PacketFrames` adds the length prefixes and `VarIntFrameDecoder` reads them, `LimboServer` binds the port and `LimboTransport` owns the event loops shared by all limbo servers.
- `KnownPacks` names the vanilla data a client may already have. Entries listed in it are sent without their contents, but only if the client confirms the pack; others get everything.

Packet ids are only part of a new Minecraft version. Also check:

- Registry and tag data: `Plugin/src/main/resources/dimension/`, captured with `tools/registry-capture/capture.py` and mapped in `RegistryData`.
- Known packs: add the version to `KnownPacks` and run `tools/registry-capture/check_known_packs.py`, which compares our data with the vanilla jar.
- Packet layouts: field changes in login success, join game, and chunk/light data have broken clients before. Decode the limbo with the vanilla client's codecs using `tools/limbo-probe/`; the integration test's stub client cannot catch a wrong layout on its own.

Measure changes to it with `tools/limbo-bench/LimboBench.java`; its header explains how.

### Paper Premium Login

Paper mode performs the online-mode handshake itself. Servers before 26.4 use the RSA handshake; 26.4+ uses the X25519 key exchange in `paper/protocol/KeyExchange`. Session checks go through the server's own session service so ViaVersion can translate them for clients on the other side of that change. `tools/premium-test/` runs both handshakes against a local fake session server.

## Build and Test Commands

Build with JDK 25. Output stays Java 21 compatible (`options.release = 21`):

```bash
JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64 ./gradlew :Plugin:test shadowJar
```

The Paper matrix needs both runtimes: Java 21 (`JAVA21=/path/to/java`) for Paper 1.x and Java 25 for 26.x.

Run the optimized direct-Paper matrix:

```bash
tools/test-env/bin/paper-boundary.sh
```

Run the storage tests against real databases as well after changing `common/database/`: set `NEXAUTH_TEST_DATABASES` as shown in `NexAuthDatabaseServersTest`.

`TestNexAuth` is a plugin with a real configuration and SQLite database but no server, for unit tests of the shared core.

### Code Quality Tools

The project uses four static analysis tools applied to all subprojects:

- **Spotless** (`spotlessCheck` / `spotlessApply`): Google Java Format enforcement. Run `./gradlew spotlessApply` before committing.
- **SpotBugs** (`spotbugsMain`): Static bug detection with exclude filter at `config/spotbugs/exclude.xml`.
- **PMD** (`pmdMain`): Complexity, naming, dead code, and duplicate literal checks. Ruleset at `config/pmd/ruleset.xml`.
- **Dependency Analysis** (`projectHealth`): Detects unused dependencies. Run it per module with `./gradlew :API:projectHealth :Plugin:projectHealth`.
- **ArchUnit** (`ArchitectureBoundaryTest`): Enforces platform boundary rules (Paper must not import Velocity, Velocity must not import Paper, common must not import either).

Pre-commit hooks are in `.githooks/`. Install with:

```bash
git config core.hooksPath .githooks
```

This checks protocol/API boundary versions from `1.20` through current Paper rather than every patch release.

## Local Test Environment

Tracked harness files live in:

- `tools/test-env/`

Generated runtime state lives in ignored `run/`.

Setup:

```bash
tools/test-env/setup.sh
```

Velocity + backend Paper stack:

```bash
tools/test-env/bin/start-all.sh
tools/test-env/bin/bot.sh
tools/test-env/bin/stop-all.sh
```

Mineflayer smoke scripts live under `tools/test-env/bot/`.

## Dependency Rules

- Runtime third-party libraries are declared with Libby in `Plugin/build.gradle.kts`.
- Keep platform-specific dependencies scoped to their platform.
- Keep `net.kyori.option` relocated with Configurate. Without it, Paper can split Kyori option classes across classloaders.
- PacketEvents is required by Paper packet listeners and inventory hiding. It is shaded, currently a 2.15.2 snapshot; move to the release once published.
- PacketEvents is shaded with its own relocated Adventure (`packetEventsJar`), so it works on every server's Adventure version. Never pass a server `Component` into a PacketEvents API; serialize it first, as `LoginDisconnect` does.
- Libby-downloaded Adventure jars stay pinned at 4.14.0. Server classes take precedence, and a newer jar adds classes that break older servers.
- Libby cannot relocate class files newer than Java 24; the build fails if a downloaded jar contains one.
- Velocity RedisBungee support should use the Velocity artifact, not Bungee platform APIs.

## Editing Rules

- Keep platform adapters separate. Do not let Paper import Velocity classes or Velocity import Paper classes.
- Shared behavior belongs in `common/` only when it is truly platform-neutral.
- Do not put generated server files, downloaded jars, logs, worlds, or `node_modules` into git.
- Do not delete ignored `run/` runtime files unless the task is specifically about cleaning the local smoke environment.
- If changing protocol compatibility, add or update focused tests under `Plugin/src/test/java/xyz/xreatlabs/nexauth/velocity/limbo/`.
- If changing auth flow, run unit tests and at least one relevant smoke test.

## Current Compatibility Notes

- Paper-only matrix covers boundary versions `1.20`, `1.20.2`, `1.20.4`, `1.20.6`, `1.21`, `1.21.3`, `1.21.4`, `1.21.5`, `1.21.6`, `1.21.8`, `1.21.10`, `1.21.11`, `26.1.2`, `26.2`, `26.3`, and `26.4.1`.
- Mineflayer's newest protocol is `26.1`; it reaches newer Paper through ViaBackwards. `tools/limbo-probe/` covers native 26.2+ clients against the limbo and Velocity.
- NexAuth intentionally shuts down after first-time config generation; smoke harnesses account for this with a two-phase boot.
