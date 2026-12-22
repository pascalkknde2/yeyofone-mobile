//! The FusionPBX add-on (`pbx/yeyofone/api.php`): live calls for managers and voicemail for
//! transcripts. The add-on URL is a setting; the user's FusionPBX API key and the eavesdrop PIN
//! live in the operating system's secure credential store and never reach the WebView.

use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::{
    path::{Path, PathBuf},
    sync::{Arc, Mutex},
    time::Duration,
};
use zeroize::Zeroizing;

pub type PbxState = Arc<Mutex<Pbx>>;

const SERVICE: &str = "com.yeyofone.desktop.pbx";
const KEY_ACCOUNT: &str = "fusionpbx-api-key";
const PIN_ACCOUNT: &str = "eavesdrop-pin";
const API_PATH: &str = "/app/yeyofone/api.php";
const MAX_AUDIO: u64 = 50 * 1024 * 1024;

#[derive(Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Config {
    url: String,
}

/// What the add-on reports about the signed-in FusionPBX user.
#[derive(Clone, Default, Serialize, Deserialize, PartialEq, Debug)]
#[serde(rename_all = "camelCase")]
pub struct Me {
    pub domain: String,
    pub extensions: Vec<String>,
    pub live_calls: bool,
    pub voicemail: bool,
    #[serde(default)]
    pub voicemail_delete: bool,
    #[serde(default)]
    pub ring_groups: bool,
    #[serde(default)]
    pub ring_group_edit: bool,
    #[serde(default)]
    pub queues: bool,
    #[serde(default)]
    pub fax: bool,
    #[serde(default)]
    pub hot_desk: bool,
    #[serde(default)]
    pub forwarding: bool,
}

#[derive(Clone, Serialize, Deserialize, PartialEq, Debug)]
#[serde(rename_all = "camelCase")]
pub struct Voicemail {
    pub uuid: String,
    pub mailbox: String,
    pub created_epoch: i64,
    pub caller_name: String,
    pub caller_number: String,
    pub seconds: u64,
    pub status: String,
}

pub struct Pbx {
    dir: PathBuf,
    config: Config,
    me: Option<Me>,
    last_error: Option<String>,
}

fn secret_read(account: &str) -> Result<Zeroizing<String>, String> {
    #[cfg(any(target_os = "macos", target_os = "linux"))]
    {
        keyring::Entry::new(SERVICE, account)
            .and_then(|entry| entry.get_password())
            .map(Zeroizing::new)
            .map_err(|_| "Not set up yet.".into())
    }
    #[cfg(not(any(target_os = "macos", target_os = "linux")))]
    {
        let _ = account;
        Err("Secure credential storage is unavailable on this platform.".into())
    }
}

fn secret_write(account: &str, value: Option<&str>) -> Result<(), String> {
    #[cfg(any(target_os = "macos", target_os = "linux"))]
    {
        let entry = keyring::Entry::new(SERVICE, account)
            .map_err(|_| "Secure credential store unavailable.".to_string())?;
        match value {
            Some(value) => entry
                .set_password(value)
                .map_err(|_| "Could not save the credential securely.".into()),
            None => match entry.delete_credential() {
                Ok(()) | Err(keyring::Error::NoEntry) => Ok(()),
                Err(_) => Err("Could not remove the saved credential.".into()),
            },
        }
    }
    #[cfg(not(any(target_os = "macos", target_os = "linux")))]
    {
        let _ = (account, value);
        Err("Secure credential storage is unavailable on this platform.".into())
    }
}

/// The add-on's address: `https://<pbx>/app/yeyofone/api.php`, from either that URL or the
/// PBX's own address.
pub fn normalize_url(value: &str) -> Result<String, String> {
    let mut url =
        reqwest::Url::parse(value.trim()).map_err(|_| "Enter your PBX's HTTPS address.")?;
    if url.scheme() != "https"
        || url.host_str().is_none()
        || !url.username().is_empty()
        || url.password().is_some()
        || url.query().is_some()
        || url.fragment().is_some()
    {
        return Err("Use your PBX's HTTPS address, without a login, query or fragment.".into());
    }
    match url.path() {
        "" | "/" => url.set_path(API_PATH),
        API_PATH => {}
        _ => return Err("Use the PBX address, or its /app/yeyofone/api.php page.".into()),
    }
    Ok(url.to_string())
}

/// FusionPBX API keys are long random strings; FusionPBX itself ignores keys of 30 characters
/// or fewer.
pub fn validate_api_key(key: &str) -> Result<&str, String> {
    let key = key.trim();
    if !(31..=128).contains(&key.len())
        || !key
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    {
        return Err("That doesn't look like a FusionPBX API key.".into());
    }
    Ok(key)
}

pub fn validate_pin(pin: &str) -> Result<&str, String> {
    let pin = pin.trim();
    if !(3..=12).contains(&pin.len()) || !pin.bytes().all(|b| b.is_ascii_digit()) {
        return Err("The eavesdrop PIN is 3 to 12 digits.".into());
    }
    Ok(pin)
}

fn valid_uuid(value: &str) -> bool {
    value.len() == 36
        && value.bytes().enumerate().all(|(i, b)| {
            if [8, 13, 18, 23].contains(&i) {
                b == b'-'
            } else {
                b.is_ascii_hexdigit()
            }
        })
}

/// What a scheduled meeting is made of, as sent to the PBX.
#[derive(Debug, Default, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MeetingDraft {
    pub id: Option<String>,
    pub title: String,
    pub room: String,
    pub start: i64,
    #[serde(default)]
    pub invited: Vec<String>,
    #[serde(default)]
    pub guests: Vec<String>,
}

