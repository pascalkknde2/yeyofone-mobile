# NexaCore SDK in the Android app

PJSIP is the default SIP stack. NexaCore is compiled in only when a build asks for it; a build without the flag has no NexaCore
module, no NexaCore AAR and no `libnexacore_android_jni.so`.

## Building with NexaCore

```
# 1. Build the SDK AAR from the engine repo at the pinned commit (JDK 17, NDK 27.0.12077973, CMake 3.31.6):
cd <nexa-core-voip-engine>/platforms/android && ./gradlew :nexacore:assembleRelease
# 2. Build the app against it:
cd yeyofone-android && ./gradlew :app:assembleDebug -PvoipBackend=nexacore \
    -PnexacoreAar=<nexa-core-voip-engine>/platforms/android/nexacore/build/outputs/aar/nexacore-release.aar
```

`settings.gradle.kts` then:

- requires `-PnexacoreAar`, a file named `nexacore-release.aar`;
- computes its SHA-256 and refuses the build unless it is listed in `nexacore/nexacore-aar.sha256`;
- adds the AAR's directory as a flat-dir repository and includes `:core:voip-nexacore-android`.

`app/build.gradle.kts` adds that module and compiles `src/backendNexacore` instead of `src/backendPjsip`, so `NexaCoreBackend`
returns a factory for `AndroidNexaCorePort`. The runtime still picks PJSIP unless `BuildConfig.VOIP_BACKEND` (set by the same flag)
or the remote value asks for NexaCore (`VoipBackendSelection`).

No binary is committed. The pin file is the only coupling: update it together with the engine commit it came from. The engine
publishes the hash of its CI-built release AAR in `platforms/SDK-CHECKSUMS.sha256`
(`android/nexacore/build/outputs/aar/nexacore-release.aar`); a local build of the same commit is **not** byte-identical to it
(timestamps, paths in debug info), so a locally built AAR is accepted only when its hash is in the untracked, git-ignored
`nexacore/nexacore-aar.local.sha256` (same format; the developer vouches for the build), otherwise the app consumes the CI artifact. Making the AAR reproducible, or publishing it to a Maven repository with a POM, is an engine-side
decision; with a Maven repository the flat-dir and the repeated SDK dependencies in `core/voip-nexacore-android/build.gradle.kts`
go away.

Kotlin: the SDK AAR is compiled with Kotlin 2.4 (class metadata 2.4.0) and this project with Kotlin 2.2, which reads metadata
up to 2.3. Only `:core:voip-nexacore-android` sees SDK classes (the AAR is an `implementation` dependency there), and that module
compiles with `-Xskip-metadata-version-check` as a stopgap. The real fix is either the engine pinning `apiVersion`/`languageVersion`
for its published AAR, or this project moving to Kotlin 2.4.

## What the port does

`AndroidNexaCorePort` (module `:core:voip-nexacore-android`) forwards `NexaCorePort` to one `com.nexacore.Engine`:

- SDK enums map to the adapter's by **name** (an unknown name becomes UNKNOWN/OTHER/UNRECOGNISED, never a neighbour); event kinds
  and capability bits, which the SDK exposes only as integers, map from the `nc_control.h`/`nc_engine.h` constants.
- `NexaCoreException(status)` becomes `NexaCoreStatusException(status)`; a wait that times out is "not completed yet".
- Account state comes from `Engine.snapshot()`.
- Creating the Engine loads the JNI library inside `NexaCoreEngine.start`; a missing library is a `LinkageError` there and the
  engine reports `NATIVE_LIBRARY_UNAVAILABLE` instead of crashing.
- Call audio: the SDK needs the host to pump PCM. A call that a snapshot shows CONNECTED gets an `AndroidAudioSession`
  (needs `RECORD_AUDIO`; without it the call is signalled but silent and the failure goes to `audioFailure`), closed on
  terminating/ended/hangup/release/stop. Audio routing (speaker, Bluetooth) is still the app's `AudioRouteManager`; not verified with NexaCore.

## Network changes

With recovery on (the `NexaCoreEngine` default), `AndroidNexaCorePort.start()` starts the SDK's `com.nexacore.AndroidNetworkObserver`
on the engine it owns, and `stop()`/`close()` close it. The observer follows the default network and its addresses, so a Wi-Fi to
cellular handover (not only going offline) reaches the engine's recovery policy through `observeNetwork`, with generation and sequence
numbers that rise and are sent in order. The app's online/offline `AndroidNetworkStatus` is not used for this. An engine without the
recovery capability makes `configureRecovery` fail (ignored by the adapter) and no observer is started. Needs API 24; the app's
minSdk is 26. The observer is covered by the instrumented smoke only (a network flap while it runs); that the engine reacts to a real
handover during a call is not verified.

## TURN password: not wired, explicitly rejected

The account model stores a TURN server and user name but no TURN password (PJSIP's backend does not set one either). The NexaCore
mapper therefore rejects an account with a TURN server unless `NexaCoreAccountInputs.turnPassword` returns one, with
`InvalidConfiguration("TURN credentials are unavailable")`. Adding it needs, outside this adapter:

1. a password field in the account form (`MainActivity` account editor), never pre-filled in plain text;
2. storage in the Keystore-backed `AndroidKeystoreSecretStore` under a second key per account (for example `turn:<accountId>`),
   written and deleted with the account in `RoomAccountRepository` (save, delete, import);
3. a reader that `YeyoFoneApplication` passes as `NexaCoreAccountInputs(turnPassword = ...)` in `NexaCoreOptions`, and the same value
   for PJSIP's `AuthCredInfo` of the TURN config if PJSIP should get it too.
