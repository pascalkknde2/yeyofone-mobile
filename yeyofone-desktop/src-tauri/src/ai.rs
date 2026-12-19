//! AI call notes: local Whisper transcription of call recordings, notes written by the AI service
//! the user picks (Claude, ChatGPT, Gemini, DeepSeek, Mistral, OpenRouter, or Ollama on this
//! computer),
//! search over what was said, and insights across calls.
//!
//! Audio never leaves the computer: transcription runs on this Mac with whisper.cpp. Only the
//! text transcript is sent to the chosen service, and only when notes are generated; with Ollama
//! nothing leaves the computer at all. Each service's API key lives in the operating system's
//! secure credential store.

use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use std::{
    collections::{BTreeMap, VecDeque},
    io::{Read, Write},
    path::{Path, PathBuf},
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, Ordering},
    },
    time::Duration,
};
use tauri::Emitter;
use yeyofone_ai::providers::{self, Provider, Style};
#[cfg(feature = "whisper")]
use yeyofone_ai::wav;
use yeyofone_ai::{models, notes, transcript};
use yeyofone_platform::call_history::SqliteCallHistory;
use zeroize::Zeroizing;

type History = Arc<Mutex<SqliteCallHistory>>;
pub type AiState = Arc<Mutex<Ai>>;

#[cfg(not(test))]
const KEY_SERVICE: &str = "com.yeyofone.desktop.ai";
/// Tracks quieter than this are treated as silent and not transcribed.
#[cfg(feature = "whisper")]
const SILENT_RMS: f32 = 0.002;

#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Settings {
    /// The AI service that writes the notes (an id from `providers::PROVIDERS`).
    #[serde(default = "default_provider")]
    pub provider: String,
    /// The model to use at that service.
    pub model: String,
    /// The model last used at each of the other services, so switching back remembers it.
    #[serde(default)]
    pub provider_models: BTreeMap<String, String>,
    pub whisper_model: String,
    /// Start recording every connected call, so it can get notes.
    pub auto_record: bool,
    /// Make notes for new recordings automatically.
    pub auto_notes: bool,
}

fn default_provider() -> String {
    providers::DEFAULT_PROVIDER.into()
}

impl Settings {
    fn provider(&self) -> &'static Provider {
        providers::find(&self.provider).unwrap_or(&providers::PROVIDERS[0])
    }
}

impl Default for Settings {
    fn default() -> Self {
        Self {
            provider: default_provider(),
            provider_models: BTreeMap::new(),
            model: notes::DEFAULT_MODEL.into(),
            whisper_model: "base".into(),
            auto_record: false,
            auto_notes: true,
        }
    }
}

struct Download {
    model: &'static models::WhisperModel,
    received: Arc<std::sync::atomic::AtomicU64>,
    cancel: Arc<AtomicBool>,
    done: Arc<AtomicBool>,
    error: Arc<Mutex<Option<String>>>,
}

pub struct Ai {
    dir: PathBuf,
    settings: Settings,
    download: Option<Download>,
    queue: VecDeque<String>,
    busy: Option<String>,
    last_error: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ModelStatus {
    id: &'static str,
    label: &'static str,
    bytes: u64,
    installed: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct DownloadStatus {
    model: &'static str,
    received: u64,
    total: u64,
    error: Option<String>,
}

/// Where a service's key is kept. Claude's keeps the name it always had.
fn vault_account(provider: &Provider) -> String {
    if provider.id == providers::DEFAULT_PROVIDER {
        "anthropic-api-key".into()
    } else {
        format!("{}-api-key", provider.id)
    }
}

/// Tests never reach the real keychain: on a fresh test binary macOS waits for an approval
/// dialog, which hangs the run, and a developer's own keys would change the results.
#[cfg(test)]
fn vault_read(provider: &Provider) -> Result<Zeroizing<String>, String> {
    Err(format!(
        "Add your {} API key in Settings › AI.",
        provider.name
    ))
}

#[cfg(not(test))]
fn vault_read(provider: &Provider) -> Result<Zeroizing<String>, String> {
    #[cfg(any(target_os = "macos", target_os = "linux"))]
    {
        keyring::Entry::new(KEY_SERVICE, &vault_account(provider))
            .and_then(|entry| entry.get_password())
            .map(Zeroizing::new)
            .map_err(|_| format!("Add your {} API key in Settings › AI.", provider.name))
    }
    #[cfg(not(any(target_os = "macos", target_os = "linux")))]
    {
        let _ = provider;
        Err("Secure credential storage is unavailable on this platform.".into())
    }
}

#[cfg(test)]
fn vault_write(_provider: &Provider, _key: Option<&str>) -> Result<(), String> {
    Ok(())
}

#[cfg(not(test))]
fn vault_write(provider: &Provider, key: Option<&str>) -> Result<(), String> {
    #[cfg(any(target_os = "macos", target_os = "linux"))]
    {
        let entry = keyring::Entry::new(KEY_SERVICE, &vault_account(provider))
            .map_err(|_| "Secure credential store unavailable.".to_string())?;
        match key {
            Some(key) => entry
                .set_password(key)
                .map_err(|_| "Could not save the key securely.".into()),
            None => match entry.delete_credential() {
                Ok(()) | Err(keyring::Error::NoEntry) => Ok(()),
                Err(_) => Err("Could not remove the saved key.".into()),
            },
        }
    }
    #[cfg(not(any(target_os = "macos", target_os = "linux")))]
    {
        let _ = (provider, key);
        Err("Secure credential storage is unavailable on this platform.".into())
    }
}

/// Whether the service can be used: it has a key saved, or it needs none.
fn has_key(provider: &Provider) -> bool {
    !provider.needs_key() || vault_read(provider).is_ok()
}

fn valid_item(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= 96
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b':')
}

fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

impl Ai {
    pub fn open(dir: PathBuf) -> Self {
        let settings = std::fs::read(dir.join("ai-settings.json"))
            .ok()
            .and_then(|bytes| serde_json::from_slice::<Settings>(&bytes).ok())
            .filter(|s| {
                providers::find(&s.provider).is_some_and(|p| p.valid_model(&s.model))
                    && models::find(&s.whisper_model).is_some()
            })
            .unwrap_or_default();
        let _ = std::fs::create_dir_all(dir.join("ai-models"));
        Self {
            dir,
            settings,
            download: None,
            queue: VecDeque::new(),
            busy: None,
            last_error: None,
        }
    }

    fn model_path(&self, model: &models::WhisperModel) -> PathBuf {
        self.dir.join("ai-models").join(model.file)
    }

    fn installed(&self, model: &models::WhisperModel) -> bool {
        std::fs::metadata(self.model_path(model))
            .is_ok_and(|m| m.is_file() && m.len() == model.bytes)
    }

    fn save_settings(&self) -> Result<(), String> {
        let bytes =
            serde_json::to_vec_pretty(&self.settings).map_err(|_| "Could not save AI settings.")?;
        let temp = self.dir.join("ai-settings.json.partial");
        std::fs::write(&temp, bytes)
            .and_then(|_| std::fs::rename(&temp, self.dir.join("ai-settings.json")))
            .map_err(|_| "Could not save AI settings.".into())
    }

    /// Whether automatic notes can run: a key, a speech model and this build's transcription.
    fn ready(&self) -> bool {
        cfg!(feature = "whisper")
            && models::find(&self.settings.whisper_model).is_some_and(|m| self.installed(m))
            && has_key(self.settings.provider())
    }

    fn status(&mut self) -> Value {
        if self
            .download
            .as_ref()
            .is_some_and(|d| d.done.load(Ordering::Relaxed))
        {
            let error = self
                .download
                .as_ref()
                .and_then(|d| d.error.lock().ok()?.clone());
            if error.is_none() {
                self.download = None;
            }
        }
        let models: Vec<ModelStatus> = models::MODELS
            .iter()
            .map(|m| ModelStatus {
                id: m.id,
                label: m.label,
                bytes: m.bytes,
                installed: self.installed(m),
            })
            .collect();
        let download = self.download.as_ref().map(|d| DownloadStatus {
            model: d.model.id,
            received: d.received.load(Ordering::Relaxed),
            total: d.model.bytes,
            error: d.error.lock().ok().and_then(|e| e.clone()),
        });
        let current = self.settings.provider();
        let providers: Vec<Value> = providers::PROVIDERS
            .iter()
            .map(|p| {
                let chosen = if p.id == current.id {
                    Some(self.settings.model.as_str())
                } else {
                    self.settings.provider_models.get(p.id).map(String::as_str)
                };
                json!({
                    "id": p.id,
                    "label": p.label,
                    "name": p.name,
                    "local": p.local,
                    "needsKey": p.needs_key(),
                    "keySite": p.key_site,
                    "keyPrefix": p.key_prefix,
                    "hasKey": has_key(p),
                    "model": chosen.filter(|m| p.valid_model(m)).unwrap_or(p.default_model()),
                    "models": p.models.iter().map(|m| json!({ "id": m.id, "label": m.label })).collect::<Vec<_>>(),
                })
            })
            .collect();
        json!({
            "hasKey": has_key(current),
            "provider": current.id,
            "providers": providers,
            "settings": self.settings,
            "transcriptionAvailable": cfg!(feature = "whisper"),
            "models": models,
            "download": download,
            "busy": self.busy,
            "queued": self.queue.len(),
            "lastError": self.last_error,
        })
    }

    fn enqueue(&mut self, id: &str) {
        if self.busy.as_deref() != Some(id) && !self.queue.iter().any(|q| q == id) {
            self.queue.push_back(id.to_string());
        }
    }

