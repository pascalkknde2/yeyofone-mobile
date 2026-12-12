# D13 macOS release

**Scope** — macOS + CI. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#integration-and-release-work) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Add tests before packaging and distinguish internal from public signing. Verify the chosen distribution path on clean Intel and Apple Silicon Macs.

## Finding and acceptance criteria

The workflow builds Intel and Apple Silicon DMGs. It permits ad-hoc signing when a signing identity is absent and has no explicit unit-test step. The repository records native distribution licensing as an open decision. Establish the public-release signing and distribution decision, run tests before publishing, and verify installation, microphone permission, inbound ringing and two-way audio on clean Macs.

## Source entry points

- [desktop-macos-release.yml](../../../.github/workflows/desktop-macos-release.yml)
- [pjsip-build.md](../../../yeyofone-desktop/docs/pjsip-build.md)

## Handoff

Capture the baseline first. Where a required device, account or service is unavailable, record the exact prerequisite and the checks still pending. Update D13 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
