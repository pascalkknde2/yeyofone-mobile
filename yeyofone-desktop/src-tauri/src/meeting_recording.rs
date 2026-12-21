//! Saving a recording of a video meeting to the Downloads folder.
//!
//! The page records the meeting itself (a canvas plus the mixed audio) and sends the encoded
//! chunks here, so a long meeting never sits in memory. One recording at a time.

use std::{
    fs::{self, File, OpenOptions},
    io::Write,
    path::PathBuf,
    sync::Mutex,
};

use tauri::{
    ipc::{InvokeBody, Request},
    AppHandle, Manager,
};

static OPEN: Mutex<Option<(File, PathBuf)>> = Mutex::new(None);

/// Keep letters, digits, `-` and `_` only, so a name can never leave the recordings folder.
fn clean(text: &str) -> String {
    text.chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
        .take(60)
        .collect()
}

/// Create `Downloads/YeyoFone meetings/<name>.<ext>` and return its path.
#[tauri::command]
pub fn meeting_recording_open(app: AppHandle, name: String, ext: String) -> Result<String, String> {
    let (name, ext) = (clean(&name), clean(&ext));
    if name.is_empty() || !matches!(ext.as_str(), "mp4" | "webm") {
        return Err("Bad recording name".into());
    }
    let dir = app
        .path()
        .download_dir()
        .map_err(|_| "No Downloads folder".to_string())?
        .join("YeyoFone meetings");
    fs::create_dir_all(&dir).map_err(|_| "Couldn't create the recordings folder".to_string())?;
    let path = dir.join(format!("{name}.{ext}"));
    let file = OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(&path)
        .map_err(|_| "Couldn't create the recording file".to_string())?;
    let mut open = OPEN.lock().map_err(|_| "Recording state is locked".to_string())?;
    *open = Some((file, path.clone()));
    Ok(path.to_string_lossy().into_owned())
}

/// Append one chunk, sent as the raw request body.
#[tauri::command]
pub fn meeting_recording_chunk(request: Request<'_>) -> Result<(), String> {
    let InvokeBody::Raw(bytes) = request.body() else {
        return Err("Expected raw recording bytes".into());
    };
    let mut open = OPEN.lock().map_err(|_| "Recording state is locked".to_string())?;
    let (file, _) = open.as_mut().ok_or("No recording is open")?;
    file.write_all(bytes)
        .map_err(|_| "Couldn't write the recording".to_string())
}

/// Finish the file and return where it was saved (empty when none was open).
#[tauri::command]
pub fn meeting_recording_close() -> Result<String, String> {
    let mut open = OPEN.lock().map_err(|_| "Recording state is locked".to_string())?;
    let Some((mut file, path)) = open.take() else {
        return Ok(String::new());
    };
    file.flush()
        .map_err(|_| "Couldn't finish the recording".to_string())?;
    Ok(path.to_string_lossy().into_owned())
}