    fn start_download(&mut self, id: &str) -> Result<(), String> {
        let model = models::find(id).ok_or("Unknown speech model.")?;
        if self
            .download
            .as_ref()
            .is_some_and(|d| !d.done.load(Ordering::Relaxed))
        {
            return Err("A download is already running.".into());
        }
        if self.installed(model) {
            return Ok(());
        }
        let download = Download {
            model,
            received: Arc::new(std::sync::atomic::AtomicU64::new(0)),
            cancel: Arc::new(AtomicBool::new(false)),
            done: Arc::new(AtomicBool::new(false)),
            error: Arc::new(Mutex::new(None)),
        };
        let (received, cancel, done, error) = (
            download.received.clone(),
            download.cancel.clone(),
            download.done.clone(),
            download.error.clone(),
        );
        let target = self.model_path(model);
        std::thread::spawn(move || {
            let result = fetch_model(model, &target, &received, &cancel);
            if let Err(message) = result
                && let Ok(mut slot) = error.lock()
            {
                *slot = Some(message);
            }
            done.store(true, Ordering::Relaxed);
        });
        self.download = Some(download);
        Ok(())
    }
}

/// Downloads a model to `<file>.partial`, checks its size and SHA-256, then moves it in place.
fn fetch_model(
    model: &models::WhisperModel,
    target: &Path,
    received: &std::sync::atomic::AtomicU64,
    cancel: &AtomicBool,
) -> Result<(), String> {
    let partial = target.with_extension("bin.partial");
    let client = reqwest::blocking::Client::builder()
        .connect_timeout(Duration::from_secs(20))
        .timeout(Duration::from_secs(60 * 60))
        .build()
        .map_err(|_| "Download couldn't start.")?;
    let mut response = client
        .get(model.url())
        .send()
        .map_err(|_| "The speech model couldn't be downloaded. Check your connection.")?;
    if !response.status().is_success() {
        return Err("The speech model couldn't be downloaded.".into());
    }
    let mut file =
        std::fs::File::create(&partial).map_err(|_| "Couldn't save the speech model.")?;
    let mut hasher = Sha256::new();
    let mut buffer = vec![0u8; 256 * 1024];
    let mut total = 0u64;
    let result = loop {
        if cancel.load(Ordering::Relaxed) {
            break Err("Download cancelled.".to_string());
        }
        match response.read(&mut buffer) {
            Ok(0) => break Ok(()),
            Ok(n) => {
                total += n as u64;
                if total > model.bytes {
                    break Err("The download was larger than expected and was discarded.".into());
                }
                hasher.update(&buffer[..n]);
                if file.write_all(&buffer[..n]).is_err() {
                    break Err("Couldn't save the speech model (is the disk full?).".into());
                }
                received.store(total, Ordering::Relaxed);
            }
            Err(_) => break Err("The download was interrupted. Try again.".into()),
        }
    };
    drop(file);
    let digest: String = hasher
        .finalize()
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect();
    let result = result.and_then(|()| {
        if total != model.bytes || digest != model.sha256 {
            Err("The downloaded model failed its integrity check and was discarded.".into())
        } else {
            std::fs::rename(&partial, target).map_err(|_| "Couldn't save the speech model.".into())
        }
    });
    if result.is_err() {
        let _ = std::fs::remove_file(&partial);
    }
    result
}

/// The call's metadata for the prompt, without secrets.
fn context_for(history: &History, item: &str) -> Result<(String, notes::CallContext), String> {
    let store = history.lock().map_err(|_| "Call history unavailable.")?;
    let entry = store
        .recent(1000)
        .map_err(|_| "Call history unavailable.")?
        .into_iter()
        .find(|e| e.id == item)
        .ok_or("That call is no longer in the history.")?;
    let recording = entry.recording_id.clone();
    Ok((
        recording,
        notes::CallContext {
            remote_party: entry.remote_party.chars().take(80).collect(),
            direction: entry.direction,
            started_at_ms: entry.started_at_ms,
            duration_seconds: entry.duration_seconds,
            you_percent: None,
        },
    ))
}

/// Corrects each segment's times against where its track really has speech; see `snap_span`.
#[cfg(feature = "whisper")]
fn snap_segments(
    samples: &[f32],
    mut segments: Vec<transcript::Segment>,
) -> Vec<transcript::Segment> {
    let regions = wav::speech_regions(samples);
    for segment in &mut segments {
        (segment.start_ms, segment.end_ms) =
            wav::snap_span(&regions, segment.start_ms, segment.end_ms);
    }
    segments
}

#[cfg(feature = "whisper")]
fn transcribe(
    dir: &Path,
    model: &models::WhisperModel,
    recording: &str,
) -> Result<Vec<transcript::Segment>, String> {
    use transcript::Speaker;
    let recordings = dir.join("call-recordings");
    let load = |path: PathBuf| -> Result<Option<Vec<f32>>, String> {
        let Ok(bytes) = std::fs::read(&path) else {
            return Ok(None);
        };
        let pcm = wav::read_wav(&bytes).map_err(|e| e.to_string())?;
        let samples = wav::to_whisper_rate(&pcm);
        Ok((wav::rms(&samples) >= SILENT_RMS).then_some(samples))
    };
    let you = recordings.join(format!("{recording}.you.wav"));
    let them = recordings.join(format!("{recording}.them.wav"));
    let mixed = recordings.join(format!("{recording}.wav"));
    if !you.exists() && !them.exists() && !mixed.exists() {
        return Err("This call has no local recording to transcribe.".into());
    }
    let transcriber =
        yeyofone_ai::whisper::Transcriber::load(&dir.join("ai-models").join(model.file))?;
    let threads = std::thread::available_parallelism()
        .map(|n| n.get().saturating_sub(1).max(1) as i32)
        .unwrap_or(2);
    if you.exists() || them.exists() {
        let you_segments = match load(you)? {
            Some(samples) => snap_segments(
                &samples,
                transcriber.transcribe(&samples, Speaker::You, threads)?,
            ),
            None => Vec::new(),
        };
        let them_segments = match load(them)? {
            Some(samples) => snap_segments(
                &samples,
                transcriber.transcribe(&samples, Speaker::Them, threads)?,
            ),
            None => Vec::new(),
        };
        Ok(transcript::merge(you_segments, them_segments))
    } else {
        // Older recordings have only the mixed track, so speakers can't be told apart.
        match load(mixed)? {
            Some(samples) => Ok(snap_segments(
                &samples,
                transcriber.transcribe(&samples, Speaker::Unknown, threads)?,
            )),
            None => Ok(Vec::new()),
        }
    }
}

#[cfg(not(feature = "whisper"))]
fn transcribe(
    _: &Path,
    _: &models::WhisperModel,
    _: &str,
) -> Result<Vec<transcript::Segment>, String> {
    Err("Transcription isn't included in this build of the app.".into())
}

/// A voicemail has one speaker: the caller.
#[cfg(feature = "whisper")]
fn transcribe_voicemail(
    dir: &Path,
    model: &models::WhisperModel,
    audio: &Path,
) -> Result<Vec<transcript::Segment>, String> {
    let bytes = std::fs::read(audio).map_err(|_| "The voicemail audio couldn't be read.")?;
    // WAV is read directly; MP3 and other formats go through the system converter.
    let extension = audio.extension().and_then(|e| e.to_str()).unwrap_or("wav");
    let samples = decode_audio(dir, &bytes, extension)?;
    if wav::rms(&samples) < SILENT_RMS {
        return Ok(Vec::new());
    }
    let transcriber =
        yeyofone_ai::whisper::Transcriber::load(&dir.join("ai-models").join(model.file))?;
    let threads = std::thread::available_parallelism()
        .map(|n| n.get().saturating_sub(1).max(1) as i32)
        .unwrap_or(2);
    let segments = transcriber.transcribe(&samples, transcript::Speaker::Them, threads)?;
    Ok(snap_segments(&samples, segments))
}

#[cfg(not(feature = "whisper"))]
fn transcribe_voicemail(
    _: &Path,
    _: &models::WhisperModel,
    _: &Path,
) -> Result<Vec<transcript::Segment>, String> {
    Err("Transcription isn't included in this build of the app.".into())
}

/// The most audio accepted for one transcription, as bytes (an hour of CD-quality stereo).
const MAX_AUDIO_BYTES: usize = 700 * 1024 * 1024;
/// The most segments accepted back for an export.
const MAX_EXPORT_SEGMENTS: usize = 50_000;

/// Language codes the speech models understand, or "auto" to detect.
fn valid_language(code: &str) -> bool {
    code == "auto"
        || ((2..=3).contains(&code.len()) && code.bytes().all(|b| b.is_ascii_lowercase()))
}

/// Turns audio of any common kind into 16 kHz mono samples. WAV is read directly; other formats
/// (MP3, M4A, MP4, MOV…) are converted by macOS's own `afconvert`, on this computer.
fn decode_audio(dir: &Path, bytes: &[u8], extension: &str) -> Result<Vec<f32>, String> {
    if bytes.len() > MAX_AUDIO_BYTES {
        return Err("That audio is too large to transcribe here.".into());
    }
    if bytes.starts_with(b"RIFF") && bytes.get(8..12) == Some(b"WAVE") {
        let pcm = wav::read_wav(bytes).map_err(|e| e.to_string())?;
        return Ok(wav::to_whisper_rate(&pcm));
    }
    #[cfg(target_os = "macos")]
    {
        // Only a plain extension is passed on, so a file name can't smuggle in anything else.
        let ext: String = extension
            .chars()
            .filter(char::is_ascii_alphanumeric)
            .take(5)
            .collect();
        if ext.is_empty() {
            return Err("That file type isn't recognised.".into());
        }
        let work = dir.join("tmp").join(uuid::Uuid::new_v4().to_string());
        std::fs::create_dir_all(&work).map_err(|_| "Couldn't prepare the audio.")?;
        let (input, output) = (work.join(format!("in.{ext}")), work.join("out.wav"));
        let result = (|| -> Result<Vec<f32>, String> {
            std::fs::write(&input, bytes).map_err(|_| "Couldn't prepare the audio.")?;
            let done = std::process::Command::new("/usr/bin/afconvert")
                .args(["-f", "WAVE", "-d", "LEI16@16000", "-c", "1"])
                .arg(&input)
                .arg(&output)
                .output()
                .map_err(|_| "This Mac couldn't convert the audio.")?;
            if !done.status.success() {
                return Err(
                    "That file's audio couldn't be read. Try a WAV, MP3 or M4A file.".into(),
                );
            }
            let converted =
                std::fs::read(&output).map_err(|_| "Couldn't read the converted audio.")?;
            let pcm = wav::read_wav(&converted).map_err(|e| e.to_string())?;
            Ok(wav::to_whisper_rate(&pcm))
        })();
        let _ = std::fs::remove_dir_all(&work);
        result
    }
    #[cfg(not(target_os = "macos"))]
    {
        let _ = (dir, extension);
        Err("Only WAV audio can be transcribed on this system.".into())
    }
}

/// One local transcription at a time: they use every spare core.
static TRANSCRIBING: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

struct TranscribeGuard;
impl TranscribeGuard {
    fn take() -> Result<Self, String> {
        TRANSCRIBING
            .compare_exchange(false, true, Ordering::AcqRel, Ordering::Acquire)
            .map(|_| Self)
            .map_err(|_| "Another transcription is still running. Wait for it to finish.".into())
    }
}
impl Drop for TranscribeGuard {
    fn drop(&mut self) {
        TRANSCRIBING.store(false, Ordering::Release);
    }
}

/// Speech to text for audio the user recorded or chose, entirely on this computer.
#[cfg(feature = "whisper")]
fn transcribe_samples(
    dir: &Path,
    model: &models::WhisperModel,
    samples: &[f32],
    language: Option<&str>,
) -> Result<Vec<transcript::Segment>, String> {
    if wav::rms(samples) < SILENT_RMS {
        return Ok(Vec::new());
    }
    let transcriber =
        yeyofone_ai::whisper::Transcriber::load(&dir.join("ai-models").join(model.file))?;
    let threads = std::thread::available_parallelism()
        .map(|n| n.get().saturating_sub(1).max(1) as i32)
        .unwrap_or(2);
    let segments =
        transcriber.transcribe_in(samples, transcript::Speaker::Unknown, threads, language)?;
    Ok(snap_segments(samples, segments))
}

#[cfg(not(feature = "whisper"))]
fn transcribe_samples(
    _: &Path,
    _: &models::WhisperModel,
    _: &[f32],
    _: Option<&str>,
) -> Result<Vec<transcript::Segment>, String> {
    Err("Transcription isn't included in this build of the app.".into())
}

fn transcribe_audio(
    ai: &AiState,
    audio: &[u8],
    extension: &str,
    language: Option<&str>,
) -> Result<Value, String> {
    let (dir, model) = {
        let ai = ai.lock().map_err(|_| "AI unavailable.")?;
        let model = models::find(&ai.settings.whisper_model)
            .ok_or("Pick a speech model in Settings › AI.")?;
        if !ai.installed(model) {
            return Err("Download a speech model in Settings › AI first.".into());
        }
        (ai.dir.clone(), model)
    };
    if language.is_some_and(|l| !valid_language(l)) {
        return Err("Unknown language.".into());
    }
    let _guard = TranscribeGuard::take()?;
    let samples = decode_audio(&dir, audio, extension)?;
    let duration_ms = samples.len() as u64 * 1000 / 16_000;
    let segments = transcribe_samples(&dir, model, &samples, language.filter(|l| *l != "auto"))?;
    Ok(json!({ "segments": segments, "durationMs": duration_ms, "model": model.id }))
}

/// Transcribes audio sent as the raw request body. Headers: `x-extension` (file type, for
/// anything but WAV) and `x-language` ("auto" or a language code).
#[tauri::command]
pub async fn ai_transcribe(
    request: tauri::ipc::Request<'_>,
    ai: tauri::State<'_, AiState>,
) -> Result<Value, String> {
    let tauri::ipc::InvokeBody::Raw(audio) = request.body() else {
        return Err("No audio was sent.".into());
    };
    let header = |name: &str| {
        request
            .headers()
            .get(name)
            .and_then(|v| v.to_str().ok())
            .map(str::to_owned)
    };
    let (extension, language) = (
        header("x-extension").unwrap_or_default(),
        header("x-language"),
    );
    let (audio, ai) = (audio.clone(), ai.inner().clone());
    tauri::async_runtime::spawn_blocking(move || {
        transcribe_audio(&ai, &audio, &extension, language.as_deref())
    })
    .await
    .map_err(|_| "Transcription stopped unexpectedly.".to_string())?
}

/// A file name that is safe on every system, from whatever the user called the transcript.
fn safe_file_stem(name: &str) -> String {
    let stem: String = name
        .chars()
        .map(|c| {
            if c.is_alphanumeric() || matches!(c, ' ' | '-' | '_') {
                c
            } else {
                '-'
            }
        })
        .collect::<String>()
        .trim_matches(|c: char| c == '-' || c == ' ')
        .chars()
        .take(60)
        .collect();
    if stem.is_empty() {
        "transcript".into()
    } else {
        stem
    }
}

/// The first of `name.ext`, `name (2).ext`… that doesn't exist in `folder` yet.
fn unused_path(folder: &Path, stem: &str, extension: &str) -> PathBuf {
    let mut n = 1;
    loop {
        let file = if n == 1 {
            format!("{stem}.{extension}")
        } else {
            format!("{stem} ({n}).{extension}")
        };
        let path = folder.join(file);
        if !path.exists() {
            return path;
        }
        n += 1;
    }
}

fn downloads_folder() -> Result<PathBuf, String> {
    let home = std::env::var_os("HOME")
        .or_else(|| std::env::var_os("USERPROFILE"))
        .map(PathBuf::from)
        .ok_or("Couldn't find your Downloads folder.")?;
    let folder = home.join("Downloads");
    folder
        .is_dir()
        .then_some(folder)
        .ok_or_else(|| "Couldn't find your Downloads folder.".into())
}

/// Writes subtitles or text made from a transcript into the Downloads folder.
/// The body is `{"segments": [...]}`; headers: `x-format` (srt, vtt, txt), `x-speakers` ("1"
/// to name who spoke) and `x-name` (the file's name, without its type).
fn export_transcript(
    folder: &Path,
    body: &[u8],
    format: &str,
    speakers: bool,
    name: &str,
) -> Result<PathBuf, String> {
    #[derive(Deserialize)]
    struct Body {
        segments: Vec<transcript::Segment>,
    }
    let format = yeyofone_ai::subtitles::Format::parse(format).ok_or("Unknown file type.")?;
    let Body { segments } = serde_json::from_slice(body).map_err(|_| "Invalid transcript.")?;
    if segments.len() > MAX_EXPORT_SEGMENTS {
        return Err("That transcript is too long to export.".into());
    }
    let segments: Vec<_> = segments
        .into_iter()
        .filter_map(|mut s| {
            s.text = transcript::clean(&s.text)?;
            Some(s)
        })
        .collect();
    if segments.is_empty() {
        return Err("There is nothing to export yet.".into());
    }
    let text = yeyofone_ai::subtitles::render(&segments, format, speakers);
    let path = unused_path(folder, &safe_file_stem(name), format.extension());
    std::fs::write(&path, text).map_err(|_| "Couldn't save the file.")?;
    Ok(path)
}

#[tauri::command]
pub async fn ai_export(request: tauri::ipc::Request<'_>) -> Result<Value, String> {
    let tauri::ipc::InvokeBody::Raw(body) = request.body() else {
        return Err("No transcript was sent.".into());
    };
    let header = |name: &str| {
        request
            .headers()
            .get(name)
            .and_then(|v| v.to_str().ok())
            .map(str::to_owned)
            .unwrap_or_default()
    };
    let (format, speakers, name) = (
        header("x-format"),
        header("x-speakers") == "1",
        header("x-name"),
    );
    let body = body.clone();
    tauri::async_runtime::spawn_blocking(move || -> Result<Value, String> {
        let path = export_transcript(&downloads_folder()?, &body, &format, speakers, &name)?;
        Ok(json!({ "file": path.file_name().and_then(|n| n.to_str()).unwrap_or("transcript") }))
    })
    .await
    .map_err(|_| "Export stopped unexpectedly.".to_string())?
}

/// Voicemail items are `vm:<message uuid>`; everything else is a call history ID.
pub fn source_of(item: &str) -> &'static str {
    if item.starts_with("vm:") {
        "voicemail"
    } else {
        "call"
    }
}