/// One place a ring group rings: after `delay` seconds, for `timeout` seconds.
#[derive(Debug, Clone, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RingDestination {
    pub number: String,
    pub delay: u32,
    pub timeout: u32,
    pub enabled: bool,
}

/// How a ring group rings its destinations.
pub const RING_STRATEGIES: [&str; 5] = [
    "simultaneous",
    "sequence",
    "enterprise",
    "rollover",
    "random",
];

/// The destinations as the add-on takes them: `number:delay:timeout:enabled`, joined by commas.
fn ring_destinations(list: &[RingDestination]) -> Result<String, String> {
    if list.len() > 30 {
        return Err("A ring group can have up to 30 destinations.".into());
    }
    let mut seen = std::collections::HashSet::new();
    let mut parts = Vec::new();
    for d in list {
        let number = d.number.trim();
        let digits = !number.is_empty()
            && number.len() <= 32
            && number
                .bytes()
                .all(|b| b.is_ascii_digit() || b"*#+".contains(&b));
        if !digits {
            return Err("A destination is a number or extension (digits, *, # or +).".into());
        }
        if d.delay > 300 || !(5..=300).contains(&d.timeout) {
            return Err("Delay is 0 to 300 seconds and ring time is 5 to 300 seconds.".into());
        }
        if !seen.insert(number.to_string()) {
            return Err("Each destination can be listed only once.".into());
        }
        parts.push(format!("{number}:{}:{}:{}", d.delay, d.timeout, d.enabled));
    }
    Ok(parts.join(","))
}

/// A plain email address: one `@`, a dot in the domain, no spaces or separators.
fn valid_email(value: &str) -> bool {
    let Some((local, domain)) = value.split_once('@') else {
        return false;
    };
    value.len() <= 80
        && !local.is_empty()
        && domain.contains('.')
        && !domain.starts_with('.')
        && !domain.ends_with('.')
        && !domain.contains('@')
        && value
            .bytes()
            .all(|b| b.is_ascii_graphic() && !b",;<>()\\\"".contains(&b))
}

/// A desk to ring: an extension or phone number, with `*` for feature codes.
/// The file type of a voicemail's audio, from its first bytes: `wav` (RIFF) or `mp3` (an ID3 tag
/// or an MPEG audio frame).
fn audio_kind(body: &[u8]) -> Option<&'static str> {
    match body {
        [b'R', b'I', b'F', b'F', ..] => Some("wav"),
        [b'I', b'D', b'3', ..] => Some("mp3"),
        // An MPEG audio frame starts with eleven set bits.
        [0xFF, second, ..] if second & 0xE0 == 0xE0 => Some("mp3"),
        _ => None,
    }
}

/// Whether `value` can be an extension name: letters, digits and `* # + . _ -`, 1 to 32 long.
fn valid_extension(value: &str) -> bool {
    (1..=32).contains(&value.len())
        && value
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"*#+._-".contains(&b))
}

/// A forwarding destination: a number, extension or feature code, with an optional leading `+`.
pub fn valid_destination(value: &str) -> bool {
    let digits = value.strip_prefix('+').unwrap_or(value);
    (2..=32).contains(&digits.len()) && digits.bytes().all(|b| b.is_ascii_digit() || b == b'*')
}

/// Checks a forwarding change before it is sent, so nothing odd reaches the PBX.
fn check_forwarding<'a>(
    extension: &'a str,
    kind: &'a str,
    destination: &'a str,
    ring_seconds: Option<u32>,
) -> Result<(&'a str, &'a str, &'a str, Option<u32>), String> {
    if !valid_extension(extension) {
        return Err("Invalid extension.".into());
    }
    if !["all", "busy", "no_answer", "unreachable"].contains(&kind) {
        return Err("Unknown forwarding rule.".into());
    }
    if !destination.is_empty() && !valid_destination(destination) {
        return Err(
            "Enter a number or extension: digits only, with an optional + at the start.".into(),
        );
    }
    if destination == extension {
        return Err("A call can't be forwarded to the extension itself.".into());
    }
    match ring_seconds {
        Some(s) if kind != "no_answer" || !(5..=120).contains(&s) => {
            Err("Ring time must be 5 to 120 seconds, and applies to no-answer only.".into())
        }
        other => Ok((extension, kind, destination, other)),
    }
}

pub fn valid_desk(desk: &str) -> bool {
    (2..=32).contains(&desk.len()) && desk.bytes().all(|b| b.is_ascii_digit() || b == b'*')
}

fn bounded(value: &Value, key: &str, max: usize) -> String {
    value
        .get(key)
        .and_then(Value::as_str)
        .unwrap_or("")
        .chars()
        .filter(|c| !c.is_control())
        .take(max)
        .collect()
}

/// Reads the add-on's `{ "version": 1, "data": … }` reply. FusionPBX answers a rejected API key
/// with its HTML login page, which shows up here as not-JSON.
fn data_of(status: u16, body: &[u8]) -> Result<Value, String> {
    let reply: Value = serde_json::from_slice(body).map_err(|_| {
        if status == 404 {
            "The YeyoFone add-on isn't installed on the PBX.".to_string()
        } else {
            "The PBX didn't accept the API key.".to_string()
        }
    })?;
    if reply.get("version").and_then(Value::as_i64) != Some(1) {
        return Err("The PBX add-on is a different version; reinstall it.".into());
    }
    let data = reply.get("data").cloned().unwrap_or(Value::Null);
    match (status, data.get("error").and_then(Value::as_str)) {
        (200, None) => Ok(data),
        (_, Some("permission")) => {
            Err("Your FusionPBX user doesn't have permission for this.".into())
        }
        (_, Some("not_found" | "audio_missing")) => {
            Err("That voicemail is no longer on the PBX.".into())
        }
        (_, Some("meetings_not_set_up")) => {
            Err("Video meetings aren't set up on your PBX yet.".into())
        }
        (_, Some("invalid_room")) => Err(ROOM_RULE.into()),
        (_, Some("unknown_action")) => Err("The PBX add-on is out of date; reinstall it.".into()),
        (_, Some("switch_unavailable")) => Err("The PBX's switch isn't responding.".into()),
        _ => Err("The PBX request failed.".into()),
    }
}

