# Build the desktop app on Windows

Paste the prompt below into Claude Code on the Windows machine.

This should give the same screens as the Mac, but probably not working calls: Windows credential
storage is not implemented and the calling engine has never been built there. Step 7 covers that.

```text
Build the current YeyoFone desktop app (Tauri 2 + React, folder yeyofone-desktop/) on this Windows machine.
The build I have now still shows the OLD UI. Find out why, then produce the current version.

Repository: git@github.com:pascalkknde2/yeyofone-mobile.git, branch main.

1. Diagnose before changing anything:
   - Which folder was the old build made from? Show its git status, branch and last commit.
     If there are local changes, show them to me and ask before touching them.
   - Is an older YeyoFone installed or running (also in the system tray)? Where is its exe?

2. Get the current code: git fetch, then update main with a fast-forward only.
   The last commit must be 19e8b7c or newer. If there is no usable clone, clone into a new folder.

3. Check prerequisites and tell me what is missing before installing anything:
   Bun 1.4.2, Rust 1.98.1 (MSVC toolchain), Visual Studio C++ Build Tools, WebView2 Runtime.

4. Build from clean:
   - In yeyofone-desktop/frontend: bun install --frozen-lockfile (a new dependency, the Inter
     font, was added), delete frontend/dist, then bun test and bun run build.
   - src-tauri/icons has no icon.ico, which Windows builds need. Generate one from
     icons/icon.png into a temporary folder and copy only icon.ico into src-tauri/icons.
   - tauri.conf.json lists only dmg and app bundle targets, so from yeyofone-desktop run:
     bun run tauri build --bundles nsis
   - Build WITHOUT --features native-voip for this step.

5. Quit any old YeyoFone (including the tray icon), ask me before uninstalling it, then install
   the new one and launch it. Tell me the installer path and the exe you launched.

6. Confirm it is the new UI with a screenshot, or ask me to check:
   - the logo is at the far left of the top bar, lined up with the sidebar icons
   - text uses the Inter font
   - the language menu rows are inset with rounded highlights
   - dropdowns and checkboxes are custom drawn, not Windows native
   - Call history shows sentences like "You ended the call.", not "local_hangup"

7. Calling: the README says Windows credential storage is unavailable, the native VoIP build
   has never been verified on Windows, and keyring is only configured for macOS and Linux.
   So this UI build may not be able to save SIP accounts or make calls. After the UI is confirmed,
   investigate what it would take (Windows Credential Manager via the keyring crate, and
   scripts/build-native.py for VC-WIN64A) and give me a plan. Do not implement it, commit or
   push without asking me.

Report what caused the old UI, what you changed, and anything that failed, with the error output.
```
