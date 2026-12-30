# Changelog

All notable changes to this project will be documented in this file.

The format is inspired by [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project follows [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added
- A typed developer API lookup through `NexAuthProvider.require`, a standalone integration plugin for Paper and Velocity, and a local distribution check covering the plugin jar, API, sources and Javadoc.
- Database providers can implement targeted last-seen and last-server updates. The built-in SQL providers use these to avoid overwriting newer account data.
- `limbo-max-players` limits how many players the embedded limbo holds at once (default 0, no limit).
- Message `kick-internal-error`, shown when a player's account cannot be loaded.

### Changed
- Settings and messages now use `config.toml` and `messages.toml`. Replacing the jar and restarting imports existing HOCON files automatically, retaining the originals. Later updates fill in missing defaults and back up TOML before rewriting it.
- `/nexauth reload` validates settings and messages together. A failed reload keeps the last working pair. The change summary now covers database connector settings and hides JDBC URLs.
- Rewrote the embedded Velocity limbo. Packets are encoded once per protocol and shared by all players, and vanilla registry data is left out for clients that already have it. In a local benchmark, a 26.4.1 join took about 0.3 ms of CPU instead of 4 ms.
- The limbo listens on the loopback address only. `limbo-port-range` tries ports until one is free.
- Failed logins count per account and IP address, so rejoining no longer lifts a lockout or backoff, and guessing in `/changepassword`, `/premium` and `/setemail` counts as well. `max-login-attempts` still counts per connection.
- Players with 2FA need their code even when Protocolize is missing. Before, the code was silently not asked for.
- Mail uses implicit TLS on port 465 and requires STARTTLS on other ports with TLS, and checks the server's certificate name.
- Last-server updates, password hashing and database work run on a bounded pool, and nicknames and IP addresses are looked up through an index. Importing users from another plugin is much faster.
- `/nexauth reload` hides passwords and secrets in the differences it shows.

### Fixed
- Authorization stays false until a login has been saved. A disconnect during the write no longer produces a login event. Unknown connections, mismatched accounts and future session timestamps cannot grant access.
- Velocity checks the final connection destination against registered limbos before login and during 2FA setup.
- Offline account events expose the account UUID. Staff changes to premium mode fire the switch event, and remembering a lobby respects routing listeners.
- The API's Maven and Gradle metadata now expose public signature dependencies and target Java 21. Configuration reload rejects invalid limbo port ranges and negative capacities.
- A database or Mojang failure while joining no longer lets a player through as if they were new: they are kicked with a message.
- The new owner of a renamed premium name could be given the previous owner's account.
- MySQL 8 could not be used with its default authentication. It works for databases on the same machine now; for others, the log says which option to add to `jdbc-url`.
- With SQLite and PostgreSQL, two accounts whose names differ only in case can no longer both be registered.
- A server that has just come up is noticed before a player is kicked for lack of a lobby, and the backend's own reason is shown and logged when it refuses a player.
- Kicking a player for too many wrong 2FA codes failed because the message did not exist.
- 2FA codes starting with 0 were refused.
- A configuration file without a `revision` crashed the plugin.
- Paper: unauthorized players could still take part in several events, and the hidden inventory leaked through newer packets.

## [0.0.1-beta5] - 2026-12-26

### Added
- Support for Minecraft **26.2**, **26.3**, **26.4** and **26.4.1**, and for **Velocity 4.4.1**.
- Paper premium auto-login for the 26.4 key exchange that replaced the RSA login handshake.

### Fixed
- Velocity limbo: 26.2+ clients could not decode login success or join game, and 26.3+ clients could not decode chunk data.
- Paper: kicking a player during premium login failed on 26.x servers.
- Paper: the premium session check now uses the server's session service, so ViaVersion can translate it.
- Paper: the Velocity forwarding guard works again. A server with Velocity forwarding enabled now refuses to start NexAuth, as intended; previously the check never triggered on modern Paper.
- The build works on a clean checkout again (the Libby Gradle plugin it needed is no longer published).

### Changed
- Building now requires JDK 25; the jar still targets Java 21.
- Updated dependencies, Gradle 9.9.4, and PacketEvents to a 2.15.2 snapshot, which is now shaded into the jar with its own private copy of Adventure.
- Rewrote the Velocity embedded limbo as a purpose-built version-dynamic implementation, replacing the vendored NanoLimbo tree.

## [0.0.1-beta4] - 2026-05-27

### Added
- Integrated **NexLimbo** as the recommended limbo system for proxy-based authentication flows.
- Added support for Minecraft **1.21.5** through **1.21.11** and Paper **26.1.2**.
- Added operator-facing doctor and status diagnostics to improve production observability.
- Added packet-level inventory hiding for unauthenticated players.
- Added premium-player title support on auto-login.

### Changed
- Updated the Paper API target to **1.21.10-R0.1-SNAPSHOT**.
- Updated Velocity compatibility to the latest supported snapshot line.
- Replaced NanoLimboPlugin dependency references with NexLimbo-focused integration and documentation.
- Improved update-check reliability with GitHub API, RSS feed, and HTML parsing fallbacks.
- Updated branding and default database naming to use **nexauth** consistently.
- Unified `/nexauth reload` behavior with configuration diff display.
- Removed the BungeeCord/Waterfall platform implementation, plugin descriptor, upload loaders, and Bungee-only dependencies.
- Preserved the Velocity + Paper + mineflayer local smoke environment under `tools/test-env`.

### Fixed
- Hardened Velocity startup authentication flow to avoid startup/login failures when dependent systems are not fully ready.
- Added null-safety guards for database lookup failures in platform listeners.
- Fixed Adventure dependency forcing so compatibility constraints apply only to runtime configurations.
- Improved release runtime packaging by switching Netty to Libby runtime download instead of shading it directly.
- Relocated `net.kyori.option` with Configurate to avoid Paper classloader conflicts.
- Updated PacketEvents to fix login/configuration packet parsing on newer Paper versions.
- Added Paper encryption reflection support for the newer `net.minecraft.util.Crypt#getCipher` runtime path.
- Hardened Paper premium session verification so Mojang session-server errors fail closed instead of being treated as valid joins.
- Made premium username normalization locale-safe and fail closed when Mojang's authoritative lookup is unavailable and fallback APIs miss.
- Required an already authorized, registered session before enabling, confirming, or disabling premium login from player commands.

### Security
- Continued support for secure password hashing, TOTP 2FA, and premium-account authentication flows across supported platforms.

## [0.0.1-beta3] - 2025-10-09

### Added
- Added support for Minecraft **1.21.5** through **1.21.10**.
- Integrated **NexLimbo** as the official limbo system for NexAuth.
- Replaced NanoLimboPlugin dependency references with NexLimbo integration across the project.

### Changed
- Updated the Paper API target to **1.21.10-R0.1-SNAPSHOT**.
- Updated build configuration for better dependency management.
- Integrated NexLimbo as a local subproject for tighter integration.
- Renamed limbo-related configuration references to NexLimbo naming.

### Fixed
- Fixed Paper **1.21.10** compatibility by restricting Adventure version forcing to runtime configurations only.

## [0.0.1-beta2] - 2025-07-16

### Added
- Added premium account titles for premium-player auto-login.
- Added packet-level inventory hiding for unauthenticated players.
- Added enhanced update-check fallback methods.

### Changed
- Updated all database references from `librelogin` to `nexauth`.
- Rebranded command permissions and project branding throughout the codebase.
- Improved title handling to use the existing `use-titles` configuration option.

### Fixed
- Improved update-checker error handling.

## [0.0.1-beta] - 2025-07-15

### Added
- Initial beta release of **NexAuth**.
- Added support for Minecraft **1.21.7**.
- Added legacy multi-platform support.
- Added support for MySQL, PostgreSQL, and SQLite.
- Added TOTP 2FA, premium integration, email support, and migration tooling.

### Changed
- Updated NanoLimboPlugin API usage to **1.0.15**.
- Updated GitHub links and documentation references to the NexAuth repository.
- Optimized shadow JAR generation and release API usage.
- Fixed semantic-version parsing for beta releases.

### Security
- Documented the beta release as pre-production and recommended backups/testing before use.

[Unreleased]: https://github.com/Xreatlabs/NexAuth/compare/0.0.1-beta5...HEAD
[0.0.1-beta5]: https://github.com/Xreatlabs/NexAuth/compare/0.0.1-beta4...0.0.1-beta5
[0.0.1-beta4]: https://github.com/Xreatlabs/NexAuth/compare/0.0.1-beta3...0.0.1-beta4
[0.0.1-beta3]: https://github.com/Xreatlabs/NexAuth/compare/0.0.1-beta2...0.0.1-beta3
[0.0.1-beta2]: https://github.com/Xreatlabs/NexAuth/compare/0.0.1-beta...0.0.1-beta2
[0.0.1-beta]: https://github.com/Xreatlabs/NexAuth/releases/tag/0.0.1-beta
