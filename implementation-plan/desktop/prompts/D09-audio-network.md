# D09 Audio devices, codecs and network transitions

**Scope** — Desktop native audio. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Test device switching, sleep and network transitions first. Use the observed failure to decide whether to add device selection, route-change detection or codec work.

## Finding and acceptance criteria

Native calling opens OS-default input and output. A per-call device picker was not found. The documented build profile excludes Opus and software echo cancellation. The network check reports whether any interface is up, so switching between two live networks need not trigger a change. Test unplugging a headset mid-call, sleep/wake and Ethernet-to-Wi-Fi handover. Record whether registration and media each recover. Prioritize device selection, route-change detection or Opus according to the failures and provider requirements.

## Source entry points

- [bridge.cpp](../../../yeyofone-desktop/native/bridge.cpp)
- [lib.rs](../../../yeyofone-desktop/crates/voip/src/lib.rs)
- [pjsip-build.md](../../../yeyofone-desktop/docs/pjsip-build.md)

## Handoff

Capture the baseline first. Where a required device, account or service is unavailable, record the exact prerequisite and the checks still pending. Update D09 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

2026-12-17, Intel Mac, macOS, against the real PBX.

**Baseline (read from the code).**
- Audio devices: calls open the OS default input and output, resolved separately, so a Bluetooth output with a different default mic works. The bridge polls the system defaults every 500 ms; when they change during a call it closes and reopens audio on the new devices (`refresh_audio_routes`). There is no per-call device picker.
- Network: the engine knew only "is any interface up". `yv_handle_ip_change` existed in the bridge but nothing called it, so a switch between two live networks (Ethernet to Wi-Fi) was never noticed and the old transport was left to time out.
- Codecs: G.711 and G.722 only; Opus and echo cancellation are excluded by the build profile.

**Changed.**
- `yv_network_signature` fingerprints the usable addresses (ignores loopback, link-local and system-internal interfaces such as `awdl` and `utun`). The poll compares it each second; a new set that holds still for 2 s makes the engine call `handleIpChange`, which re-registers and moves live calls to the new address.
- A gap of 15 s or more between polls (measured on the wall clock, because the monotonic clock stops during sleep) is treated as a wake from sleep and gets the same recovery.
- `PjsipEngine::network_changed()` lets other code trigger the same recovery.

**Verified.**
- 7 new unit tests: settle time, flapping networks, going back before settling, offline then back on the same or another network, first reading as baseline, sleep gap, and a stable fingerprint on the real interfaces. The whole workspace passes with the native build.
- Live, on the PBX (staging extension 1006, tone call to `*9197`): after `network_changed()` in the middle of the call the registration came back in about 0.7 s, the call stayed connected, and the tone was still heard (level 30 before, 34 after). Also re-registers when idle.

```
YF_SIP_PASSWORD=... cargo run -p yeyofone-voip --example network_change_fixture -- sysinfos.co.uk 5061 1006
cargo test --workspace --locked --features native-voip
```

**Not verified.** The forced event was on the same network, not a real handover.
- A real Ethernet-to-Wi-Fi (or Wi-Fi to Wi-Fi) switch mid-call.
- Unplugging a headset mid-call, and Bluetooth connect and disconnect.
- Real sleep and wake.
- The iOS framework must be rebuilt before its next release (shared bridge, new function only).

**Decisions waiting on those results.** Add a per-call device picker only if the default-device follow turns out to fail with real headsets. Opus and echo cancellation only if a provider requires them; none does today.
