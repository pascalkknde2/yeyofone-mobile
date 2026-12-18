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

## Verification

2026-12-17.

**Done: tests before packaging.** The release workflow now runs, on each architecture and before the app is built: `bun run typecheck`, `bun test` (59 tests) and `cargo test --workspace --locked --features native-voip`. I ran those exact commands here on an Intel Mac after a native build: all passed (Rust: 34, 16, 30, 8, 14, 14, 18 tests across the crates; 4 ignored are the real-audio and device tests).

**Done: internal and public signing are told apart.** A step reads the secrets: a Developer ID identity plus notarization credentials means a public build, anything else is internal. Internal DMGs get an `-internal` name suffix and tag releases are published as pre-releases. A public build also runs `stapler validate` and `spctl --assess`; every build runs `codesign --verify --deep --strict`.

**Not verified.** The workflow has not run on GitHub (no runner here), so the new steps, the `-internal` rename and the pre-release flag are untested until the next `workflow_dispatch` run.

**Still open (needs a decision or hardware)**
- The public-release decision: a paid Apple Developer account for a Developer ID certificate and notarization, and the PJSIP distribution licensing choice (still open in `pjsip-build.md`).
- Clean Apple Silicon and Intel Macs, never used for development, to check: installing the DMG, the microphone permission prompt, inbound ringing and two-way audio.
