# NexAuth

NexAuth is a Java 21 authentication plugin for modern Minecraft networks. It supports Velocity proxy deployments and direct Paper/Purpur server deployments, with premium auto-login, offline registration/login, TOTP support, database-backed users, and embedded Velocity limbos and Paper world routing.

NexAuth began as a LibreLogin fork and now focuses on current Paper and Velocity behavior. BungeeCord and Waterfall support has been removed.

## Status

![Java 21+](https://img.shields.io/badge/Java-21%2B-blue?style=for-the-badge)
![Minecraft 26.4.1](https://img.shields.io/badge/Minecraft-26.4.1-3c8527?style=for-the-badge)
![Platforms](https://img.shields.io/badge/Platforms-Paper%20%7C%20Velocity-0b7285?style=for-the-badge)
![License](https://img.shields.io/badge/License-MPL--2.0-2f9e44?style=for-the-badge)

## Features

- Offline registration and login for cracked/offline-mode players.
- Premium account auto-login and migration flows.
- TOTP two-factor authentication support.
- Session handling, name validation, and case-sensitivity checks.
- SQLite, MySQL/MariaDB, and PostgreSQL storage support.
- Geyser/Floodgate support for Bedrock players.
- Paper inventory hiding for unauthenticated players.
- Velocity proxy flow with a built-in lightweight limbo for unauthenticated players. It listens on the loopback address only; `limbo-port-range` and `limbo-max-players` configure it.
- Operator diagnostics through status/doctor tooling.

## Supported Platforms

| Platform | Status | Notes |
| --- | --- | --- |
| Velocity | Supported | Install `NexAuth.jar` on the proxy. Use a secured backend Paper server. |
| Paper/Purpur | Supported | Install `NexAuth.jar` directly on the server. The server must run in offline mode. |
| BungeeCord/Waterfall | Removed | The Bungee platform implementation and descriptor are no longer built or shipped. |

## Requirements

- Paper/Purpur 1.20 to 26.4.1, or Velocity (tested with 4.4.1). Clients up to 26.4.1.
- Java 21 or newer to run the plugin. Paper 26.x and Velocity 4.x themselves require Java 25.
- JDK 25 to build.
- `online-mode=false` where NexAuth is installed.
- Backend servers must not be exposed directly to the public internet in proxy deployments.

## Installation

Download [NexAuth.jar for 1.0.0](https://github.com/XreatLabs/NexAuth/releases/download/1.0.0/NexAuth.jar) or get it on [Modrinth](https://modrinth.com/plugin/nexauth). The separate API artifacts are for developers.

### Velocity Proxy

1. Build or download `NexAuth.jar`.
2. Place it in the Velocity `plugins/` directory.
3. Configure backend servers in Velocity.
4. Keep NexAuth on the proxy only for proxy-mode testing and production proxy deployments.
5. Start Velocity once to generate the files below. Edit them, then start Velocity again.

### Paper/Purpur Server

1. Build or download `NexAuth.jar`.
2. Place it in the Paper/Purpur `plugins/` directory.
3. Set `online-mode=false` in `server.properties`.
4. Restart once to generate configuration, fill it out, then restart again.

## Settings and messages

**Upgrading an existing server** — Stop the server or proxy, replace `NexAuth.jar`, and start it again. NexAuth imports `config.conf` and `messages.conf` automatically and continues startup. No manual conversion or extra restart is required. The original files stay in place for rollback. Once a TOML file exists, NexAuth ignores its matching `.conf` file.

**New installs** — NexAuth writes both TOML files and shuts down once so you can choose where players go. Look in `plugins/nexauth/` on Velocity or `plugins/NexAuth/` on Paper.

- Edit `config.toml` for routing, login rules, storage, and integrations. Set `limbo` near the top and `root` under `[lobby]`. Use separate destinations for waiting and authenticated players.
- Edit `messages.toml` for prompts, titles, disconnects, email templates, command syntax, and tab completion. Chat supports MiniMessage and legacy `&` colors. Keep placeholders such as `%username%` and command tokens such as `@players` when translating.

For example, a Velocity network with one built-in limbo and a forced host could use these entries in `config.toml`. Keep top-level settings above the first table header.

```toml
limbo = ["limbo0"]

[lobby]
root = ["hub"]
"play.example.com" = ["survival"]
```

On Paper, use world names and put all lobby worlds under `root`. Legacy forced hosts written with `§` are converted to quoted hostnames with dots.

Use `/nexauth reload` to validate both files and see what changed. If either fails validation, the running server keeps both previous versions. Use `/nexauth reload messages` or `/nexauth reload configuration` to load one file. Restart after changing servers, database connections, or integrations.

Leave `revision` unchanged. NexAuth adds missing defaults when it loads a file. Before rewriting existing TOML it saves a sibling `.bak` copy. Complete files are left alone. Keep backups and old configuration files private because they may contain credentials.

## Developer API

See the [developer guide](API/README.md) for the compile-only dependency, typed Paper and Velocity lookup, event handling and lifecycle. The server jar already contains the API.

## Local Development

Build and test:

```bash
JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64 ./gradlew :Plugin:test shadowJar
```

Run `JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64 python3 tools/check-release.py` to run both modules' checks, build the distribution, compile a separate integration plugin against an isolated local Maven repository and verify jar contents. This prints SHA-256 checksums. It creates no tags or remote publications.

Set up the preserved local test environment:

```bash
tools/test-env/setup.sh
```

Run the Velocity + Paper backend stack:

```bash
tools/test-env/bin/start-all.sh
tools/test-env/bin/bot.sh
tools/test-env/bin/stop-all.sh
```

Run the optimized Paper-only compatibility matrix:

```bash
tools/test-env/bin/paper-boundary.sh
```

After the distribution check, add `API_PROBE_JAR="$PWD/tools/api-probe/build/libs/NexAuthApiProbe.jar"` before the matrix command to require the registration event on each server. For the Velocity test, copy the probe jar into the test proxy's plugins folder, run the stack and look for `API_PROBE REGISTER` in its log after bot registration. Keep the probe off production servers.

The matrix checks protocol/API boundary versions from Minecraft `1.20` through the latest Paper line instead of repeating every patch release.

The storage tests also run against real MySQL, MariaDB and PostgreSQL servers when `NEXAUTH_TEST_DATABASES` is set; `NexAuthDatabaseServersTest` shows how to start them.

## Repository Layout

- `API/` - public API contracts and shared API tests.
- `Plugin/` - platform implementations, shared authentication logic, embedded limbo server, resources, and tests.
- `Plugin/src/main/java/xyz/xreatlabs/nexauth/velocity/` - Velocity platform adapter.
- `Plugin/src/main/java/xyz/xreatlabs/nexauth/paper/` - Paper/Purpur platform adapter.
- `Plugin/src/main/java/xyz/xreatlabs/nexauth/common/` - platform-neutral authentication, config, database, commands, metrics, and diagnostics.
- `Plugin/src/main/java/xyz/xreatlabs/nexauth/velocity/limbo/` - embedded limbo server (Velocity only; packet IDs resolved via PacketEvents).
- `tools/test-env/` - reproducible local Velocity/Paper/mineflayer smoke environment.
- `run/` - ignored generated runtime area used by local smoke tests.

## Credits

- [kyngs](https://github.com/kyngs), original LibreLogin author.
- [FastLogin contributors](https://github.com/games647/FastLogin), whose work helped inform the Paper premium login path.
- [Fejby](https://github.com/Fejby), for Floodgate testing support.

## License

NexAuth is free and open-source software licensed under the Mozilla Public License 2.0. See [LICENSE](LICENSE).
