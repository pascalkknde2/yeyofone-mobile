# PJSIP iOS native build

The iOS app calls PJSIP through the same C bridge as the desktop app (`yeyofone-desktop/native/bridge.h` and `bridge.cpp`). `tools/build-pjsip-ios.sh` compiles PJSIP and that bridge for iPhone and the iOS Simulator and packages them as `Yeyofone/Frameworks/YeyofoneVoIP.xcframework`. The framework is committed so the project builds right after cloning; rebuild it only when PJSIP, the bridge or the build profile changes, and update this file in the same change. After a bridge-only change, `tools/build-pjsip-ios.sh --bridge-only` recompiles the bridge against the existing PJSIP build in `build/native`.

## Pinned inputs

- PJPROJECT 2.17, archive `https://codeload.github.com/pjsip/pjproject/tar.gz/refs/tags/2.17`
- Archive SHA-256: `065fe06c06788d97c35f563796d59f00ce52fe9558a52d7b490a042a966facce` (the same archive as `yeyofone-desktop/native/sources.lock.json`)
- Bridge: `bridge.cpp` SHA-256 `bf6c31304cd24866a0fceebc86440c19f55cb074ebb0564151e95c6a697295f4`, `bridge.h` SHA-256 `49d6a14aed28246520ff8265e0be3e6f2e7b8350c05da8376d28309f1931e73c`
- Toolchain: Xcode 26.4.1, iOS SDK 26.4, minimum iOS 17.0
- Built: 3 December 2026 on macOS (Intel)

The script verifies the archive checksum before building. It reuses the desktop's cached archive when present, and otherwise downloads it.

## Build profile

`./configure-iphone` with:

- **Enabled:** Apple Network.framework TLS with system trust, G.711 (PCMA/PCMU), G.722, SRTP (bundled libsrtp), libresample, and the CoreAudio sound backend. That backend uses Apple's voice-processing audio unit, which has its own echo canceller, so Speex AEC is off.
- **Disabled:** video, Opus, iLBC, GSM, Speex, G.722.1, AMR, SILK, BCG729, Lyra, UPnP and libuuid.
- **`config_site.h`:** `PJ_CONFIG_IPHONE`, `PJMEDIA_HAS_VIDEO 0`, `PJSUA_MAX_ACC 32`, and an empty `PJ_TODO`.

The script builds three slices: `ios-arm64` (devices), plus `x86_64` and `arm64` simulators, which are merged with `lipo`. For each slice, the bridge is compiled with PJSIP's own `PJ_CXXFLAGS` from `build.mak`. It is then merged with every library in `PJ_LIBXX_FILES` into one `libyeyofone-voip.a`. The script stops if that list doesn't include `pjsua2`.

The app links `-lc++` and the AudioToolbox, AVFoundation, CFNetwork, CoreAudio, Network and Security frameworks; see `OTHER_LDFLAGS` in the project.

## Artifact checksums

| Slice | Size | SHA-256 |
| --- | --- | --- |
| `ios-arm64/libyeyofone-voip.a` | 13278232 bytes | `d33148248fe1edf7bd7bc16676ae549506ca5ba0f45e3f1f7780ba9e6b44c188` |
| `ios-arm64_x86_64-simulator/libyeyofone-voip.a` | 26027512 bytes | `c2f581c3c8ba7009f9b00fae1e1948ca9f91bd4bab0a36a057e307a0b5c27bc2` |

## Account routing and NAT

An empty registrar uses the SIP domain and account port. An override sets the REGISTER request URI. The outbound proxy is a loose route for registration and calls. Both use the selected account transport. The account expiry is the interval requested from the registrar.

ICE accepts a STUN server, an authenticated TURN/UDP relay, or both. STUN and TURN addresses use a hostname or bracketed IPv6 address with an optional port. PJSUA has one STUN discovery server per running endpoint. Enabled accounts that request STUN must share that address; the app reports a conflict when adding another. TURN credentials are per account, server and username and reside in Keychain. A saved account from an earlier build with a TURN server needs its TURN password entered once.

## Verified

On 9 October 2026, an iPhone 13 Pro Max (iOS 26.6.2) ran `YeyofoneUITests/LiveSipTests` against the sysinfos.co.uk FreeSWITCH PBX over UDP, as extension 1005:

