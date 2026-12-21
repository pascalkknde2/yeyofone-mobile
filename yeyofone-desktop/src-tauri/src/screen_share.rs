//! Native screen capture for video meetings on macOS.
//!
//! The macOS web view (WKWebView) does not implement `getDisplayMedia`, so the page cannot
//! capture the screen itself. Instead the page asks for frames here, draws them on a canvas and
//! publishes `canvas.captureStream()` to the meeting. Other platforms keep using the browser API.

use tauri::ipc::Response;

/// Longest side of a captured frame, in pixels. Keeps each frame small enough for the bridge.
#[cfg(target_os = "macos")]
const MAX_SIDE: usize = 1600;

/// Ask for (or check) the macOS Screen Recording permission. `prompt` shows the system dialog
/// the first time; afterwards the user has to enable it in System Settings.
#[tauri::command]
pub fn screen_capture_access(prompt: bool) -> bool {
    #[cfg(target_os = "macos")]
    {
        let access = core_graphics::access::ScreenCaptureAccess;
        access.preflight() || (prompt && access.request())
    }
    #[cfg(not(target_os = "macos"))]
    {
        let _ = prompt;
        false
    }
}

/// One frame of the main display: 8 bytes (width, height as little-endian u32) then RGBA pixels.
#[tauri::command]
pub fn screen_capture_frame() -> Result<Response, String> {
    #[cfg(target_os = "macos")]
    {
        if !core_graphics::access::ScreenCaptureAccess.preflight() {
            return Err("Screen recording is not allowed".into());
        }
        let image = core_graphics::display::CGDisplay::main()
            .image()
            .ok_or("No screen image")?;
        let (w, h) = (image.width(), image.height());
        let stride = image.bytes_per_row();
        if w == 0 || h == 0 || image.bits_per_pixel() != 32 {
            return Err("Unsupported screen format".into());
        }
        let data = image.data();
        let src = data.bytes();
        let step = w.max(h).div_ceil(MAX_SIDE).max(1);
        let (ow, oh) = (w / step, h / step);
        let mut out = Vec::with_capacity(8 + ow * oh * 4);
        out.extend_from_slice(&(ow as u32).to_le_bytes());
        out.extend_from_slice(&(oh as u32).to_le_bytes());
        for y in 0..oh {
            let row = y * step * stride;
            for x in 0..ow {
                let i = row + x * step * 4;
                let Some(px) = src.get(i..i + 4) else {
                    return Err("Short screen buffer".into());
                };
                // The display is BGRA; the canvas wants RGBA.
                out.extend_from_slice(&[px[2], px[1], px[0], 255]);
            }
        }
        Ok(Response::new(out))
    }
    #[cfg(not(target_os = "macos"))]
    {
        Err("Screen capture is only available on macOS".into())
    }
}