pub fn parse_me(data: &Value) -> Me {
    Me {
        domain: bounded(data, "domain", 255),
        extensions: data
            .get("extensions")
            .and_then(Value::as_array)
            .map(|list| {
                list.iter()
                    .filter_map(Value::as_str)
                    .take(50)
                    .map(|e| e.chars().take(32).collect())
                    .collect()
            })
            .unwrap_or_default(),
        live_calls: data.get("liveCalls").and_then(Value::as_bool) == Some(true),
        voicemail: flag(data, "voicemail"),
        voicemail_delete: flag(data, "voicemailDelete"),
        ring_groups: flag(data, "ringGroups"),
        ring_group_edit: flag(data, "ringGroupEdit"),
        queues: flag(data, "queues"),
        fax: flag(data, "fax"),
        hot_desk: flag(data, "hotDesk"),
        forwarding: flag(data, "forwarding"),
    }
}

fn flag(data: &Value, key: &str) -> bool {
    data.get(key).and_then(Value::as_bool) == Some(true)
}

const ROOM_RULE: &str = "A room name is up to 40 letters, numbers, spaces, - or _.";

/// A room name as the add-on accepts it: it starts with a letter or number.
pub fn valid_room(value: &str) -> Result<&str, String> {
    let room = value.trim();
    let ok = room.chars().next().is_some_and(char::is_alphanumeric)
        && room.chars().count() <= 40
        && room
            .chars()
            .all(|c| c.is_alphanumeric() || c == ' ' || c == '-' || c == '_');
    if ok { Ok(room) } else { Err(ROOM_RULE.into()) }
}

/// The room in a `yeyofone://meeting/<room>` link, or None when it is not a usable room.
pub fn meeting_room_from_url(url: &str) -> Option<String> {
    const PREFIX: &str = "yeyofone://meeting/";
    if url.len() < PREFIX.len() || !url.is_char_boundary(PREFIX.len()) {
        return None;
    }
    let (head, rest) = url.split_at(PREFIX.len());
    if !head.eq_ignore_ascii_case(PREFIX) {
        return None;
    }
    let raw = rest.split(['?', '#']).next().unwrap_or_default();
    let mut bytes = Vec::with_capacity(raw.len());
    let mut chars = raw.bytes();
    while let Some(b) = chars.next() {
        if b == b'%' {
            let hi = (chars.next()? as char).to_digit(16)?;
            let lo = (chars.next()? as char).to_digit(16)?;
            bytes.push((hi * 16 + lo) as u8);
        } else {
            bytes.push(b);
        }
    }
    let decoded = String::from_utf8(bytes).ok()?;
    if decoded.chars().any(char::is_control) {
        return None;
    }
    valid_room(&decoded).ok().map(|room| room.to_lowercase())
}

/// The add-on's meeting pass. The meeting server must be reached over TLS (or be on this
/// computer, for testing), and only the fields the app uses are passed on.
pub fn parse_meeting(data: &Value) -> Result<Value, String> {
    let url = data.get("url").and_then(Value::as_str).unwrap_or("");
    let token = data.get("token").and_then(Value::as_str).unwrap_or("");
    let secure = reqwest::Url::parse(url).is_ok_and(|u| {
        u.scheme() == "wss"
            || (u.scheme() == "ws" && matches!(u.host_str(), Some("127.0.0.1" | "localhost")))
    });
    let jwt = token.len() <= 4096
        && token.split('.').count() == 3
        && token
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"-_.".contains(&b));
    if !secure || url.len() > 255 || !jwt {
        return Err("The PBX sent an invalid meeting pass.".into());
    }
    Ok(json!({ "url": url, "token": token, "room": bounded(data, "room", 40) }))
}

/// Standard base64, for handing a fax to the WebView as a download.
pub fn base64(bytes: &[u8]) -> String {
    const T: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for chunk in bytes.chunks(3) {
        let n = (u32::from(chunk[0]) << 16)
            | (u32::from(*chunk.get(1).unwrap_or(&0)) << 8)
            | u32::from(*chunk.get(2).unwrap_or(&0));
        for i in 0..4 {
            if i <= chunk.len() {
                out.push(T[((n >> (18 - 6 * i)) & 63) as usize] as char);
            } else {
                out.push('=');
            }
        }
    }
    out
}

/// A reply from the add-on, bounded before it reaches the WebView: text is capped and stripped
/// of control characters, lists are capped, and nesting stops at five levels.
pub fn clean(value: &Value, depth: u8) -> Value {
    match value {
        Value::String(s) => {
            Value::String(s.chars().filter(|c| !c.is_control()).take(200).collect())
        }
        Value::Array(list) if depth < 5 => Value::Array(
            list.iter()
                .take(2000)
                .map(|v| clean(v, depth + 1))
                .collect(),
        ),
        Value::Object(map) if depth < 5 => Value::Object(
            map.iter()
                .take(40)
                .map(|(k, v)| (k.chars().take(40).collect(), clean(v, depth + 1)))
                .collect(),
        ),
        Value::Array(_) | Value::Object(_) => Value::Null,
        other => other.clone(),
    }
}