/// Sends the transcript to Claude and returns the notes.
pub fn write_notes(
    provider: &Provider,
    model: &str,
    source: notes::Source,
    context: &notes::CallContext,
    text: &str,
) -> Result<notes::CallNotes, String> {
    let key = if provider.needs_key() {
        Some(vault_read(provider)?)
    } else {
        None
    };
    send_notes(
        provider,
        provider.url,
        key.as_ref().map(|k| k.as_str()),
        model,
        source,
        context,
        text,
    )
}

/// Sends one notes request to `url` (the service's address; a test points it at a local stand-in).
fn send_notes(
    provider: &Provider,
    url: &str,
    key: Option<&str>,
    model: &str,
    source: notes::Source,
    context: &notes::CallContext,
    text: &str,
) -> Result<notes::CallNotes, String> {
    let client = reqwest::blocking::Client::builder()
        .connect_timeout(Duration::from_secs(15))
        .timeout(Duration::from_secs(180))
        .build()
        .map_err(|_| "The AI request couldn't start.")?;
    let mut request = client
        .post(url)
        .json(&provider.request_body(model, source, context, text));
    request = match (provider.style, key) {
        (Style::Messages, Some(key)) => request
            .header("x-api-key", key)
            .header("anthropic-version", notes::API_VERSION),
        (Style::Chat, Some(key)) => request.bearer_auth(key),
        (_, None) => request,
    };
    let response = request.send().map_err(|_| {
        if provider.local {
            format!(
                "Couldn't reach {}. Is it running on this computer?",
                provider.name
            )
        } else {
            format!("Couldn't reach {}. Check your connection.", provider.name)
        }
    })?;
    let status = response.status().as_u16();
    if !response.status().is_success() {
        return Err(notes::api_error_message(provider.name, status));
    }
    let reply: Value = response
        .json()
        .map_err(|_| "The AI reply couldn't be read.")?;
    provider.parse_response(&reply).map_err(|e| e.to_string())
}

