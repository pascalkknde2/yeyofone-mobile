# M09 Opus

**Scope** — Both mobile clients. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#voice-mvp-gaps) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Resolve whether the voice release promises Opus. If included, update the builds and prove negotiation on each platform. Otherwise publish the actual codec list.

## Finding and acceptance criteria

The Android native manifest and iOS build profile both exclude Opus. G.711 and G.722 already have native support. If Opus remains an MVP promise, build and package it for each supported architecture, verify codec negotiation and listen to both legs. Otherwise publish the supported codec list for this release.

## Source entry points

- [SOURCE.md](../../../yeyofone-android/core/voip-pjsip/third_party/pjproject/SOURCE.md)
- [pjsip-build.md](../../../yeyofone-ios/docs/pjsip-build.md)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update M09 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