/// The add-on actions the app may call beyond live calls and voicemail listing, with the form
/// fields each takes. Anything else is refused before a request is made.
fn feature_fields(action: &str) -> Option<&'static [&'static str]> {
    match action {
        "ring_groups" | "queues" | "faxes" => Some(&[]),
        "ring_group_toggle" => Some(&["uuid", "enabled"]),
        "agent_status" | "voicemail_mark" => Some(&["uuid", "status"]),
        "voicemail_delete" | "fax_file" => Some(&["uuid"]),
        "hot_desk" | "forwarding" => Some(&[]),
        "hot_desk_sign_in" => Some(&["extension", "desk"]),
        "hot_desk_sign_out" => Some(&["extension"]),
        _ => None,
    }
}

pub fn parse_voicemails(data: &Value) -> Vec<Voicemail> {
    data.as_array()
        .map(|list| {
            list.iter()
                .filter_map(|v| {
                    let uuid = bounded(v, "uuid", 36);
                    valid_uuid(&uuid).then(|| Voicemail {
                        uuid,
                        mailbox: bounded(v, "mailbox", 32),
                        created_epoch: v.get("createdEpoch").and_then(Value::as_i64).unwrap_or(0),
                        caller_name: bounded(v, "callerName", 80),
                        caller_number: bounded(v, "callerNumber", 40),
                        seconds: v.get("seconds").and_then(Value::as_u64).unwrap_or(0),
                        status: bounded(v, "status", 20),
                    })
                })
                .take(200)
                .collect()
        })
        .unwrap_or_default()
}

/// Live call legs, bounded and stripped to what the Live calls panel shows.
pub fn parse_live_calls(data: &Value) -> Value {
    Value::Array(
        data.as_array()
            .map(|list| {
                list.iter()
                    .take(500)
                    .map(|c| {
                        json!({
                            "uuid": bounded(c, "uuid", 64),
                            "callUuid": bounded(c, "callUuid", 64),
                            "extension": bounded(c, "extension", 32),
                            "direction": bounded(c, "direction", 16),
                            "state": bounded(c, "state", 24),
                            "createdEpoch": c.get("createdEpoch").and_then(Value::as_i64).unwrap_or(0),
                            "callerName": bounded(c, "callerName", 80),
                            "callerNumber": bounded(c, "callerNumber", 40),
                            "destination": bounded(c, "destination", 40),
                            "calleeName": bounded(c, "calleeName", 80),
                            "calleeNumber": bounded(c, "calleeNumber", 40),
                        })
                    })
                    .collect()
            })
            .unwrap_or_default(),
    )
}

impl Pbx {
    pub fn open(dir: PathBuf) -> Self {
        let config = std::fs::read(dir.join("pbx-settings.json"))
            .ok()
            .and_then(|b| serde_json::from_slice::<Config>(&b).ok())
            .filter(|c| normalize_url(&c.url).is_ok())
            .unwrap_or_default();
        Self {
            dir,
            config,
            me: None,
            last_error: None,
        }
    }

    pub fn configured(&self) -> bool {
        !self.config.url.is_empty() && secret_read(KEY_ACCOUNT).is_ok()
    }

    pub fn status(&self) -> Value {
        json!({
            "url": self.config.url,
            "configured": self.configured(),
            "hasPin": secret_read(PIN_ACCOUNT).is_ok(),
            "me": self.me,
            "lastError": self.last_error,
        })
    }

    fn save(&self) -> Result<(), String> {
        let bytes =
            serde_json::to_vec_pretty(&self.config).map_err(|_| "Could not save PBX settings.")?;
        let temp = self.dir.join("pbx-settings.json.partial");
        std::fs::write(&temp, bytes)
            .and_then(|_| std::fs::rename(&temp, self.dir.join("pbx-settings.json")))
            .map_err(|_| "Could not save PBX settings.".into())
    }

    /// One POST to the add-on with the stored key; returns the raw response.
    fn post(url: &str, key: &str, form: &[(&str, &str)]) -> Result<(u16, Vec<u8>), String> {
        let client = reqwest::blocking::Client::builder()
            .connect_timeout(Duration::from_secs(10))
            .timeout(Duration::from_secs(60))
            .redirect(reqwest::redirect::Policy::none())
            .build()
            .map_err(|_| "The PBX request couldn't start.")?;
        let mut fields: Vec<(&str, &str)> = vec![("key", key)];
        fields.extend_from_slice(form);
        let response = client
            .post(url)
            .form(&fields)
            .send()
            .map_err(|_| "Couldn't reach the PBX.")?;
        let status = response.status().as_u16();
        if (300..400).contains(&status) {
            // FusionPBX redirects to its login page when the key is wrong.
            return Err("The PBX didn't accept the API key.".into());
        }
        let length = response.content_length().unwrap_or(0);
        if length > MAX_AUDIO {
            return Err("The PBX reply was too large.".into());
        }
        let bytes = response
            .bytes()
            .map_err(|_| "The PBX reply couldn't be read.")?;
        if bytes.len() as u64 > MAX_AUDIO {
            return Err("The PBX reply was too large.".into());
        }
        Ok((status, bytes.to_vec()))
    }

    fn request(&self, form: &[(&str, &str)]) -> Result<Value, String> {
        if self.config.url.is_empty() {
            return Err("Connect your PBX in Settings › AI assistant first.".into());
        }
        let key = secret_read(KEY_ACCOUNT)
            .map_err(|_| "Add your FusionPBX API key in Settings › AI assistant.")?;
        let (status, body) = Self::post(&self.config.url, &key, form)?;
        data_of(status, &body)
    }