/// Everything the search index should find for a call: what was said and the notes.
fn search_text(segments: &[transcript::Segment], written: &notes::CallNotes) -> String {
    let mut text = transcript::plain_text(segments);
    text.push('\n');
    text.push_str(&written.summary);
    for topic in &written.topics {
        text.push('\n');
        text.push_str(topic);
    }
    for item in &written.action_items {
        text.push('\n');
        text.push_str(&item.text);
    }
    text
}

fn process(
    ai: &AiState,
    history: &History,
    pbx: &crate::pbx::PbxState,
    item: &str,
) -> Result<(), String> {
    let (dir, whisper, provider, model) = {
        let ai = ai.lock().map_err(|_| "AI unavailable.")?;
        let whisper = models::find(&ai.settings.whisper_model)
            .ok_or("Pick a speech model in Settings › AI.")?;
        if !ai.installed(whisper) {
            return Err("Download a speech model in Settings › AI first.".into());
        }
        (
            ai.dir.clone(),
            whisper,
            ai.settings.provider(),
            ai.settings.model.clone(),
        )
    };
    let source = source_of(item);
    let set = |status: &str, error: Option<&str>| {
        if let Ok(mut store) = history.lock() {
            let _ = store.ai_set_status(item, source, status, error, now_ms());
        }
    };
    set("transcribing", None);
    let (segments, context, kind) = if let Some(uuid) = item.strip_prefix("vm:") {
        let (audio, message) = {
            let pbx = pbx.lock().map_err(|_| "PBX settings unavailable.")?;
            let message = pbx
                .voicemails()?
                .into_iter()
                .find(|m| m.uuid == uuid)
                .ok_or("That voicemail is no longer on the PBX.")?;
            (pbx.voicemail_audio(uuid)?, message)
        };
        let context = notes::CallContext {
            remote_party: [message.caller_name, message.caller_number]
                .into_iter()
                .filter(|s| !s.is_empty())
                .collect::<Vec<_>>()
                .join(" "),
            direction: "voicemail".into(),
            started_at_ms: message.created_epoch.saturating_mul(1000),
            duration_seconds: message.seconds,
            you_percent: None,
        };
        (
            transcribe_voicemail(&dir, whisper, &audio)?,
            context,
            notes::Source::Voicemail,
        )
    } else {
        let (recording, context) = context_for(history, item)?;
        (
            transcribe(&dir, whisper, &recording)?,
            context,
            notes::Source::Call,
        )
    };
    if segments.is_empty() {
        return Err("No speech was found in the recording.".into());
    }
    let mut context = context;
    let stats = transcript::talk_stats(&segments);
    context.you_percent = stats.you_percent;
    set("summarising", None);
    let text = transcript::plain_text(&segments);
    let written = write_notes(provider, &model, kind, &context, &text)?;
    let search = search_text(&segments, &written);
    history
        .lock()
        .map_err(|_| "Call history unavailable.")?
        .ai_save(
            item,
            source,
            &serde_json::to_string(&segments).unwrap_or_default(),
            &serde_json::to_string(&stats).unwrap_or_default(),
            &serde_json::to_string(&written).unwrap_or_default(),
            &model,
            &search,
            now_ms(),
        )
        .map_err(|_| "Couldn't save the notes.".into())
}

/// Recorded calls without notes yet, for automatic notes.
fn unprocessed(dir: &Path, history: &History) -> Vec<String> {
    let Ok(store) = history.lock() else {
        return Vec::new();
    };
    let known: std::collections::BTreeSet<String> = store
        .ai_statuses()
        .unwrap_or_default()
        .into_iter()
        .map(|row| row.item_id)
        .collect();
    let recordings = dir.join("call-recordings");
    store
        .recent(200)
        .unwrap_or_default()
        .into_iter()
        .filter(|e| e.state == "ended" && !known.contains(&e.id))
        .filter(|e| recordings.join(format!("{}.wav", e.recording_id)).exists())
        .map(|e| e.id)
        .take(5)
        .collect()
}

/// Runs queued notes one at a time and, when automatic notes are on, queues new recordings.
/// Voicemails on the PBX without notes yet, for automatic notes.
fn unprocessed_voicemails(pbx: &crate::pbx::PbxState, history: &History) -> Vec<String> {
    let messages = match pbx.lock() {
        Ok(pbx) if pbx.configured() => pbx.voicemails().unwrap_or_default(),
        _ => return Vec::new(),
    };
    let Ok(store) = history.lock() else {
        return Vec::new();
    };
    let known: std::collections::BTreeSet<String> = store
        .ai_statuses()
        .unwrap_or_default()
        .into_iter()
        .map(|row| row.item_id)
        .collect();
    messages
        .into_iter()
        .map(|m| format!("vm:{}", m.uuid))
        .filter(|id| !known.contains(id))
        .take(3)
        .collect()
}

pub fn start_worker(
    app: &tauri::AppHandle,
    ai: AiState,
    history: History,
    pbx: crate::pbx::PbxState,
) {
    let app = app.clone();
    std::thread::spawn(move || {
        let mut last_sweep = std::time::Instant::now() - Duration::from_secs(60);
        let mut last_voicemail_sweep = std::time::Instant::now() - Duration::from_secs(600);
        loop {
            if last_sweep.elapsed() >= Duration::from_secs(30) {
                last_sweep = std::time::Instant::now();
                let ready = ai
                    .lock()
                    .map(|a| a.settings.auto_notes && a.ready())
                    .unwrap_or(false);
                if ready {
                    let dir = ai.lock().map(|a| a.dir.clone()).ok();
                    let mut items = dir
                        .map(|dir| unprocessed(&dir, &history))
                        .unwrap_or_default();
                    if last_voicemail_sweep.elapsed() >= Duration::from_secs(120) {
                        last_voicemail_sweep = std::time::Instant::now();
                        items.extend(unprocessed_voicemails(&pbx, &history));
                    }
                    {
                        for id in items {
                            if let Ok(mut store) = history.lock() {
                                let _ = store.ai_set_status(
                                    &id,
                                    source_of(&id),
                                    "queued",
                                    None,
                                    now_ms(),
                                );
                            }
                            if let Ok(mut a) = ai.lock() {
                                a.enqueue(&id);
                            }
                        }
                    }
                }
            }
            let next = ai.lock().ok().and_then(|mut a| {
                let next = a.queue.pop_front();
                a.busy = next.clone();
                next
            });
            let Some(item) = next else {
                std::thread::sleep(Duration::from_millis(500));
                continue;
            };
            let _ = app.emit_to("main", "ai-state", &item);
            let result = process(&ai, &history, &pbx, &item);
            if let Err(ref message) = result
                && let Ok(mut store) = history.lock()
            {
                let _ =
                    store.ai_set_status(&item, source_of(&item), "failed", Some(message), now_ms());
            }
            if let Ok(mut a) = ai.lock() {
                a.busy = None;
                a.last_error = result.err();
            }
            let _ = app.emit_to("main", "ai-state", &item);
        }
    });
}

fn record_json(record: yeyofone_platform::ai_notes::AiRecord) -> Value {
    let parse = |text: Option<String>| {
        text.and_then(|t| serde_json::from_str::<Value>(&t).ok())
            .unwrap_or(Value::Null)
    };
    json!({
        "id": record.item_id,
        "source": record.source,
        "status": record.status,
        "error": record.error,
        "transcript": parse(record.transcript),
        "stats": parse(record.stats),
        "notes": parse(record.notes),
        "model": record.model,
        "updatedAtMs": record.updated_at_ms,
    })
}

