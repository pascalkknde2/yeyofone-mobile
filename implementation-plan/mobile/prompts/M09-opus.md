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

## Verification

**Decision (6 December 2026): no Opus in this voice release.** Opus stays deferred.

**Options considered**
1. *No Opus (chosen).* Ship what is already built and tested. No native change, so none of the M08/M19 device results are invalidated.
2. *Opus on both.* Build libopus for `arm64-v8a`, `armeabi-v7a`, `x86_64` and the three iOS slices, rebuild the bridge and xcframework, enable Opus on the PBX (a user-run change), then prove negotiation and listen to both legs on the Samsung, Moto and iPhone.
3. *Android only.* Rejected: the two platforms would sound different.

**Codec list for this release (both platforms)**
- G.722 (wideband, 16 kHz), PCMA and PCMU (narrowband, 8 kHz).
- **Correction (6 December 2026):** the iOS build is exactly G.722, PCMU and PCMA (Opus, iLBC, GSM, Speex, G.722.1, AMR, SILK and Lyra are disabled). The Android engine also carries iLBC, GSM, Speex (8, 16 and 32 kHz) and AMR/AMR-WB at PJSIP's default priorities, and only sets explicit priorities for G.722 (220), PCMU (100) and PCMA (90); the Settings › Advanced codec list on the Samsung showed them. Opus is still not built on either platform. Disabling the extras on Android (priority 0) would match iOS but changes what is offered to the PBX, so it needs a call test; not done. The Android build sources and iOS build profile list this ([SOURCE.md](../../../yeyofone-android/core/voip-pjsip/third_party/pjproject/SOURCE.md), [pjsip-build.md](../../../yeyofone-ios/docs/pjsip-build.md)).
- The Android "Audio codecs" screen reads the list from the running engine, so it shows what is built rather than a fixed claim. No app text promises Opus.
- Calls with G.722 were already heard clearly in the M19 matrix.

**Fixed:** `yeyofone-android/docs/pjsip-build.md` still said TLS was disabled and treated Opus as a candidate feature; it now matches `SOURCE.md`.

**Outstanding product decision:** revisit Opus only if poor-network quality becomes a goal (Opus adds in-band loss concealment and adaptive bitrate). It would need the option 2 work plus Opus enabled on the PBX.