    /// Saves the add-on URL and API key after checking them against the PBX.
    pub fn connect(&mut self, url: &str, key: &str) -> Result<(), String> {
        let url = normalize_url(url)?;
        let key = validate_api_key(key)?;
        let (status, body) = Self::post(&url, key, &[("action", "me")])?;
        let me = parse_me(&data_of(status, &body)?);
        secret_write(KEY_ACCOUNT, Some(key))?;
        self.config.url = url;
        self.save()?;
        self.me = Some(me);
        self.last_error = None;
        Ok(())
    }

    pub fn disconnect(&mut self) -> Result<(), String> {
        secret_write(KEY_ACCOUNT, None)?;
        self.config.url.clear();
        self.me = None;
        self.save()
    }

    pub fn refresh_me(&mut self) -> Result<(), String> {
        let me = parse_me(&self.request(&[("action", "me")])?);
        self.me = Some(me);
        Ok(())
    }

    pub fn set_pin(&self, pin: Option<&str>) -> Result<(), String> {
        match pin {
            Some(pin) => secret_write(PIN_ACCOUNT, Some(validate_pin(pin)?)),
            None => secret_write(PIN_ACCOUNT, None),
        }
    }

    pub fn live_calls(&self) -> Result<Value, String> {
        Ok(parse_live_calls(
            &self.request(&[("action", "live_calls")])?,
        ))
    }

    pub fn voicemails(&self) -> Result<Vec<Voicemail>, String> {
        Ok(parse_voicemails(
            &self.request(&[("action", "voicemails")])?,
        ))
    }

    /// Downloads a voicemail's audio once into `voicemails/<uuid>.wav` and returns the path.
    pub fn voicemail_audio(&self, uuid: &str) -> Result<PathBuf, String> {
        if !valid_uuid(uuid) {
            return Err("Invalid voicemail.".into());
        }
        let dir = self.dir.join("voicemails");
        std::fs::create_dir_all(&dir).map_err(|_| "Couldn't save the voicemail.")?;
        // A message already downloaded, whichever format the PBX stores it in.
        for extension in ["wav", "mp3"] {
            let path = dir.join(format!("{uuid}.{extension}"));
            if path.exists() {
                return Ok(path);
            }
        }
        let key = secret_read(KEY_ACCOUNT)
            .map_err(|_| "Add your FusionPBX API key in Settings › AI assistant.")?;
        let (status, body) = Self::post(
            &self.config.url,
            &key,
            &[("action", "voicemail_audio"), ("uuid", uuid)],
        )?;
        let extension = match (status, audio_kind(&body)) {
            (200, Some(extension)) => extension,
            _ => {
                if body.first() == Some(&b'{') {
                    data_of(status, &body)?;
                }
                return Err("The voicemail audio couldn't be downloaded.".into());
            }
        };
        let path = dir.join(format!("{uuid}.{extension}"));
        write_atomically(&path, &body)?;
        Ok(path)
    }

