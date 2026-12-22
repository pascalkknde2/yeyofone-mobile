# Desktop screen share (macOS)

Why Share did nothing: the macOS web view (wry 0.57 / WKWebView) has no `getDisplayMedia`
support (wry's UI delegate only handles camera/microphone capture permission), so
`setScreenShareEnabled(true)` could not produce a stream.

Fix: on Tauri + macOS the page captures natively. Rust (`src-tauri/src/screen_share.rs`, CoreGraphics
`CGDisplay::main().image()`, ~5 fps, downscaled to 1600 px) returns RGBA frames over IPC;
`frontend/src/nativeShare.ts` draws them on a canvas and `Meetings.tsx` publishes
`canvas.captureStream()` as the ScreenShare track. Needs the Screen Recording permission
(`CGRequestScreenCaptureAccess`, `NSScreenCaptureUsageDescription`); a denied permission or failed
frame shows "Couldn't share your screen."

Limits: main display only, no system audio, ~5 fps polling (ScreenCaptureKit would be the
upgrade). Verified Mac to Samsung on 2026-12-21 (#249); iPhone and Windows viewers not tried; macOS needs an app restart after the
permission is first granted.
