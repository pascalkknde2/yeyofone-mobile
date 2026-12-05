# D15 Windows release

**Scope** — Windows. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#integration-and-release-work) and the [tracker](../../TRACKER.md) before starting.

## Assignment

If Windows is selected for release, implement secure credential storage and the native build, then prove a clean installation, credential lifecycle and a two-way call.

## Finding and acceptance criteria

Linux has an x86-64 build recipe, ALSA integration and Secret Service support. A Linux runtime/package validation job is absent from the desktop release workflow. Windows lacks a supported credential-store path and a verified calling installer. Build the Debian package on Linux and test installation, credentials, audio, registration and upgrade. Before claiming Windows support, implement its secure storage and prove a native build and clean install.

## Source entry points

- [linux-desktop.md](../../../yeyofone-desktop/docs/linux-desktop.md)
- [accounts.rs](../../../yeyofone-desktop/crates/platform/src/accounts.rs)
- [desktop-macos-release.yml](../../../.github/workflows/desktop-macos-release.yml)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update D15 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