    /// A short-lived pass into a video meeting room. `device` tells this computer apart from the
    /// user's other devices in the same room.
    pub fn meeting_token(&self, room: &str, device: &str) -> Result<Value, String> {
        let room = valid_room(room)?;
        if !(8..=64).contains(&device.len())
            || !device
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'-')
        {
            return Err("Invalid device.".into());
        }
        parse_meeting(&self.request(&[
            ("action", "meeting_token"),
            ("room", room),
            ("device", device),
        ])?)
    }

    /// The domain's other extensions, with names, to invite to a meeting.
    pub fn colleagues(&self) -> Result<Value, String> {
        self.request(&[("action", "colleagues")])
    }

    /// The scheduled meetings this user hosts or is invited to.
    pub fn meetings(&self) -> Result<Value, String> {
        self.request(&[("action", "meetings")])
    }

    /// Creates a scheduled meeting, or changes one's own when `id` is given. `start` is a Unix
    /// time, or 0 for a meeting that starts right away.
    pub fn meeting_save(&self, meeting: &MeetingDraft) -> Result<Value, String> {
        let room = valid_room(&meeting.room)?;
        let title = meeting.title.trim();
        if title.is_empty() || title.chars().count() > 60 {
            return Err("Give the meeting a title of up to 60 characters.".into());
        }
        if !(0..=4_102_444_800).contains(&meeting.start) {
            return Err("Invalid meeting time.".into());
        }
        let id = meeting.id.as_deref().unwrap_or_default();
        if !id.is_empty() && !(id.len() == 16 && id.bytes().all(|b| b.is_ascii_hexdigit())) {
            return Err("Invalid meeting.".into());
        }
        if meeting.invited.len() > 30 || !meeting.invited.iter().all(|e| valid_extension(e)) {
            return Err("Invalid colleague.".into());
        }
        if meeting.guests.len() > 20 || !meeting.guests.iter().all(|e| valid_email(e)) {
            return Err("Invalid email address.".into());
        }
        let start = meeting.start.to_string();
        let invited = meeting.invited.join(",");
        let guests = meeting.guests.join(",");
        self.request(&[
            ("action", "meeting_save"),
            ("id", id),
            ("title", title),
            ("room", room),
            ("start", &start),
            ("invited", &invited),
            ("guests", &guests),
        ])
    }

    /// Deletes one of one's own scheduled meetings.
    pub fn meeting_delete(&self, id: &str) -> Result<Value, String> {
        if !(id.len() == 16 && id.bytes().all(|b| b.is_ascii_hexdigit())) {
            return Err("Invalid meeting.".into());
        }
        self.request(&[("action", "meeting_delete"), ("id", id)])
    }

    /// One of the management actions (ring groups, queues, agents, fax, voicemail changes).
    pub fn feature(
        &self,
        action: &str,
        uuid: Option<&str>,
        value: Option<&str>,
        extension: Option<&str>,
        desk: Option<&str>,
    ) -> Result<Value, String> {
        let fields = feature_fields(action).ok_or("Unknown PBX action.")?;
        let mut form: Vec<(&str, &str)> = vec![("action", action)];
        for field in fields {
            match *field {
                "uuid" => {
                    let uuid = uuid.unwrap_or_default();
                    if !valid_uuid(uuid) {
                        return Err("Invalid item.".into());
                    }
                    form.push(("uuid", uuid));
                }
                "extension" => {
                    let extension = extension.unwrap_or_default();
                    if !valid_extension(extension) {
                        return Err("Invalid extension.".into());
                    }
                    form.push(("extension", extension));
                }
                "desk" => {
                    let desk = desk.unwrap_or_default();
                    if !valid_desk(desk) {
                        return Err("A desk is a number of 2 to 32 digits (or *).".into());
                    }
                    form.push(("desk", desk));
                }
                _ => {
                    let value = value.unwrap_or_default();
                    let allowed: &[&str] = match (action, *field) {
                        ("ring_group_toggle", _) => &["true", "false"],
                        ("agent_status", _) => &["Available", "On Break", "Logged Out"],
                        _ => &["new", "saved"],
                    };
                    if !allowed.contains(&value) {
                        return Err("Invalid value.".into());
                    }
                    form.push((*field, value));
                }
            }
        }
        if action == "fax_file" {
            let key = secret_read(KEY_ACCOUNT)
                .map_err(|_| "Add your FusionPBX API key in Settings › AI assistant.")?;
            let (status, body) = Self::post(&self.config.url, &key, &form)?;
            let mime = match (body.get(0..4), body.get(0..2)) {
                (Some(b"%PDF"), _) => "application/pdf",
                (_, Some(b"II" | b"MM")) => "image/tiff",
                _ => {
                    if body.first() == Some(&b'{') {
                        data_of(status, &body)?;
                    }
                    return Err("The fax couldn't be downloaded.".into());
                }
            };
            if status != 200 || body.len() > 8 * 1024 * 1024 {
                return Err("The fax is too large to open here.".into());
            }
            return Ok(json!({ "mime": mime, "base64": base64(&body) }));
        }
        let data = self.request(&form)?;
        if action == "voicemail_delete" {
            // Drop the downloaded copy and its transcript source too.
            for extension in ["wav", "mp3"] {
                let _ = std::fs::remove_file(
                    self.dir
                        .join("voicemails")
                        .join(format!("{}.{extension}", uuid.unwrap_or_default())),
                );
            }
        }
        Ok(clean(&data, 0))
    }

    /// Sets one forwarding rule of one of the user's extensions. `kind` is `all`, `busy`,
    /// `no_answer` or `unreachable`; an empty destination switches that rule off.
    pub fn forwarding_set(
        &self,
        extension: &str,
        kind: &str,
        destination: &str,
        ring_seconds: Option<u32>,
    ) -> Result<Value, String> {
        let (extension, kind, destination, ring) =
            check_forwarding(extension, kind, destination, ring_seconds)?;
        let ring = ring.map(|s| s.to_string());
        let mut form = vec![
            ("action", "forwarding_set"),
            ("extension", extension),
            ("kind", kind),
            ("destination", destination),
        ];
        if let Some(ring) = ring.as_deref() {
            form.push(("ring_seconds", ring));
        }
        Ok(clean(&self.request(&form)?, 0))
    }

    /// Changes how a ring group rings and replaces its list of destinations.
    pub fn ring_group_save(
        &self,
        uuid: &str,
        strategy: &str,
        destinations: &[RingDestination],
    ) -> Result<Value, String> {
        if !valid_uuid(uuid) {
            return Err("Invalid item.".into());
        }
        if !RING_STRATEGIES.contains(&strategy) {
            return Err("Unknown ring strategy.".into());
        }
        let list = ring_destinations(destinations)?;
        Ok(clean(
            &self.request(&[
                ("action", "ring_group_save"),
                ("uuid", uuid),
                ("strategy", strategy),
                ("destinations", &list),
            ])?,
            0,
        ))
    }

    pub fn set_error(&mut self, error: Option<String>) {
        self.last_error = error;
    }
}

fn write_atomically(path: &Path, bytes: &[u8]) -> Result<(), String> {
    let temp = path.with_extension("partial");
    std::fs::write(&temp, bytes)
        .and_then(|_| std::fs::rename(&temp, path))
        .map_err(|_| "Couldn't save the voicemail.".into())
}

/// Reads the eavesdrop PIN for keying into a Listen / Whisper / Barge call; never leaves Rust.
#[cfg(feature = "native-voip")]
pub fn eavesdrop_pin() -> Result<Zeroizing<String>, String> {
    secret_read(PIN_ACCOUNT).map_err(|_| "Add the eavesdrop PIN in Settings › AI assistant.".into())
}

#[cfg(test)]
mod tests {
    #[test]
    fn meeting_emails_are_plain_addresses() {
        for ok in ["a@b.co", "tim.martin+x@mail.example.org"] {
            assert!(valid_email(ok), "{ok}");
        }
        for bad in [
            "",
            "a@b",
            "@b.co",
            "a@@b.co",
            "a b@c.co",
            "a@b.co,c@d.co",
            "a@.co",
            "a@b.",
            "<a@b.co>",
        ] {
            assert!(!valid_email(bad), "{bad}");
        }
    }

