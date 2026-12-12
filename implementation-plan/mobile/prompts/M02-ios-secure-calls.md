# M02 iOS TLS and required SRTP

**Scope** — iOS + shared bridge. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#voice-mvp-gaps) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Start with the native build flags and account ABI. Add verified TLS and required SRTP, then expose only policies the running engine supports.

## Finding and acceptance criteria

The editor refuses to save TLS accounts. Engine setup independently rejects them. The build disables SSL. SRTP is compiled in, but the editor ties required SRTP to TLS and the account bridge receives no SRTP policy. Android’s native profile includes TLS and SRTP. Build device and simulator TLS support with server identity verification. Pass the required-media policy through the bridge. Verify trusted registration and encrypted audio, then verify rejection for an untrusted certificate and a peer offering clear media only.

## Source entry points

- [AccountScreens.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/AccountScreens.swift)
- [pjsip-build.md](../../../yeyofone-ios/docs/pjsip-build.md)
- [SOURCE.md](../../../yeyofone-android/core/voip-pjsip/third_party/pjproject/SOURCE.md)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update M02 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

Completed 3 December 2026. iOS now uses Apple TLS for SIP registration and authenticated calls. Selecting TLS in the account editor defaults to required SDES-SRTP. The account ABI retains its existing desktop entry point and adds an explicit media-policy entry point. iOS debug logging is capped below PJSIP’s SRTP key-dump level.

| Check | Observed result |
|---|---|
| Native framework and app | Rebuilt all three PJSIP architectures from the pinned archive. Xcode linked the iOS device app with signing disabled and the simulator integration harness. [Build profile and checksums](../../../yeyofone-ios/docs/pjsip-build.md) |
| TLS registration | On a disposable iOS 17 simulator, installed a temporary CA and registered over TLS to a loopback SIP server with the matching certificate. Separate listeners with an unknown CA and a trusted certificate for the wrong hostname both produced failed registration and received no SIP request. |
| Required SRTP | The secure offer specified RTP/SAVP and SDES. The peer verified the authentication tags of 203 outgoing PCMU packets. The remote-only recording contained the fixture’s 400 Hz tone for 4.02 seconds, confirming that iOS decrypted the incoming media. |
| Clear-media peer | A second SIP peer answered with RTP/AVP only. The client terminated the dialog, and PJSIP reported no active media stream after negotiation. |
| Regression checks | The [Swift destination tests](../../../yeyofone-ios/tests/SipDestinationTests.swift) passed for TLS and existing transports. The desktop native bridge contract passed, including required-SRTP rejection on UDP and TCP. |

These calls used test credentials and a local peer. Physical iPhone audio routing and production provider interoperability remain separate release checks.