- `testRegistersAndCallsOwnExtension`: registration, a call to the device's own extension (answered by the PBX), mute, hold and resume, then hang-up and the call-ended screen.
- `testCallsLivePeer` (1002): an outgoing call answered by a person, kept connected for 10 seconds, then hung up.
- `testAnswersIncomingCall` (1001): an incoming call answered by the app, kept connected for 10 seconds, then hung up.

The tests check what the screens show, not the audio itself. After the media fix below, a person on 1002 confirmed two-way audio on the outgoing call.

### Media policy

The bridge uses the same account settings as Android, which were verified against this FreeSWITCH server:

- `sipOutboundUse = 0`: no RFC 5626 `;ob` tag. With it, FreeSWITCH sent no RTP on calls bridged to another phone, so both sides heard silence.
- `sdpNatRewriteUse = 1`: the SDP advertises the public address learned from REGISTER, not the device's private Wi-Fi address.
- TLS accounts validate the certificate chain against iOS trust anchors and verify the SIP server identity. New TLS configurations default to required SRTP. This policy uses mandatory SDES-SRTP over TLS signaling. Disabling it explicitly permits plain RTP.
- UDP and TCP accounts use plain RTP. The native API rejects a required-SRTP policy on either transport.

The debug-only `-YFEngineLog` launch argument writes PJSIP's log (level 4, without SIP messages or level-5 SRTP key diagnostics) to the app's `Documents/pjsip.log`. To copy it off a device:

```sh
xcrun devicectl device copy from --device <device> --domain-type appDataContainer \
  --domain-identifier com.yeyofone.app.Yeyofone --source Documents/pjsip.log --destination pjsip.log
```

The iOS Simulator (iPhone 17 Pro, iOS 26.4.1, Intel Mac) registers, but calls fail when the audio starts. PJSIP reports status 506637, which is CoreAudio OSStatus −66637, a voice-processing audio unit error. Test calls on a device.

### CallKit

Incoming calls are reported to CallKit, which rings and shows the system call UI. The bridge's own ringtone is off on devices (`yv_set_ringtone`). CallKit owns audio session activation. The bridge's sound device can't open before that, so `provider(_:didActivate:)` reopens it through `yv_audio_device`. The app must declare the `voip` background mode, or CallKit resets the provider as soon as it's created, and every reported call is then ended. On 9 October 2026, an incoming call from 1001 rang through CallKit on the iPhone, was answered, and had two-way audio.

### Ringback

While an outgoing call is ringing (`EARLY`), the bridge plays a local UK ringback tone: 400 + 450 Hz, 0.4 s on, 0.2 s off, 0.4 s on, 2 s off. It goes to the playback device. The tone stops when the far end sends early media (183 with SDP), or when the call is answered, cancelled or ends. Verified on the iPhone calling 1002, including hanging up while it rang.

### Running the live tests

The account comes from environment variables, so no credentials are stored in the repository:

```sh
TEST_RUNNER_YF_SIP_USER=<extension> TEST_RUNNER_YF_SIP_DOMAIN=<pbx host> TEST_RUNNER_YF_SIP_PASSWORD=<password> \
TEST_RUNNER_YF_LIVE_PEER=<extension that answers or calls> \
xcodebuild test -project Yeyofone.xcodeproj -scheme Yeyofone -destination 'platform=iOS,id=<device>' \
  -allowProvisioningUpdates DEVELOPMENT_TEAM=<team> -parallel-testing-enabled NO \
  -only-testing:YeyofoneUITests/LiveSipTests/<test>
```

Each test launches the app with `-YFResetData`, which in debug builds deletes saved accounts, passwords, contacts and history. Keep the device unlocked while a test runs.

## Not yet supported

- **Call waiting:** implemented in the iOS app and CallKit integration. The active call is held while the waiting call is accepted; Hold & Accept, End & Accept, swap, and ending the held call are supported. The physical-device UI test is available as `VoiceMatrixDeviceTests/testCallWaiting`.
- **Incoming calls while the app is suspended:** these need PushKit VoIP push, which requires a paid Apple Developer Program membership. CallKit already handles every call the app receives while it's running.

## Licence gate

PJPROJECT is dual-licensed under the GPL or a commercial licence. GPL terms are generally treated as incompatible with App Store distribution, so publishing the iOS app needs the commercial PJSIP licence, or another decision documented by the product owner. This is a release blocker, as it is for Android.