    #[test]
    fn a_meeting_pass_is_checked_before_it_reaches_the_app() {
        let pass = |url: &str, token: &str| {
            super::parse_meeting(&serde_json::json!({"url": url, "token": token, "room": "sales"}))
        };
        assert!(pass("wss://meet.example.com", "a.b.c").is_ok());
        assert!(pass("ws://127.0.0.1:7880", "a.b.c").is_ok());
        assert!(pass("ws://meet.example.com", "a.b.c").is_err());
        assert!(pass("https://meet.example.com", "a.b.c").is_err());
        assert!(pass("wss://meet.example.com", "not a token").is_err());
        assert_eq!(super::valid_room(" Équipe 2 "), Ok("Équipe 2"));
        for room in ["", "-x", "a/b", &"a".repeat(41)] {
            assert!(super::valid_room(room).is_err(), "{room}");
        }
    }

    use super::*;

    #[test]
    fn urls_point_at_the_add_on_over_https() {
        assert_eq!(
            normalize_url("https://sysinfos.co.uk").unwrap(),
            "https://sysinfos.co.uk/app/yeyofone/api.php"
        );
        assert_eq!(
            normalize_url(" https://pbx.example.com/app/yeyofone/api.php ").unwrap(),
            "https://pbx.example.com/app/yeyofone/api.php"
        );
        for bad in [
            "http://pbx.example.com",
            "https://u:p@pbx.example.com",
            "https://pbx.example.com/other",
            "https://pbx.example.com/?key=1",
            "not a url",
        ] {
            assert!(normalize_url(bad).is_err(), "{bad}");
        }
    }

    #[test]
    fn keys_and_pins_are_checked() {
        assert!(validate_api_key(&"a".repeat(40)).is_ok());
        assert!(validate_api_key(&"a".repeat(30)).is_err());
        assert!(validate_api_key("abc def ghi jkl mno pqr stu vwx yz012").is_err());
        assert_eq!(validate_pin(" 1234 ").unwrap(), "1234");
        assert!(
            validate_pin("12").is_err()
                && validate_pin("12a4").is_err()
                && validate_pin(&"1".repeat(13)).is_err()
        );
        assert!(valid_uuid("42bbb3e9-fb79-4959-b270-eabc8b78661a"));
        assert!(!valid_uuid("../../etc/passwd-aaaaaaaaaaaaaaaaaaaaa"));
    }