/// Totals across analysed calls for the Insights page.
pub fn insights(records: &[yeyofone_platform::ai_notes::AiRecord]) -> Value {
    let mut sentiment = BTreeMap::<String, u32>::new();
    let mut topics = BTreeMap::<String, (String, u32)>::new();
    let (mut score_sum, mut scored) = (0i64, 0i64);
    let (mut share_sum, mut shared) = (0u64, 0u64);
    let (mut interruptions, mut action_items) = (0u64, 0u64);
    let mut coaching = Vec::new();
    for record in records {
        let notes: Option<notes::CallNotes> = record
            .notes
            .as_deref()
            .and_then(|n| serde_json::from_str(n).ok());
        let stats: Option<transcript::TalkStats> = record
            .stats
            .as_deref()
            .and_then(|s| serde_json::from_str(s).ok());
        if let Some(stats) = stats {
            if let Some(share) = stats.you_percent {
                share_sum += u64::from(share);
                shared += 1;
            }
            interruptions += u64::from(stats.interruptions);
        }
        let Some(notes) = notes else { continue };
        *sentiment.entry(notes.sentiment.clone()).or_default() += 1;
        score_sum += i64::from(notes.sentiment_score);
        scored += 1;
        action_items += notes.action_items.len() as u64;
        for topic in &notes.topics {
            let entry = topics
                .entry(topic.to_lowercase())
                .or_insert_with(|| (topic.clone(), 0));
            entry.1 += 1;
        }
        for tip in notes.coaching.iter().take(2) {
            if coaching.len() < 8 {
                coaching.push(json!({ "id": record.item_id, "tip": tip.tip, "why": tip.why }));
            }
        }
    }
    let mut top: Vec<_> = topics.into_values().collect();
    top.sort_by(|a, b| b.1.cmp(&a.1).then(a.0.cmp(&b.0)));
    json!({
        "calls": records.len(),
        "averageSentiment": (scored > 0).then(|| score_sum / scored),
        "sentiment": sentiment,
        "averageTalkShare": (shared > 0).then(|| share_sum / shared),
        "interruptionsPerCall": (shared > 0).then(|| (interruptions as f64 / shared as f64 * 10.0).round() / 10.0),
        "actionItems": action_items,
        "topics": top.into_iter().take(10).map(|(t, n)| json!({ "topic": t, "calls": n })).collect::<Vec<_>>(),
        "coaching": coaching,
    })
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Request {
    schema_version: u8,
    request_id: String,
    action: String,
    id: Option<String>,
    key: Option<String>,
    query: Option<String>,
    provider: Option<String>,
    model: Option<String>,
    whisper_model: Option<String>,
    auto_record: Option<bool>,
    auto_notes: Option<bool>,
}

/// The service a key request is about: the one named in the request, else the selected one.
fn provider_of(req: &Request, ai: &AiState) -> Result<&'static Provider, String> {
    match req.provider.as_deref() {
        Some(id) => providers::find(id).ok_or_else(|| "Unknown AI provider.".into()),
        None => Ok(ai
            .lock()
            .map_err(|_| "AI unavailable.")?
            .settings
            .provider()),
    }
}

