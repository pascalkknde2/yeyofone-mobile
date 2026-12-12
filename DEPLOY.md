# Deploying YeyoFone (iOS, Android, Desktop)

Run all paths from the repo root unless a step says otherwise.

| Platform | Folder | Verified |
|---|---|---|
| iOS (physical iPhone) | `yeyofone-ios/Yeyofone` | Build and install ran on 2026-10-29. Launch needs the profile trusted on the phone. |
| Android | `yeyofone-android` | Commands assembled from the Gradle config and docs. **Not run in this session.** |
| Desktop (macOS, Tauri) | `yeyofone-desktop` | Commands taken from the README and CI workflow. **Not run in this session.** |

---

## iOS: iPhone 13 Pro Max (free Personal Team)

| Item | Value |
|---|---|
| devicectl identifier | `9070096B-49A5-5F3A-8B98-84EE7C2C382A` |
| Team (free Personal Team) | `RQ34DN7RBY` (Apple ID pascalkknde@outlook.com) |
| Bundle ID | `com.yeyofone.app.Yeyofone` |
| Scheme | `Yeyofone` |

The team ID is passed on the command line and is never saved in `project.pbxproj`.

### 1. Check the device is connected
```bash
xcrun devicectl list devices
```
The phone should show `connected`. The "No provider was found" warning above the table is harmless.

### 2. Build and sign
```bash
cd yeyofone-ios/Yeyofone

xcodebuild -project Yeyofone.xcodeproj \
  -scheme Yeyofone \
  -configuration Debug \
  -destination 'platform=iOS,id=9070096B-49A5-5F3A-8B98-84EE7C2C382A' \
  -derivedDataPath ./build \
  -allowProvisioningUpdates \
  DEVELOPMENT_TEAM=RQ34DN7RBY \
  build
```
Expect `** BUILD SUCCEEDED **`. Output: `./build/Build/Products/Debug-iphoneos/Yeyofone.app`. Add `build/` to `.gitignore` if it isn't ignored.

### 3. Install and launch
```bash
APP=./build/Build/Products/Debug-iphoneos/Yeyofone.app
D=9070096B-49A5-5F3A-8B98-84EE7C2C382A
BID=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' $APP/Info.plist)

xcrun devicectl device install app --device $D $APP
xcrun devicectl device process launch --device $D --terminate-existing $BID
```

### iOS troubleshooting
- **Launch fails with "invalid code signature, inadequate entitlements or its profile has not been explicitly trusted"**: on the phone, go to Settings → General → VPN & Device Management → *Apple Development: pascalkknde@outlook.com* → Trust. Then re-run only the `process launch` command.
- **"login details were rejected"**: the Xcode sign-in expired. Sign in again under Xcode → Settings → Accounts.
- **App stops opening after about 7 days**: free-team installs expire. Re-run steps 2 and 3.
- **Phone not `connected`**: unlock it, reconnect the cable, and check Developer Mode (Settings → Privacy & Security).
- **Not available on the free team**: App Store, TestFlight and VoIP push (PushKit). See IOS-PUSH-01..06 in `PRODUCTION-TODO-PLAN.md`.

---

## Android: `com.yeyofone.app`

Gradle project in `yeyofone-android` (`compileSdk 36`, `minSdk 26`, JVM 17). `adb` is not on `PATH` on this Mac; it lives in the SDK:

```bash
export PATH="$HOME/Library/Android/sdk/platform-tools:$HOME/Library/Android/sdk/emulator:$PATH"
```

### 1. Pick a target
```bash
adb devices                      # physical phone (USB debugging on) or running emulator
emulator -list-avds              # the project's usual AVD is Pixel_4_XL_API_34
emulator -avd Pixel_4_XL_API_34  # start it (runs in the foreground; use a second terminal)
```

### 2. Debug build, install and launch
```bash
cd yeyofone-android

./gradlew :app:installDebug
adb shell am start -n com.yeyofone.app/.MainActivity
```
With several devices attached, pass `-s <serial>` to `adb` and set `ANDROID_SERIAL=<serial>` for Gradle.

To build the APK without installing it, run `./gradlew :app:assembleDebug`. The APK lands in `app/build/outputs/apk/debug/`. Install it with `adb install -r <apk>`.

### 3. Release bundle for Google Play
Release builds use R8 shrinking. They are signed only if **all four** environment variables are set (set none to build unsigned; setting only some fails the build):
```bash
export YEYOFONE_UPLOAD_STORE_FILE=app/yeyofone-upload.jks
export YEYOFONE_UPLOAD_STORE_PASSWORD=...
export YEYOFONE_UPLOAD_KEY_ALIAS=...
export YEYOFONE_UPLOAD_KEY_PASSWORD=...

./gradlew :app:bundleRelease
```
Output: `app/build/outputs/bundle/release/app-release.aab`. Upload it in Play Console (Test and release → Testing). See `yeyofone-android/docs/play-store-testing.md` for the internal and closed-test steps. Keep the keystore and its passwords private; the keystore is git-ignored.
### Android troubleshooting
- **`adb: command not found`**: run the `export PATH=...` line above.
- **Emulator ANR dialogs while driving it with `adb shell input`**: pace input 1–2 s apart and tap "Wait", not "Close app".
- **Emulator test account**: extension 1005 on the emulator. 1000 and 1001 are live human callers, so don't test calls to them casually.

---

## Desktop: macOS (Tauri 2 + native PJSUA2)

Requires Bun 1.4.2, the Rust toolchain pinned in `rust-toolchain.toml`, and the Tauri platform prerequisites. Only the macOS `.app` has been verified; Linux and Windows are not.

### Run in development
```bash
cd yeyofone-desktop
(cd frontend && bun install --frozen-lockfile)
bun run tauri dev
```
Add `--features native-voip` for real SIP and calling. Build the native PJSIP/OpenSSL artifacts first:
```bash
python3 scripts/build-native.py --arch arm64     # use x86_64 on an Intel Mac
bun run tauri dev --features native-voip
```
(The CI workflow also passes `--cmake` pointing at a venv with `cmake==4.1.2`; see `docs/pjsip-build.md`.) This is an Intel Mac per the notes, so use `--arch x86_64`.

Browser-only preview with no native IPC: `bun run --cwd frontend dev`, then open http://127.0.0.1:5173.

### Verify
```bash
bun run --cwd frontend build
cargo fmt --all --check
cargo test --workspace --locked
cargo clippy --workspace --all-targets --locked -- -D warnings
```

### Package a local DMG
```bash
bun run tauri build --features native-voip --bundles app,dmg
```
Output: `target/release/bundle/dmg/*.dmg` and the `.app` under `target/release/bundle/macos/`.

### Release via GitHub Actions
`.github/workflows/desktop-macos-release.yml` builds arm64 and x64 DMGs. Trigger it by pushing a tag:
```bash
git tag desktop-v0.1.0
git push origin desktop-v0.1.0
```
or run it manually from the Actions tab (workflow_dispatch). With no Apple signing secrets set it ad-hoc signs (`-`), so macOS Gatekeeper will warn on first open. Developer ID signing and notarization need a paid Apple account plus the `APPLE_*` secrets.

---

## Related
- iOS PushKit background calls and App Store distribution wait for a paid Apple account (`PRODUCTION-TODO-PLAN.md`).
- Android Play rollout: `yeyofone-android/docs/play-store-testing.md`.
- Desktop details: `yeyofone-desktop/README.md`, `docs/pjsip-build.md`.