    #[test]
    fn replies_are_read_and_errors_explained() {
        let ok = br#"{"version":1,"data":{"domain":"d","extensions":["1005",7],"liveCalls":true,"voicemail":false}}"#;
        let me = parse_me(&data_of(200, ok).unwrap());
        assert_eq!(
            me,
            Me {
                domain: "d".into(),
                extensions: vec!["1005".into()],
                live_calls: true,
                voicemail: false,
                ..Me::default()
            }
        );
        assert!(
            data_of(200, b"<html>login</html>")
                .unwrap_err()
                .contains("API key")
        );
        assert!(
            data_of(404, b"<html>404</html>")
                .unwrap_err()
                .contains("isn't installed")
        );
        assert!(
            data_of(403, br#"{"version":1,"data":{"error":"permission"}}"#)
                .unwrap_err()
                .contains("permission")
        );
        assert!(
            data_of(200, br#"{"version":2,"data":{}}"#)
                .unwrap_err()
                .contains("version")
        );
    }

    #[test]
    fn base64_matches_the_standard() {
        assert_eq!(base64(b""), "");
        assert_eq!(base64(b"f"), "Zg==");
        assert_eq!(base64(b"fo"), "Zm8=");
        assert_eq!(base64(b"foo"), "Zm9v");
        assert_eq!(base64(b"foobar"), "Zm9vYmFy");
    }

    #[test]
    fn management_actions_are_a_closed_list() {
        assert_eq!(feature_fields("queues"), Some(&[][..]));
        assert_eq!(
            feature_fields("agent_status"),
            Some(&["uuid", "status"][..])
        );
        for refused in ["live_calls", "voicemails", "me", "drop table", ""] {
            assert!(feature_fields(refused).is_none(), "{refused}");
        }
        let pbx = Pbx::open(std::env::temp_dir());
        assert!(
            pbx.feature("ring_group_toggle", Some("nope"), Some("true"), None, None)
                .is_err()
        );
        assert!(valid_desk("1001") && valid_desk("*97") && !valid_desk("1") && !valid_desk("10a1"));
        for (ext, desk) in [("1005", "x1"), ("bad ext", "1001"), ("", "1001")] {
            assert!(
                pbx.feature("hot_desk_sign_in", None, None, Some(ext), Some(desk))
                    .is_err()
            );
        }
        let id = "42bbb3e9-fb79-4959-b270-eabc8b78661a";
        assert!(
            pbx.feature("ring_group_toggle", Some(id), Some("maybe"), None, None)
                .is_err()
        );
        assert!(
            pbx.feature("agent_status", Some(id), Some("Busy"), None, None)
                .is_err()
        );
        assert!(
            pbx.feature("voicemail_mark", Some(id), Some("deleted"), None, None)
                .is_err()
        );
    }

    #[test]
    fn voicemail_audio_is_told_apart_by_its_first_bytes() {
        assert_eq!(audio_kind(b"RIFF....WAVEfmt "), Some("wav"));
        assert_eq!(audio_kind(b"ID3\x04\x00"), Some("mp3"));
        assert_eq!(audio_kind(&[0xFF, 0xFB, 0x90, 0x64]), Some("mp3"));
        assert_eq!(audio_kind(&[0xFF, 0xF3]), Some("mp3"));
        for not_audio in [
            &b"{\"error\":\"x\"}"[..],
            b"<html>",
            b"",
            b"R",
            &[0xFF],
            &[0xFF, 0x00],
        ] {
            assert_eq!(audio_kind(not_audio), None, "{not_audio:?}");
        }
    }

    #[test]
    fn forwarding_changes_are_checked_before_they_are_sent() {
        for ok in ["1001", "+447700900123", "*97", "0033612345678"] {
            assert!(valid_destination(ok), "{ok}");
        }
        for bad in [
            "",
            "1",
            "+",
            "12a",
            "1 2",
            "+44 77",
            "sip:1001@x",
            &"9".repeat(33),
        ] {
            assert!(!valid_destination(bad), "{bad:?}");
        }
        assert!(check_forwarding("1005", "all", "1001", None).is_ok());
        assert!(
            check_forwarding("1005", "all", "", None).is_ok(),
            "empty switches it off"
        );
        assert!(check_forwarding("1005", "no_answer", "1001", Some(20)).is_ok());
        assert!(check_forwarding("1005", "unreachable", "+4", None).is_err());
        for (ext, kind, dest, ring) in [
            ("bad ext", "all", "1001", None),
            ("", "all", "1001", None),
            ("1005", "everything", "1001", None),
            ("1005", "all", "1005", None),
            ("1005", "all", "10 01", None),
            ("1005", "busy", "1001", Some(20)),
            ("1005", "no_answer", "1001", Some(4)),
            ("1005", "no_answer", "1001", Some(121)),
        ] {
            assert!(
                check_forwarding(ext, kind, dest, ring).is_err(),
                "{ext} {kind} {dest} {ring:?}"
            );
        }
        let pbx = Pbx::open(std::env::temp_dir());
        assert!(pbx.forwarding_set("1005", "all", "10 01", None).is_err());
        assert_eq!(feature_fields("forwarding"), Some(&[][..]));
        // Not connected: a clear message, not a request.
        let error = pbx.forwarding_set("1005", "all", "1001", None).unwrap_err();
        assert!(error.contains("Connect your PBX"), "{error}");
    }

    #[test]
    fn ring_group_edits_are_checked_before_a_request_is_made() {
        let d = |number: &str, delay, timeout, enabled| RingDestination {
            number: number.into(),
            delay,
            timeout,
            enabled,
        };
        assert_eq!(
            ring_destinations(&[d("1001", 0, 30, true), d("+441234567890", 15, 60, false)])
                .unwrap(),
            "1001:0:30:true,+441234567890:15:60:false"
        );
        assert_eq!(ring_destinations(&[]).unwrap(), "");
        for bad in [
            vec![d("10 01", 0, 30, true)],
            vec![d("1001;9", 0, 30, true)],
            vec![d("", 0, 30, true)],
            vec![d("1001", 301, 30, true)],
            vec![d("1001", 0, 4, true)],
            vec![d("1001", 0, 301, true)],
            vec![d("1001", 0, 30, true), d("1001", 5, 30, true)],
            (0..31)
                .map(|i| d(&format!("{}", 3000 + i), 0, 30, true))
                .collect(),
        ] {
            assert!(ring_destinations(&bad).is_err(), "{bad:?}");
        }
        let pbx = Pbx::open(std::env::temp_dir());
        let id = "11111111-1111-4111-8111-111111111111";
        assert!(pbx.ring_group_save("nope", "sequence", &[]).is_err());
        assert!(pbx.ring_group_save(id, "chaos", &[]).is_err());
        // Not connected: a clear message, not a request.
        let error = pbx.ring_group_save(id, "sequence", &[]).unwrap_err();
        assert!(error.contains("Connect your PBX"), "{error}");
    }

    #[test]
    fn a_meeting_link_gives_its_room_or_nothing() {
        assert_eq!(
            meeting_room_from_url("yeyofone://meeting/sales%20team").as_deref(),
            Some("sales team")
        );
        assert_eq!(
            meeting_room_from_url("YeyoFone://Meeting/Standup-1?x=1#y").as_deref(),
            Some("standup-1")
        );
        assert_eq!(
            meeting_room_from_url("yeyofone://meeting/r%C3%A9union-1").as_deref(),
            Some("réunion-1")
        );
        assert_eq!(
            meeting_room_from_url("yeyofone://meeting/é").as_deref(),
            Some("é")
        );
        for bad in [
            "",
            "yeyofone://meeting/",
            "yeyofone://meeting/%E0%A4%A",
            "yeyofone://meeting/%zz",
            "yeyofone://meeting/a/b",
            "yeyofone://meeting/-x",
            "yeyofone://meeting/%0Ax",
            "yeyofone://other/x",
            "https://x.test/meeting/x",
            "yeyofone://meeting/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        ] {
            assert_eq!(meeting_room_from_url(bad), None, "{bad}");
        }
    }

    #[test]
    fn replies_are_bounded_before_the_webview_sees_them() {
        let long = "x".repeat(500);
        let cleaned = clean(&json!([{ "name": format!("a\u{0}{long}"), "n": 3 }]), 0);
        assert_eq!(cleaned[0]["name"].as_str().unwrap().len(), 200);
        assert_eq!(cleaned[0]["n"], 3);
        let deep = json!([[[[[[1]]]]]]);
        assert_eq!(clean(&deep, 0), json!([[[[[null]]]]]));
    }

    #[test]
    fn voicemails_drop_bad_ids_and_bound_text() {
        let list = parse_voicemails(&json!([
            { "uuid": "42bbb3e9-fb79-4959-b270-eabc8b78661a", "mailbox": "1005", "createdEpoch": 5,
              "callerName": "N\u{0}oah", "callerNumber": "1002", "seconds": 12, "status": "" },
            { "uuid": "../../etc/passwd", "mailbox": "1005" }
        ]));
        assert_eq!(list.len(), 1);
        assert_eq!(list[0].caller_name, "Noah");
        assert_eq!(list[0].seconds, 12);
    }
}
