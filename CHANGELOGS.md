# NexAuth Release Notes

## NexAuth 0.0.1-beta5

### Minecraft 26.4.1 and Velocity 4.4.1

#### What's New
- Support for Minecraft **26.2**, **26.3**, **26.4** and **26.4.1**, and for **Velocity 4.4.1**
- Premium auto-login on Paper works with the new login encryption introduced in 26.4

#### Fixes
- Players on 26.2 and newer can get through the built-in Velocity limbo again
- Kicking a player during premium login no longer fails on Paper 26.x

#### Before You Update
- **Paper with Velocity forwarding enabled:** NexAuth now refuses to start. Install it on the proxy instead. This was always intended, but the check did not work on modern Paper.
- **Requirements:** Paper/Purpur 1.20 to 26.4.1, or Velocity. Java 21 or newer (Paper 26.x and Velocity 4.x need Java 25).
- This is a beta. Back up your database before updating.

**Full Changelog**: https://github.com/Xreatlabs/NexAuth/compare/0.0.1-beta4...0.0.1-beta5

---

## NexAuth 0.0.1-beta4

### Beta Release

This beta continues NexAuth's modern Paper/Purpur and Velocity focus while carrying forward the latest compatibility and reliability work from the current codebase.

---

### What's New

#### Platform Support
- **0.0.1-beta4** release of NexAuth
- Support for Minecraft **1.13 through 1.21.11** and Paper **26.1.2**
- Updated Paper API target to **1.21.10-R0.1-SNAPSHOT**
- Ongoing compatibility with modern Velocity proxy environments

#### Authentication Platform Improvements
- **Integrated NexLimbo** as the recommended limbo system for NexAuth proxy setups
- Added operator-facing **doctor** and **status** commands for faster diagnostics
- Improved update-check reliability with layered GitHub API / feed / HTML fallbacks
- Unified `/nexauth reload` behavior with configuration diff display
- Removed BungeeCord and Waterfall platform support so maintenance can focus on Paper/Purpur and Velocity

### Reliability and Runtime Improvements

- **Velocity startup hardening** to reduce startup/login failures when dependent systems are still initializing
- **Runtime packaging cleanup** by moving Netty to Libby runtime download handling
- **Adventure compatibility fix** so version forcing only applies to runtime configurations
- **Null-safety improvements** around database lookup failures in platform listeners
- **Paper premium auth hardening** so Mojang session-server errors fail closed instead of being treated as valid joins
- **Locale-safe premium username normalization** with fail-closed handling when authoritative lookups are unavailable

### Supported Platforms

- **Paper/Purpur**: 1.13 - 1.21.11
- **Velocity**: Supported modern snapshot line
- **Java**: 21+

### Installation

1. Download `NexAuth.jar` from the assets below
2. Place it in your proxy/server `plugins` folder
3. Install **NexLimbo** for the complete proxy authentication limbo experience
4. Restart your server
5. Configure NexAuth for your deployment

### Important Notes

- **Beta Release**: Test before deploying to production and keep backups of your data.
- **Recommended Dependency**: Install NexLimbo on proxy setups for the best authentication flow.
- **Platform Scope**: BungeeCord and Waterfall are no longer shipped or maintained by NexAuth.

### Links

- **Repository**: https://github.com/Xreatlabs/NexAuth
- **Documentation**: https://github.com/Xreatlabs/NexAuth/wiki
- **Issues**: https://github.com/Xreatlabs/NexAuth/issues
- **Support**: https://discord.gg/xreatlabs

---

**Full Changelog**: https://github.com/Xreatlabs/NexAuth/compare/0.0.1-beta3...0.0.1-beta4
