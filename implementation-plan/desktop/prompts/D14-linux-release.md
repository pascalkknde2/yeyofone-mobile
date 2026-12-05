# D14 Linux release

**Scope** — Linux. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#integration-and-release-work) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Use the existing Debian build recipe on Linux x86-64. Verify installation, Secret Service, device audio, inbound/outbound calls, upgrade and uninstall.

## Finding and acceptance criteria

Linux has an x86-64 build recipe, ALSA integration and Secret Service support. A Linux runtime/package validation job is absent from the desktop release workflow. Windows lacks a supported credential-store path and a verified calling installer. Build the Debian package on Linux and test installation, credentials, audio, registration and upgrade. Before claiming Windows support, implement its secure storage and prove a native build and clean install.

## Source entry points

- [linux-desktop.md](../../../yeyofone-desktop/docs/linux-desktop.md)
- [accounts.rs](../../../yeyofone-desktop/crates/platform/src/accounts.rs)
- [desktop-macos-release.yml](../../../.github/workflows/desktop-macos-release.yml)

## Handoff

Capture the baseline first. Where a required device, account or service is unavailable, record the exact prerequisite and the checks still pending. Update D14 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
