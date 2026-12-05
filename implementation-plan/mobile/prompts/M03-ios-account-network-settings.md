# M03 iOS advanced account settings and NAT traversal

**Scope** — iOS + shared bridge. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#voice-mvp-gaps) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Trace each saved registrar, proxy, expiry and NAT field through Swift and the C ABI. Wire field validation, native mapping and failure reporting together.

## Finding and acceptance criteria

The editor saves registrar, outbound proxy, registration expiry, STUN, TURN and ICE fields. `addToEngine` passes identity, host, password, port and transport. The saved overrides do not reach that native account configuration. Map supported fields through the C ABI and rebuild both framework slices. Mark unsupported fields unavailable meanwhile. Verify the chosen registrar, proxy and expiry at the PBX and two-way audio on a network requiring a relay.

## Source entry points

- [AccountScreens.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/AccountScreens.swift)
- [AppStore.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Model/AppStore.swift)
- [SipEngine.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Engine/SipEngine.swift)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update M03 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

On 3 December 2026 the iOS Simulator reloaded a saved account and its Keychain TURN credential after relaunch. A local SIP proxy forwarded REGISTER to the independently configured registrar, which observed the requested 723-second expiry.

The ICE-lite test peer discarded direct traffic from two sources and accepted only authenticated TURN allocations. It received 510 RTP packets and sent 408 through the relay. The app recorded the peer's 400 Hz tone in every full second of a 10.04-second WAV, including after the ICE re-INVITE replaced the audio stream. This exercise used a local relay on Simulator. Carrier-network and physical-device audio remain release checks.

Swift validation tests cover the account inputs. The shared native bridge contract checks the effective PJSIP settings, including rejection of incompatible STUN servers and TURN without ICE. Enabled accounts share one endpoint-wide STUN server. The editor reports a conflict when accounts request different servers.
