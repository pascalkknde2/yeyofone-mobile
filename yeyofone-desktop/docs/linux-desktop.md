# YeyoFone Desktop for Linux

Linux is a target of the shared Tauri desktop app. The initial target is Linux x86_64 with the native PJSIP calling engine and a Debian package. This is a build recipe, not a claim that Linux runtime behavior or a release package has been verified.

## Host requirements

Use a native x86_64 Linux build host. Install the Tauri Linux development dependencies for your distribution, including GTK/WebKitGTK 4.1, ALSA development headers, a C/C++ toolchain, Perl, Python 3.12+, and CMake 4.1.2. The user session also needs a Secret Service implementation available over D-Bus (for example, GNOME Keyring or a compatible service); YeyoFone does not store credentials in plaintext if the service is unavailable.

The upstream Tauri prerequisite list is at <https://v2.tauri.app/start/prerequisites/>. On Debian/Ubuntu, the core packages include `libwebkit2gtk-4.1-dev`, `build-essential`, `curl`, `wget`, `file`, `libxdo-dev`, `libssl-dev`, `librsvg2-dev`, `libayatana-appindicator3-dev`, and `libasound2-dev`. The speech-to-text crate also needs `libclang-dev` (found 2026-12-18: without it the build stops in `whisper-rs-sys`), and Python 3.12 (Ubuntu 22.04 needs the deadsnakes repository).

## Build

From `yeyofone-desktop` on the Linux host:

```sh
cd frontend
bun install --frozen-lockfile
cd ..

python3 -m venv .native-tools
.native-tools/bin/pip install cmake==4.1.2
python3 scripts/build-native.py --cmake "$PWD/.native-tools/bin/cmake" --arch x86_64

PATH="$PWD/.native-tools/bin:$PATH" bun run tauri build --features native-voip --bundles deb
```

The Debian package should be written under `target/release/bundle/deb/`. Tauri's Linux bundle dependencies must be installed on the build host. For wider glibc compatibility, build on the oldest supported Debian/Ubuntu base image or use a Linux CI image pinned to that baseline.

## Release gates

- Resolve PJSIP distribution licensing before publishing a binary with native calling enabled. The native engine is statically linked; see [PJSIP build notes](pjsip-build.md).
- Build and inspect the `.deb` on Linux; verify package dependencies, desktop entry, icon, microphone/speaker access, Secret Service credential save/read/delete, registration, inbound/outbound calls, recordings and clean upgrade/uninstall.
- Check the final executable's dynamic dependencies on each supported distribution. ALSA and common Linux system libraries remain runtime dependencies.
- Run the native CTest and Rust checks on Linux CI, then perform real-device audio and SIP interoperability checks. macOS results do not establish Linux support.

Tauri can also generate AppImage, RPM, Snap and Flatpak bundles; each format needs its own packaging and runtime verification before being advertised.

## Verification log (2026-12-18, Ubuntu 22.04 x86-64 in a container)

- Built with the commands above on Ubuntu 22.04: native engine and its CTest passed (2 of 2), `YeyoFone_0.1.0_amd64.deb` (11.1 MiB) produced. The first build attempt failed until `libclang-dev` was installed. Cold build time was long: about 30 min for `bun install` on a slow network and 26 min for the Rust release build.
- The binary needs glibc 2.34 or newer (Ubuntu 22.04+, Debian 12+).
- The package carries the four licence texts, a desktop entry and four icon sizes.
- Clean install on plain Ubuntu 22.04 succeeded and `ldd` showed no missing libraries, but the package declared only WebKit and GTK; audio (`libasound`) and credentials (`libsecret`) arrived through WebKit's own dependencies. The deb now declares them (see `tauri.conf.json`); rebuilt and confirmed: `Depends` lists WebKit, GTK, `libasound2 | libasound2t64`, `libsecret-1-0` and a keyring provider, and the package has a description.
- The installed app started under a virtual display with a session D-Bus and stayed up for 20 s.
- The whole Rust workspace passes on Linux with `--features native-voip` (the same crates and counts as on macOS), run with a real gnome-keyring Secret Service on a session bus.
- Credential store: the real-keystore round-trip test (`actual_keychain_round_trip`, previously macOS only, now also Linux and still skipped by default) writes, reads and deletes a credential through the Secret Service and confirms the delete. With the keyring locked and no way to prompt, the write fails and nothing is stored. Run it with `cargo test -p yeyofone-platform -- --ignored actual_keychain_round_trip` inside a D-Bus session that has an unlocked Secret Service.
- Install, upgrade, remove, purge on clean Ubuntu 22.04: install and upgrade succeed, new files arrive, remove leaves no package files, and user data in the home directory is kept. The upgrade used the same package repacked as version 0.1.1 with one extra file, so it tests the package manager's upgrade path, not a real earlier release. `purge` after `remove` reports the package as already gone (there are no config files).
- Not verified: real microphone and speaker (needs a real desktop session), registration and calls from a Linux machine, the app's own save and read of an account in the running window, Debian 12 or other distributions, AppImage and RPM.