#[tauri::command]
pub async fn ai_command(
    request: Value,
    ai: tauri::State<'_, AiState>,
    history: tauri::State<'_, History>,
) -> Result<yeyofone_ipc::Response<Value>, String> {
    if request.to_string().len() > 2048 {
        return Err("Invalid AI request.".into());
    }
    let mut req: Request = serde_json::from_value(request).map_err(|_| "Invalid AI request.")?;
    yeyofone_ipc::validate_request(
        json!({"schemaVersion": req.schema_version, "requestId": req.request_id}),
    )
    .map_err(|_| "Invalid request version or ID.")?;
    let key = req.key.take().map(Zeroizing::new);
    let (ai, history) = (ai.inner().clone(), history.inner().clone());
    let request_id = req.request_id.clone();
    let data = tauri::async_runtime::spawn_blocking(move || -> Result<Value, String> {
        let item = || -> Result<String, String> {
            let id = req.id.clone().ok_or("Call ID required.")?;
            if valid_item(&id) { Ok(id) } else { Err("Invalid call ID.".into()) }
        };
        match req.action.as_str() {
            "status" => Ok(ai.lock().map_err(|_| "AI unavailable.")?.status()),
            "settings" => {
                let mut a = ai.lock().map_err(|_| "AI unavailable.")?;
                if let Some(id) = req.provider.as_deref() {
                    let next = providers::find(id).ok_or("Unknown AI provider.")?;
                    if next.id != a.settings.provider {
                        // Remember the model in use, and bring back the one used here before.
                        let (old, model) = (a.settings.provider.clone(), a.settings.model.clone());
                        a.settings.provider_models.insert(old, model);
                        a.settings.model = a
                            .settings
                            .provider_models
                            .get(next.id)
                            .filter(|m| next.valid_model(m))
                            .cloned()
                            .unwrap_or_else(|| next.default_model().into());
                        a.settings.provider = next.id.into();
                    }
                }
                if let Some(model) = req.model.as_deref() {
                    if !a.settings.provider().valid_model(model) {
                        return Err("That model name isn't valid.".into());
                    }
                    a.settings.model = model.into();
                }
                if let Some(id) = req.whisper_model.as_deref() {
                    a.settings.whisper_model = models::find(id).ok_or("Unknown speech model.")?.id.into();
                }
                if let Some(value) = req.auto_record {
                    a.settings.auto_record = value;
                }
                if let Some(value) = req.auto_notes {
                    a.settings.auto_notes = value;
                }
                a.save_settings()?;
                Ok(a.status())
            }
            "setKey" => {
                let provider = provider_of(&req, &ai)?;
                if !provider.needs_key() {
                    return Err(format!("{} doesn't need a key.", provider.name));
                }
                let key = key.ok_or_else(|| format!("Enter your {} API key.", provider.name))?;
                vault_write(provider, Some(provider.check_key(&key)?))?;
                Ok(ai.lock().map_err(|_| "AI unavailable.")?.status())
            }
            "clearKey" => {
                vault_write(provider_of(&req, &ai)?, None)?;
                Ok(ai.lock().map_err(|_| "AI unavailable.")?.status())
            }
            "test" => {
                // A tiny made-up conversation, to see that the key, model and service work.
                let (provider, model) = {
                    let a = ai.lock().map_err(|_| "AI unavailable.")?;
                    (a.settings.provider(), a.settings.model.clone())
                };
                let context = notes::CallContext {
                    remote_party: "Test".into(),
                    direction: "incoming".into(),
                    started_at_ms: now_ms(),
                    duration_seconds: 20,
                    you_percent: None,
                };
                write_notes(
                    provider,
                    &model,
                    notes::Source::Call,
                    &context,
                    "Caller: Hello, I would like to book a table for Friday.\nYou: Of course, \
                     for how many people?\nCaller: Four, at seven in the evening.\nYou: Done.",
                )?;
                Ok(json!({ "ok": true, "provider": provider.id, "model": model }))
            }
            "download" => {
                let mut a = ai.lock().map_err(|_| "AI unavailable.")?;
                let id = req.whisper_model.as_deref().unwrap_or(&a.settings.whisper_model.clone()).to_string();
                a.start_download(&id)?;
                Ok(a.status())
            }
            "cancelDownload" => {
                let mut a = ai.lock().map_err(|_| "AI unavailable.")?;
                if let Some(d) = a.download.as_ref() {
                    d.cancel.store(true, Ordering::Relaxed);
                }
                if a.download.as_ref().is_some_and(|d| d.done.load(Ordering::Relaxed)) {
                    a.download = None;
                }
                Ok(a.status())
            }
            "deleteModel" => {
                let mut a = ai.lock().map_err(|_| "AI unavailable.")?;
                let model = models::find(req.whisper_model.as_deref().unwrap_or_default()).ok_or("Unknown speech model.")?;
                match std::fs::remove_file(a.model_path(model)) {
                    Ok(()) => {}
                    Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
                    Err(_) => return Err("Couldn't delete the speech model.".into()),
                }
                Ok(a.status())
            }
            "process" => {
                let id = item()?;
                history
                    .lock()
                    .map_err(|_| "Call history unavailable.")?
                    .ai_set_status(&id, source_of(&id), "queued", None, now_ms())
                    .map_err(|_| "Couldn't queue the notes.")?;
                ai.lock().map_err(|_| "AI unavailable.")?.enqueue(&id);
                Ok(json!({ "queued": id }))
            }
            "get" => {
                let id = item()?;
                let record = history.lock().map_err(|_| "Call history unavailable.")?.ai_get(&id).map_err(|_| "Notes unavailable.")?;
                Ok(record.map(record_json).unwrap_or(Value::Null))
            }
            "list" => {
                let rows = history.lock().map_err(|_| "Call history unavailable.")?.ai_statuses().map_err(|_| "Notes unavailable.")?;
                Ok(Value::Object(
                    rows.into_iter()
                        .map(|row| (row.item_id, json!({ "source": row.source, "status": row.status, "error": row.error })))
                        .collect(),
                ))
            }
            "search" => {
                let query: String = req.query.unwrap_or_default().chars().take(200).collect();
                let hits = history.lock().map_err(|_| "Call history unavailable.")?.ai_search(&query, 50).map_err(|_| "Search unavailable.")?;
                Ok(json!(hits.into_iter().map(|h| json!({ "id": h.item_id, "source": h.source, "snippet": h.snippet })).collect::<Vec<_>>()))
            }
            "insights" => {
                let records = history.lock().map_err(|_| "Call history unavailable.")?.ai_done("call", 500).map_err(|_| "Insights unavailable.")?;
                Ok(insights(&records))
            }
            "delete" => {
                let id = item()?;
                history.lock().map_err(|_| "Call history unavailable.")?.ai_delete(&id).map_err(|_| "Couldn't delete the notes.")?;
                Ok(Value::Null)
            }
            _ => Err("Unknown AI action.".into()),
        }
    })
    .await
    .map_err(|_| "AI task failed.")??;
    Ok(yeyofone_ipc::Response {
        schema_version: 1,
        request_id,
        sequence: 0,
        data,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_dir() -> PathBuf {
        let dir = std::env::temp_dir().join(format!("yeyofone-ai-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn settings_default_and_survive_a_restart() {
        let dir = temp_dir();
        let mut ai = Ai::open(dir.clone());
        assert_eq!(ai.settings.provider, "anthropic");
        assert_eq!(ai.settings.model, notes::DEFAULT_MODEL);
        assert!(!ai.settings.auto_record);
        ai.settings.auto_record = true;
        ai.settings.whisper_model = "small".into();
        ai.save_settings().unwrap();
        let reopened = Ai::open(dir.clone());
        assert!(reopened.settings.auto_record);
        assert_eq!(reopened.settings.whisper_model, "small");
        // A model name that could never be valid starts over from the default.
        std::fs::write(
            dir.join("ai-settings.json"),
            br#"{"model":"bad model!","whisperModel":"base","autoRecord":true,"autoNotes":true}"#,
        )
        .unwrap();
        assert_eq!(Ai::open(dir.clone()).settings.model, notes::DEFAULT_MODEL);
        // So does an unknown service.
        std::fs::write(
            dir.join("ai-settings.json"),
            br#"{"provider":"nope","model":"x","whisperModel":"base","autoRecord":true,"autoNotes":true}"#,
        )
        .unwrap();
        assert_eq!(Ai::open(dir.clone()).settings.provider, "anthropic");
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn a_settings_file_from_before_providers_still_loads_as_claude() {
        let dir = temp_dir();
        std::fs::write(
            dir.join("ai-settings.json"),
            br#"{"model":"claude-opus-5-5","whisperModel":"small","autoRecord":true,"autoNotes":false}"#,
        )
        .unwrap();
        let ai = Ai::open(dir.clone());
        assert_eq!(ai.settings.provider, "anthropic");
        assert_eq!(ai.settings.model, "claude-opus-5-5");
        assert_eq!(ai.settings.whisper_model, "small");
        assert!(ai.settings.provider_models.is_empty());
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn each_service_keeps_its_own_key_and_claudes_keeps_its_old_name() {
        let accounts: Vec<String> = providers::PROVIDERS.iter().map(vault_account).collect();
        assert_eq!(accounts[0], "anthropic-api-key");
        assert_eq!(accounts[1], "openai-api-key");
        let unique: std::collections::HashSet<_> = accounts.iter().collect();
        assert_eq!(unique.len(), accounts.len());
        // A service that needs no key is always ready on that count.
        assert!(has_key(providers::find("ollama").unwrap()));
    }

    #[test]
    fn status_lists_every_service_and_the_model_chosen_for_each() {
        let dir = temp_dir();
        let mut ai = Ai::open(dir.clone());
        ai.settings.provider = "openai".into();
        ai.settings.model = "gpt-5-mini".into();
        ai.settings
            .provider_models
            .insert("anthropic".into(), "claude-opus-5-5".into());
        let status = ai.status();
        assert_eq!(status["provider"], "openai");
        let list = status["providers"].as_array().unwrap();
        assert_eq!(list.len(), providers::PROVIDERS.len());
        let model_of = |id: &str| {
            list.iter().find(|p| p["id"] == id).unwrap()["model"]
                .as_str()
                .unwrap()
                .to_string()
        };
        assert_eq!(model_of("openai"), "gpt-5-mini");
        assert_eq!(model_of("anthropic"), "claude-opus-5-5");
        assert_eq!(model_of("google"), "gemini-2.5-pro");
        assert_eq!(model_of("deepseek"), "deepseek-chat");
        let ollama = list.iter().find(|p| p["id"] == "ollama").unwrap();
        assert_eq!(ollama["needsKey"], false);
        assert_eq!(ollama["hasKey"], true);
        assert_eq!(ollama["local"], true);
        let _ = std::fs::remove_dir_all(dir);
    }

    /// A stand-in AI service on this computer. It answers one request with `reply`, and hands
    /// back the request it received.
    fn stand_in(status: u16, reply: Value) -> (String, std::thread::JoinHandle<(String, Value)>) {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}/v1/chat", listener.local_addr().unwrap());
        let handle = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            let mut data = Vec::new();
            let mut chunk = [0u8; 4096];
            let (head, body) = loop {
                let n = stream.read(&mut chunk).unwrap();
                data.extend_from_slice(&chunk[..n]);
                if let Some(end) = data.windows(4).position(|w| w == b"\r\n\r\n") {
                    let head = String::from_utf8_lossy(&data[..end]).to_lowercase();
                    let length = head
                        .lines()
                        .find_map(|l| l.strip_prefix("content-length: "))
                        .and_then(|v| v.trim().parse::<usize>().ok())
                        .unwrap_or(0);
                    if data.len() >= end + 4 + length {
                        break (head, data[end + 4..end + 4 + length].to_vec());
                    }
                }
                if n == 0 {
                    panic!("request ended early");
                }
            };
            let text = reply.to_string();
            write!(
                stream,
                "HTTP/1.1 {status} X\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{text}",
                text.len()
            )
            .unwrap();
            (head, serde_json::from_slice(&body).unwrap())
        });
        (url, handle)
    }

    fn sample_notes() -> Value {
        json!({"summary": "A table was booked.", "outcome": "Booked", "actionItems": [],
            "decisions": [], "followUp": {"subject": "s", "body": "b"}, "sentiment": "positive",
            "sentimentScore": 30, "topics": ["Booking"], "coaching": [], "urgency": "low"})
    }

    fn write(
        provider: &str,
        url: &str,
        key: Option<&str>,
        model: &str,
    ) -> Result<notes::CallNotes, String> {
        send_notes(
            providers::find(provider).unwrap(),
            url,
            key,
            model,
            notes::Source::Call,
            &notes::CallContext::default(),
            "You: Hello",
        )
    }

    #[test]
    fn chatgpt_style_request_carries_a_bearer_key_and_reads_the_tool_call() {
        let reply = json!({"choices": [{"finish_reason": "tool_calls", "message": {"tool_calls": [{
            "id": "c", "type": "function", "function": {
                "name": "record_call_notes", "arguments": sample_notes().to_string()}}]}}]});
        let (url, seen) = stand_in(200, reply);
        let notes = write("openai", &url, Some("sk-test-key-1234567890"), "gpt-5-mini").unwrap();
        assert_eq!(notes.summary, "A table was booked.");
        let (head, body) = seen.join().unwrap();
        assert!(head.contains("authorization: bearer sk-test-key-1234567890"));
        assert!(!head.contains("x-api-key"));
        assert_eq!(body["model"], "gpt-5-mini");
        assert_eq!(body["tool_choice"], "required");
        assert!(
            body["messages"][1]["content"]
                .as_str()
                .unwrap()
                .contains("You: Hello")
        );
    }

    #[test]
    fn claude_request_still_uses_its_own_headers() {
        let reply = json!({"stop_reason": "tool_use", "content": [{
            "type": "tool_use", "name": "record_call_notes", "id": "t", "input": sample_notes()}]});
        let (url, seen) = stand_in(200, reply);
        assert!(
            write(
                "anthropic",
                &url,
                Some("sk-ant-abcdefghijklmnop"),
                notes::DEFAULT_MODEL
            )
            .is_ok()
        );
        let (head, body) = seen.join().unwrap();
        assert!(head.contains("x-api-key: sk-ant-abcdefghijklmnop"));
        assert!(head.contains("anthropic-version: 2023-06-01"));
        assert!(!head.contains("authorization"));
        assert_eq!(body["tool_choice"]["name"], "record_call_notes");
    }

    #[test]
    fn a_local_service_is_called_without_any_key() {
        let reply = json!({"choices": [{"finish_reason": "stop", "message": {
            "content": format!("```json\n{}\n```", sample_notes())}}]});
        let (url, seen) = stand_in(200, reply);
        assert!(write("ollama", &url, None, "llama3.1").is_ok());
        let (head, _) = seen.join().unwrap();
        assert!(!head.contains("authorization") && !head.contains("x-api-key"));
    }

    #[test]
    fn service_errors_are_named_and_never_echo_the_response() {
        let (url, seen) = stand_in(
            401,
            json!({"error": {"message": "Incorrect API key sk-LEAK"}}),
        );
        let error = write("openai", &url, Some("sk-test-key-1234567890"), "gpt-5").unwrap_err();
        seen.join().unwrap();
        assert!(error.contains("ChatGPT API key was rejected"), "{error}");
        assert!(!error.contains("LEAK"));
        let (url, seen) = stand_in(404, json!({}));
        let error = write(
            "google",
            &url,
            Some("AIzaSyabcdefghijklmnopqrst"),
            "gemini-9",
        )
        .unwrap_err();
        seen.join().unwrap();
        assert!(error.contains("isn't available from Gemini"), "{error}");
        // Nothing listening: the message says which service, and for a local one where to look.
        let closed = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let dead = format!("http://{}/v1/chat", closed.local_addr().unwrap());
        drop(closed);
        let error = write("ollama", &dead, None, "llama3.1").unwrap_err();
        assert!(error.contains("Is it running on this computer?"), "{error}");
        let error = write(
            "mistral",
            &dead,
            Some("abcdefghijklmnopqrstuvwx"),
            "mistral-large-latest",
        )
        .unwrap_err();
        assert!(error.contains("Couldn't reach Mistral"), "{error}");
    }

    /// A 16-bit mono WAV of `seconds` of a 440 Hz tone at `rate`.
    fn tone_wav(rate: u32, seconds: u32) -> Vec<u8> {
        let samples = rate * seconds;
        let mut out = Vec::new();
        out.extend_from_slice(b"RIFF");
        out.extend_from_slice(&(36 + samples * 2).to_le_bytes());
        out.extend_from_slice(b"WAVEfmt ");
        out.extend_from_slice(&16u32.to_le_bytes());
        out.extend_from_slice(&1u16.to_le_bytes());
        out.extend_from_slice(&1u16.to_le_bytes());
        out.extend_from_slice(&rate.to_le_bytes());
        out.extend_from_slice(&(rate * 2).to_le_bytes());
        out.extend_from_slice(&2u16.to_le_bytes());
        out.extend_from_slice(&16u16.to_le_bytes());
        out.extend_from_slice(b"data");
        out.extend_from_slice(&(samples * 2).to_le_bytes());
        for i in 0..samples {
            let t = i as f32 / rate as f32;
            let v = ((t * 440.0 * std::f32::consts::TAU).sin() * 8000.0) as i16;
            out.extend_from_slice(&v.to_le_bytes());
        }
        out
    }

    #[test]
    fn wav_audio_is_resampled_to_the_speech_rate() {
        let dir = temp_dir();
        let samples = decode_audio(&dir, &tone_wav(48_000, 2), "wav").unwrap();
        assert!(
            (samples.len() as i64 - 32_000).abs() < 100,
            "{}",
            samples.len()
        );
        assert!(wav::rms(&samples) > SILENT_RMS);
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn unreadable_or_oversized_audio_is_refused_with_a_message() {
        let dir = temp_dir();
        let error = decode_audio(&dir, b"definitely not audio", "mp3").unwrap_err();
        assert!(!error.is_empty());
        // A name can't steer where the temporary file goes.
        assert!(decode_audio(&dir, b"junk", "../../x").is_err());
        assert!(decode_audio(&dir, b"junk", "").is_err());
        assert!(
            !dir.join("tmp").exists() || std::fs::read_dir(dir.join("tmp")).unwrap().count() == 0
        );
        let _ = std::fs::remove_dir_all(dir);
    }

    #[cfg(target_os = "macos")]
    #[test]
    fn other_formats_are_converted_by_the_system() {
        // Core Audio Format with the same tone: afconvert makes one from the WAV.
        let dir = temp_dir();
        let (wav_path, caf) = (dir.join("a.wav"), dir.join("a.caf"));
        std::fs::write(&wav_path, tone_wav(44_100, 1)).unwrap();
        let ok = std::process::Command::new("/usr/bin/afconvert")
            .args(["-f", "caff", "-d", "LEI16"])
            .arg(&wav_path)
            .arg(&caf)
            .status()
            .unwrap()
            .success();
        assert!(ok);
        let samples = decode_audio(&dir, &std::fs::read(&caf).unwrap(), "caf").unwrap();
        assert!(
            (samples.len() as i64 - 16_000).abs() < 200,
            "{}",
            samples.len()
        );
        assert!(wav::rms(&samples) > SILENT_RMS);
        let _ = std::fs::remove_dir_all(dir);
    }

    /// Needs a downloaded speech model and macOS speech synthesis:
    /// `YF_SPEECH_MODEL_DIR=<folder with ggml-small.bin> cargo test --features whisper -- --ignored speech`
    #[cfg(all(target_os = "macos", feature = "whisper"))]
    #[test]
    #[ignore]
    fn real_speech_is_transcribed_in_a_file_and_in_french() {
        let source = PathBuf::from(std::env::var("YF_SPEECH_MODEL_DIR").expect("model folder"));
        let dir = temp_dir();
        std::fs::create_dir_all(dir.join("ai-models")).unwrap();
        std::os::unix::fs::symlink(
            source.join("ggml-small.bin"),
            dir.join("ai-models/ggml-small.bin"),
        )
        .unwrap();
        let mut ai = Ai::open(dir.clone());
        ai.settings.whisper_model = "small".into();
        let ai: AiState = Arc::new(Mutex::new(ai));
        let say = |voice: &str, text: &str, name: &str| {
            let path = dir.join(name);
            let ok = std::process::Command::new("/usr/bin/say")
                .args(["-v", voice, "-o"])
                .arg(&path)
                .arg(text)
                .status()
                .unwrap()
                .success();
            assert!(ok, "say failed for {voice}");
            std::fs::read(path).unwrap()
        };
        let english = say(
            "Samantha",
            "Please book a table for four people on Friday evening.",
            "en.aiff",
        );
        let done = transcribe_audio(&ai, &english, "aiff", None).unwrap();
        let said = done["segments"][0]["text"].as_str().unwrap().to_lowercase();
        println!("english: {said}");
        assert!(said.contains("table") && said.contains("friday"), "{said}");
        let french = say(
            "Thomas",
            "Bonjour, je voudrais réserver une table pour demain soir.",
            "fr.aiff",
        );
        let done = transcribe_audio(&ai, &french, "aiff", Some("fr")).unwrap();
        let said = done["segments"][0]["text"].as_str().unwrap().to_lowercase();
        println!("french: {said}");
        assert!(said.contains("table") && said.contains("demain"), "{said}");
        // Silence gives no text instead of invented words.
        let mut silent = tone_wav(16_000, 2);
        silent[44..].fill(0);
        let none = transcribe_audio(&ai, &silent, "wav", None).unwrap();
        assert_eq!(none["segments"].as_array().unwrap().len(), 0);
        let _ = std::fs::remove_dir_all(dir);
    }

    /// 40 silent MPEG-1 Layer III frames (128 kbps, 44.1 kHz): about one second.
    fn silent_mp3() -> Vec<u8> {
        let mut out = Vec::new();
        for _ in 0..40 {
            let mut frame = vec![0u8; 417];
            frame[..4].copy_from_slice(&[0xFF, 0xFB, 0x90, 0x64]);
            out.extend_from_slice(&frame);
        }
        out
    }

    #[cfg(target_os = "macos")]
    #[test]
    fn an_mp3_voicemail_is_decoded_by_the_system() {
        let dir = temp_dir();
        let samples = decode_audio(&dir, &silent_mp3(), "mp3").unwrap();
        // 40 frames of 1152 samples at 44.1 kHz, as 16 kHz samples: about 16 700.
        assert!(
            (12_000..22_000).contains(&samples.len()),
            "{}",
            samples.len()
        );
        assert!(wav::rms(&samples) < SILENT_RMS, "silent audio stays silent");
        let _ = std::fs::remove_dir_all(dir);
    }

    /// Runs real media through the real pipeline, on this computer only (no AI service is called):
    /// a voicemail file and a call recording with separate "you" and "caller" tracks.
    /// `YF_SPEECH_MODEL_DIR=<folder with ggml-small.bin> YF_VM_FILE=<voicemail.wav>
    ///  YF_REC_DIR=<call-recordings folder> YF_REC_ID=<recording id>
    ///  cargo test --features whisper -- --ignored real_media --nocapture`
    #[cfg(feature = "whisper")]
    #[test]
    #[ignore]
    fn real_media_goes_through_transcription_search_and_stats() {
        let var = |name: &str| std::env::var(name).unwrap_or_else(|_| panic!("set {name}"));
        let dir = temp_dir();
        std::fs::create_dir_all(dir.join("ai-models")).unwrap();
        std::os::unix::fs::symlink(
            PathBuf::from(var("YF_SPEECH_MODEL_DIR")).join("ggml-small.bin"),
            dir.join("ai-models/ggml-small.bin"),
        )
        .unwrap();
        let model = models::find("small").unwrap();
        let mut store = SqliteCallHistory::open(&dir.join("history.sqlite3")).unwrap();
        let empty_notes = |summary: &str| {
            notes::parse_response(&json!({"stop_reason": "tool_use", "content": [{
                "type": "tool_use", "name": "record_call_notes", "id": "t", "input": {
                    "summary": summary, "outcome": "", "actionItems": [], "decisions": [],
                    "followUp": {"subject": "", "body": ""}, "sentiment": "neutral",
                    "sentimentScore": 0, "topics": [], "coaching": [], "urgency": "low"}}]}))
            .unwrap()
        };

        // 1. A voicemail, as the PBX stores it.
        let voicemail = PathBuf::from(var("YF_VM_FILE"));
        let started = std::time::Instant::now();
        let segments = transcribe_voicemail(&dir, model, &voicemail).unwrap();
        println!(
            "voicemail: {} segment(s) in {:?}",
            segments.len(),
            started.elapsed()
        );
        for s in &segments {
            println!("  [{}-{} ms] {}", s.start_ms, s.end_ms, s.text);
        }
        assert!(!segments.is_empty(), "no speech found in the voicemail");
        assert!(
            segments
                .iter()
                .all(|s| s.speaker == transcript::Speaker::Them)
        );
        let text = search_text(&segments, &empty_notes("Notes for the search test."));
        store
            .ai_save("vm:test", "voicemail", "[]", "{}", "{}", "small", &text, 1)
            .unwrap();
        let word = text
            .split_whitespace()
            .map(|w| w.trim_matches(|c: char| !c.is_alphanumeric()))
            .find(|w| w.len() >= 5)
            .expect("a searchable word")
            .to_lowercase();
        let hits = store.ai_search(&word, 10).unwrap();
        println!("search for {word:?}: {} hit(s)", hits.len());
        assert!(
            hits.iter()
                .any(|h| h.item_id == "vm:test" && h.source == "voicemail")
        );

        // 2. A two-speaker call recording.
        let id = var("YF_REC_ID");
        let recordings = dir.join("call-recordings");
        std::fs::create_dir_all(&recordings).unwrap();
        for suffix in [".you.wav", ".them.wav", ".wav"] {
            std::fs::copy(
                PathBuf::from(var("YF_REC_DIR")).join(format!("{id}{suffix}")),
                recordings.join(format!("{id}{suffix}")),
            )
            .unwrap();
        }
        let started = std::time::Instant::now();
        let segments = transcribe(&dir, model, &id).unwrap();
        let stats = transcript::talk_stats(&segments);
        println!(
            "recording: {} segment(s) in {:?}; you {:?}%, turns {}, interruptions {}",
            segments.len(),
            started.elapsed(),
            stats.you_percent,
            stats.turns,
            stats.interruptions
        );
        println!("{}", transcript::plain_text(&segments));
        assert!(!segments.is_empty(), "no speech found in the recording");
        assert!(
            segments.windows(2).all(|w| w[0].start_ms <= w[1].start_ms),
            "in time order"
        );
        let text = search_text(&segments, &empty_notes("Notes for the search test."));
        store
            .ai_save("call:test", "call", "[]", "{}", "{}", "small", &text, 2)
            .unwrap();
        let word = text
            .split_whitespace()
            .map(|w| w.trim_matches(|c: char| !c.is_alphanumeric()))
            .rfind(|w| w.len() >= 5)
            .expect("a searchable word")
            .to_lowercase();
        let hits = store.ai_search(&word, 10).unwrap();
        println!("search for {word:?}: {} hit(s)", hits.len());
        assert!(hits.iter().any(|h| h.item_id == "call:test"));
        let _ = std::fs::remove_dir_all(dir);
    }

    /// A two-person dialogue made with two synthetic voices, one per track, through the real
    /// two-track pipeline: transcription, speaker order, talk statistics and search.
    /// `YF_SPEECH_MODEL_DIR=<folder with ggml-small.bin> cargo test --features whisper --
    ///  --ignored two_speaker --nocapture`
    #[cfg(all(target_os = "macos", feature = "whisper"))]
    #[test]
    #[ignore]
    fn a_two_speaker_dialogue_keeps_who_said_what() {
        let dir = temp_dir();
        std::fs::create_dir_all(dir.join("ai-models")).unwrap();
        std::os::unix::fs::symlink(
            PathBuf::from(std::env::var("YF_SPEECH_MODEL_DIR").expect("model folder"))
                .join("ggml-small.bin"),
            dir.join("ai-models/ggml-small.bin"),
        )
        .unwrap();
        let model = models::find("small").unwrap();
        let speak = |voice: &str, text: &str| -> Vec<f32> {
            let path = dir.join("say.aiff");
            assert!(
                std::process::Command::new("/usr/bin/say")
                    .args(["-v", voice, "-o"])
                    .arg(&path)
                    .arg(text)
                    .status()
                    .unwrap()
                    .success()
            );
            decode_audio(&dir, &std::fs::read(&path).unwrap(), "aiff").unwrap()
        };
        let turns = [
            (
                true,
                "Samantha",
                "Hello, I would like to book a table for four people on Friday evening.",
            ),
            (
                false,
                "Daniel",
                "Of course. What time would you like the reservation?",
            ),
            (
                true,
                "Samantha",
                "Seven thirty, please. My name is Maria Lopez.",
            ),
            (
                false,
                "Daniel",
                "Thank you Maria. Your table is confirmed for Friday at seven thirty.",
            ),
        ];
        let (mut you, mut them) = (Vec::<f32>::new(), Vec::<f32>::new());
        for (is_you, voice, text) in turns {
            let spoken = speak(voice, text);
            let (own, other) = if is_you {
                (&mut you, &mut them)
            } else {
                (&mut them, &mut you)
            };
            own.extend_from_slice(&spoken);
            other.extend(std::iter::repeat_n(0.0, spoken.len()));
            // A short pause between turns on both tracks.
            own.extend(std::iter::repeat_n(0.0, 8_000));
            other.extend(std::iter::repeat_n(0.0, 8_000));
        }
        let to_wav = |samples: &[f32]| -> Vec<u8> {
            let data: Vec<u8> = samples
                .iter()
                .flat_map(|s| ((s.clamp(-1.0, 1.0) * 32767.0) as i16).to_le_bytes())
                .collect();
            let mut out = Vec::new();
            out.extend_from_slice(b"RIFF");
            out.extend_from_slice(&(36 + data.len() as u32).to_le_bytes());
            out.extend_from_slice(b"WAVEfmt ");
            out.extend_from_slice(&16u32.to_le_bytes());
            out.extend_from_slice(&1u16.to_le_bytes());
            out.extend_from_slice(&1u16.to_le_bytes());
            out.extend_from_slice(&16_000u32.to_le_bytes());
            out.extend_from_slice(&32_000u32.to_le_bytes());
            out.extend_from_slice(&2u16.to_le_bytes());
            out.extend_from_slice(&16u16.to_le_bytes());
            out.extend_from_slice(b"data");
            out.extend_from_slice(&(data.len() as u32).to_le_bytes());
            out.extend_from_slice(&data);
            out
        };
        let recordings = dir.join("call-recordings");
        std::fs::create_dir_all(&recordings).unwrap();
        std::fs::write(recordings.join("dialogue.you.wav"), to_wav(&you)).unwrap();
        std::fs::write(recordings.join("dialogue.them.wav"), to_wav(&them)).unwrap();
        let segments = transcribe(&dir, model, "dialogue").unwrap();
        let stats = transcript::talk_stats(&segments);
        for s in &segments {
            println!(
                "  {:?} {}-{} ms {}",
                s.speaker, s.start_ms, s.end_ms, s.text
            );
        }
        println!(
            "you {:?}%, turns {}, interruptions {}",
            stats.you_percent, stats.turns, stats.interruptions
        );
        let said = |who: transcript::Speaker| {
            segments
                .iter()
                .filter(|s| s.speaker == who)
                .map(|s| s.text.to_lowercase())
                .collect::<Vec<_>>()
                .join(" ")
        };
        let (mine, theirs) = (
            said(transcript::Speaker::You),
            said(transcript::Speaker::Them),
        );
        assert!(
            mine.contains("table") && mine.contains("friday") && mine.contains("maria"),
            "{mine}"
        );
        assert!(
            theirs.contains("time") && theirs.contains("confirmed"),
            "{theirs}"
        );
        assert!(
            !mine.contains("confirmed") && !theirs.contains("book a table"),
            "speakers got mixed up"
        );
        assert!(segments.windows(2).all(|w| w[0].start_ms <= w[1].start_ms));
        // Four speaking turns are three switches between the speakers.
        assert_eq!(stats.turns, 3);
        assert!(stats.you_percent.is_some_and(|p| (30..=70).contains(&p)));
        assert_eq!(stats.interruptions, 0);
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn languages_are_codes_or_auto() {
        for ok in ["auto", "en", "fr", "yue"] {
            assert!(valid_language(ok), "{ok}");
        }
        for bad in ["", "e", "english", "EN", "e1", "../"] {
            assert!(!valid_language(bad), "{bad}");
        }
    }

    #[test]
    fn exports_land_in_the_folder_with_safe_unique_names() {
        let dir = temp_dir();
        let body = json!({"segments": [
            {"speaker": "you", "startMs": 0, "endMs": 1500, "text": "Hello"},
            {"speaker": "them", "startMs": 1500, "endMs": 3000, "text": "[BLANK_AUDIO]"},
            {"speaker": "them", "startMs": 1600, "endMs": 3000, "text": "Hi  there"},
        ]})
        .to_string();
        let first =
            export_transcript(&dir, body.as_bytes(), "srt", true, "../../Team call: Q4?").unwrap();
        assert_eq!(first.parent().unwrap(), dir);
        assert_eq!(first.file_name().unwrap(), "Team call- Q4.srt");
        let text = std::fs::read_to_string(&first).unwrap();
        assert!(text.contains("You: Hello") && text.contains("Caller: Hi there"));
        assert!(!text.contains("BLANK_AUDIO"));
        let second =
            export_transcript(&dir, body.as_bytes(), "srt", true, "../../Team call: Q4?").unwrap();
        assert_eq!(second.file_name().unwrap(), "Team call- Q4 (2).srt");
        assert!(export_transcript(&dir, body.as_bytes(), "exe", false, "x").is_err());
        assert!(export_transcript(&dir, b"{}", "txt", false, "x").is_err());
        let empty = json!({"segments": []}).to_string();
        assert!(export_transcript(&dir, empty.as_bytes(), "txt", false, "x").is_err());
        assert_eq!(safe_file_stem("   "), "transcript");
        assert_eq!(safe_file_stem(&"é".repeat(100)).chars().count(), 60);
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn only_one_transcription_runs_at_a_time() {
        let first = TranscribeGuard::take().unwrap();
        assert!(TranscribeGuard::take().is_err());
        drop(first);
        assert!(TranscribeGuard::take().is_ok());
    }

    #[test]
    fn insights_total_sentiment_topics_and_talk_share() {
        let record = |id: &str, sentiment: &str, score: i32, share: u8, topics: &[&str]| {
            yeyofone_platform::ai_notes::AiRecord {
                item_id: id.into(),
                source: "call".into(),
                status: "done".into(),
                error: None,
                transcript: None,
                stats: Some(json!({ "youMs": 1, "themMs": 1, "youPercent": share, "longestYouMs": 1, "interruptions": 1, "turns": 2 }).to_string()),
                notes: Some(json!({
                    "summary": "s", "outcome": "o", "actionItems": [{ "text": "a", "owner": "you", "due": null }],
                    "decisions": [], "followUp": { "subject": "", "body": "" }, "sentiment": sentiment,
                    "sentimentScore": score, "topics": topics, "coaching": [{ "tip": "Pause more", "why": "w" }], "urgency": "normal"
                }).to_string()),
                model: None,
                updated_at_ms: 0,
            }
        };
        let totals = insights(&[
            record("a", "positive", 60, 40, &["Billing", "Shipping"]),
            record("b", "negative", -20, 60, &["billing"]),
        ]);
        assert_eq!(totals["calls"], 2);
        assert_eq!(totals["averageSentiment"], 20);
        assert_eq!(totals["averageTalkShare"], 50);
        assert_eq!(totals["actionItems"], 2);
        assert_eq!(
            totals["topics"][0],
            json!({ "topic": "Billing", "calls": 2 })
        );
        assert_eq!(totals["sentiment"]["negative"], 1);
        assert_eq!(totals["coaching"].as_array().unwrap().len(), 2);
        assert_eq!(insights(&[])["averageSentiment"], Value::Null);
    }
}
