//! All unsafe code is confined here. Handles never leave their creating thread.
use std::{marker::PhantomData, ptr::NonNull, rc::Rc};
#[repr(C)]
#[derive(Clone, Copy)]
pub struct NativeAudioDevice {
    name: [u8; 128],
    inputs: u32,
    outputs: u32,
}
#[repr(C)]
struct Opaque {
    _private: [u8; 0],
}
#[repr(C)]
#[derive(Clone, Copy, Default, Debug)]
pub(crate) struct NativeEvent {
    pub state: i32,
    pub error_code: i32,
    pub dropped: u64,
}
#[repr(C)]
struct NativeAccountConfig {
    token: u64,
    username: *const u8,
    username_len: u32,
    authentication_username: *const u8,
    authentication_username_len: u32,
    host: *const u8,
    host_len: u32,
    password: *const u8,
    password_len: u32,
    port: u32,
    transport: i32,
}
/// Mirrors `YvAccountNetwork` in bridge.h: borrowed NUL-terminated strings, empty meaning unset.
#[repr(C)]
struct NativeAccountNetwork {
    registrar: *const std::ffi::c_char,
    proxy: *const std::ffi::c_char,
    stun: *const std::ffi::c_char,
    turn: *const std::ffi::c_char,
    turn_user: *const std::ffi::c_char,
    turn_password: *const std::ffi::c_char,
    expiry: u32,
    ice: i32,
}
#[repr(C)]
struct NativeCallQuality {
    rtt_ms: i32,
    jitter_ms: i32,
    loss_tenths: i32,
    /// 1 when the audio is SRTP, 0 when it is plain RTP, -1 while the stream is not known yet.
    srtp_active: i32,
    codec: [u8; 32],
}
#[repr(C)]
#[derive(Clone, Copy, Default)]
pub(crate) struct NativeRegistration {
    pub token: u64,
    pub sequence: u64,
    pub phase: i32,
    pub renew: i32,
    pub status: i32,
    pub sip_code: i32,
    pub expires: u32,
    pub failure_kind: i32,
}
#[repr(C)]
#[derive(Clone, Copy)]
pub(crate) struct NativeCall {
    pub token: u64,
    pub account_token: u64,
    pub sequence: u64,
    pub state: i32,
    pub sip_code: i32,
    pub audio_active: i32,
    pub audio_error: i32,
    pub muted: i32,
    pub media_active: i32,
    pub recording: i32,
    pub native_code: i32,
    pub failure_kind: i32,
    pub incoming: i32,
    pub caller_len: i32,
    pub caller: [u8; 65],
    pub connected_ms: u64,
}
#[repr(C)]
#[derive(Default)]
pub(crate) struct NativeCallControls {
    pub held: i32,
    pub transfer_pending: i32,
    pub transfer_code: i32,
}
/// A call's SIP dialog, for another device's INVITE with Replaces. Matches bridge.h.
#[repr(C)]
pub(crate) struct NativeCallDialog {
    pub ended_elsewhere: i32,
    pub call_id_len: u32,
    pub call_id: [u8; 129],
    pub local_tag_len: u32,
    pub local_tag: [u8; 65],
    pub remote_tag_len: u32,
    pub remote_tag: [u8; 65],
    pub remote_user_len: u32,
    pub remote_user: [u8; 65],
}
impl Default for NativeCallDialog {
    fn default() -> Self {
        Self {
            ended_elsewhere: 0,
            call_id_len: 0,
            call_id: [0; 129],
            local_tag_len: 0,
            local_tag: [0; 65],
            remote_tag_len: 0,
            remote_tag: [0; 65],
            remote_user_len: 0,
            remote_user: [0; 65],
        }
    }
}
#[repr(C)]
struct NativeHandoffMessage {
    account_token: u64,
    len: u32,
    body: [u8; 1024],
}
#[repr(C)]
struct NativeTextEvent {
    account_token: u64,
    kind: i32,
    code: i32,
    user_len: u32,
    user: [u8; 32],
    len: u32,
    body: [u8; 4096],
}
#[repr(C)]
struct NativePeerMessage {
    account_token: u64,
    user_len: u32,
    user: [u8; 32],
    len: u32,
    body: [u8; 1024],
}
impl Default for NativeCall {
    fn default() -> Self {
        Self {
            token: 0,
            account_token: 0,
            sequence: 0,
            state: 0,
            sip_code: 0,
            audio_active: 0,
            audio_error: 0,
            muted: 0,
            media_active: 0,
            recording: 0,
            native_code: 0,
            failure_kind: 0,
            incoming: 0,
            caller_len: 0,
            caller: [0; 65],
            connected_ms: 0,
        }
    }
}
unsafe extern "C" {
    fn yv_call_list(
        handle: *mut Opaque,
        output: *mut NativeCall,
        capacity: u32,
        count: *mut u32,
    ) -> i32;
    fn yv_call_answer(handle: *mut Opaque, token: u64) -> i32;
    fn yv_call_reject(handle: *mut Opaque, token: u64, status: i32) -> i32;
    fn yv_call_start(
        handle: *mut Opaque,
        account: u64,
        token: u64,
        uri: *const u8,
        len: u32,
        audio: i32,
    ) -> i32;
    fn yv_call_snapshot(handle: *mut Opaque, token: u64, out: *mut NativeCall) -> i32;
    fn yv_call_hangup(handle: *mut Opaque, token: u64) -> i32;
    fn yv_call_controls(handle: *mut Opaque, token: u64, out: *mut NativeCallControls) -> i32;
    fn yv_call_hold(handle: *mut Opaque, token: u64, held: i32) -> i32;
    fn yv_set_call_waiting(handle: *mut Opaque, enabled: i32) -> i32;
    #[cfg(test)]
    fn yv_set_ringtone(handle: *mut Opaque, enabled: i32) -> i32;
    fn yv_call_merge(handle: *mut Opaque, first: u64, second: u64) -> i32;
    fn yv_call_transfer(
        handle: *mut Opaque,
        token: u64,
        uri: *const u8,
        len: u32,
        consultation: u64,
    ) -> i32;
    fn yv_call_mute(handle: *mut Opaque, token: u64, muted: i32) -> i32;
    fn yv_call_test_tone(handle: *mut Opaque, token: u64, hz: i32) -> i32;
    fn yv_call_record_start(handle: *mut Opaque, token: u64, path: *const u8, len: u32) -> i32;
    fn yv_call_record_stop(handle: *mut Opaque, token: u64) -> i32;
    fn yv_call_dtmf(handle: *mut Opaque, token: u64, digits: *const u8, len: u32) -> i32;
    fn yv_call_release(handle: *mut Opaque, token: u64) -> i32;
    fn yv_call_dialog(handle: *mut Opaque, token: u64, out: *mut NativeCallDialog) -> i32;
    #[allow(clippy::too_many_arguments)]
    fn yv_call_start_replacing(
        handle: *mut Opaque,
        account: u64,
        token: u64,
        uri: *const u8,
        len: u32,
        call_id: *const u8,
        call_id_len: u32,
        to_tag: *const u8,
        to_tag_len: u32,
        from_tag: *const u8,
        from_tag_len: u32,
    ) -> i32;
    fn yv_handoff_send(handle: *mut Opaque, account: u64, body: *const u8, len: u32) -> i32;
    fn yv_handoff_next(handle: *mut Opaque, out: *mut NativeHandoffMessage) -> i32;
    fn yv_peer_send(
        handle: *mut Opaque,
        account: u64,
        user: *const u8,
        user_len: u32,
        body: *const u8,
        len: u32,
    ) -> i32;
    fn yv_peer_next(handle: *mut Opaque, out: *mut NativePeerMessage) -> i32;
    fn yv_text_send(
        handle: *mut Opaque,
        account: u64,
        user: *const u8,
        user_len: u32,
        body: *const u8,
        len: u32,
    ) -> i32;
    fn yv_text_receipt(
        handle: *mut Opaque,
        account: u64,
        user: *const u8,
        user_len: u32,
        body: *const u8,
        len: u32,
    ) -> i32;
    fn yv_text_next(handle: *mut Opaque, out: *mut NativeTextEvent) -> i32;
    fn yv_call_level(handle: *mut Opaque, token: u64) -> i32;

    fn yv_account_add_with_media_policy(
        handle: *mut Opaque,
        config: *const NativeAccountConfig,
        require_srtp: i32,
    ) -> i32;
    fn yv_account_add_configured(
        handle: *mut Opaque,
        config: *const NativeAccountConfig,
        require_srtp: i32,
        network: *const NativeAccountNetwork,
    ) -> i32;
    fn yv_call_quality(handle: *mut Opaque, token: u64, out: *mut NativeCallQuality) -> i32;
    fn yv_set_account_port(handle: *mut Opaque, token: u64, port: u32) -> i32;
    fn yv_account_remove(handle: *mut Opaque, token: u64) -> i32;
    fn yv_account_register(handle: *mut Opaque, token: u64, renew: i32) -> i32;
    fn yv_registration(handle: *mut Opaque, token: u64, output: *mut NativeRegistration) -> i32;
    fn yv_failure_kind(status: i32, code: i32) -> i32;
    fn yv_network_online() -> i32;
    fn yv_network_signature() -> u64;
    fn yv_handle_ip_change(handle: *mut Opaque) -> i32;
    fn yv_audio_list(
        handle: *mut Opaque,
        output: *mut NativeAudioDevice,
        capacity: u32,
        count: *mut u32,
    ) -> i32;
    fn yv_audio_select(
        handle: *mut Opaque,
        input: *const u8,
        input_len: u32,
        output: *const u8,
        output_len: u32,
    ) -> i32;
    fn yv_create(output: *mut *mut Opaque) -> i32;
    fn yv_start(handle: *mut Opaque, port: u32) -> i32;
    fn yv_stop(handle: *mut Opaque) -> i32;
    fn yv_pump(handle: *mut Opaque) -> i32;
    fn yv_next_event(handle: *mut Opaque, output: *mut NativeEvent) -> i32;
    fn yv_destroy(handle: *mut Opaque) -> i32;
}
pub(crate) struct Native {
    handle: NonNull<Opaque>,
    _owner_only: PhantomData<Rc<()>>,
}
fn checked(code: i32) -> Result<(), i32> {
    if code == 0 { Ok(()) } else { Err(code) }
}
impl Native {
    pub fn calls(&mut self) -> Result<Vec<NativeCall>, i32> {
        let mut items = [NativeCall::default(); 16];
        let mut count = 0;
        // SAFETY: bounded repr(C) buffer matches native ABI; same owner thread.
        checked(unsafe {
            yv_call_list(
                self.handle.as_ptr(),
                items.as_mut_ptr(),
                items.len() as u32,
                &mut count,
            )
        })?;
        if count as usize > items.len() {
            return Err(-9);
        }
        Ok(items[..count as usize].to_vec())
    }
    pub fn answer(&mut self, token: u64) -> Result<(), i32> {
        // SAFETY: same-thread handle, opaque incoming token checked by native bridge.
        checked(unsafe { yv_call_answer(self.handle.as_ptr(), token) })
    }
    pub fn reject(&mut self, token: u64, status: i32) -> Result<(), i32> {
        if status != 480 && status != 486 && status != 603 {
            return Err(-6);
        }
        // SAFETY: same-thread handle, checked SIP status and opaque incoming token.
        checked(unsafe { yv_call_reject(self.handle.as_ptr(), token, status) })
    }
    pub fn dial(&mut self, account: u64, token: u64, uri: &str, audio: bool) -> Result<(), i32> {
        if uri.len() > 512 {
            return Err(-6);
        }
        // SAFETY: bounded UTF-8 buffer remains alive through synchronous copying; owner-only handle.
        checked(unsafe {
            yv_call_start(
                self.handle.as_ptr(),
                account,
                token,
                uri.as_ptr(),
                uri.len() as u32,
                i32::from(audio),
            )
        })
    }
    /// Places a call whose INVITE replaces another device's dialog (call handoff).
    pub fn dial_replacing(
        &mut self,
        account: u64,
        token: u64,
        uri: &str,
        call_id: &str,
        to_tag: &str,
        from_tag: &str,
    ) -> Result<(), i32> {
        if uri.len() > 512 || call_id.len() > 128 || to_tag.len() > 64 || from_tag.len() > 64 {
            return Err(-6);
        }
        // SAFETY: bounded buffers stay alive through the synchronous native copy; owner-only handle.
        checked(unsafe {
            yv_call_start_replacing(
                self.handle.as_ptr(),
                account,
                token,
                uri.as_ptr(),
                uri.len() as u32,
                call_id.as_ptr(),
                call_id.len() as u32,
                to_tag.as_ptr(),
                to_tag.len() as u32,
                from_tag.as_ptr(),
                from_tag.len() as u32,
            )
        })
    }
    pub fn call_dialog(&mut self, token: u64) -> Result<NativeCallDialog, i32> {
        let mut out = NativeCallDialog::default();
        // SAFETY: repr(C) output matches bridge.h and is writable on the owner thread.
        checked(unsafe { yv_call_dialog(self.handle.as_ptr(), token, &mut out) })?;
        Ok(out)
    }
    pub fn handoff_send(&mut self, account: u64, body: &str) -> Result<(), i32> {
        if body.is_empty() || body.len() > 1024 || body.as_bytes().contains(&0) {
            return Err(-6);
        }
        // SAFETY: bounded UTF-8 buffer stays alive through the synchronous native copy.
        checked(unsafe {
            yv_handoff_send(
                self.handle.as_ptr(),
                account,
                body.as_ptr(),
                body.len() as u32,
            )
        })
    }
    /// Next handoff message as (account token, body), if any.
    pub fn handoff_next(&mut self) -> Result<Option<(u64, Vec<u8>)>, i32> {
        let mut out = NativeHandoffMessage {
            account_token: 0,
            len: 0,
            body: [0; 1024],
        };
        // SAFETY: repr(C) output matches bridge.h and is writable on the owner thread.
        match unsafe { yv_handoff_next(self.handle.as_ptr(), &mut out) } {
            0 => Ok(None),
            1 => {
                let len = (out.len as usize).min(out.body.len());
                Ok(Some((out.account_token, out.body[..len].to_vec())))
            }
            code => Err(code),
        }
    }
    /// Sends a conference message to another extension on the account's domain.
    pub fn peer_send(&mut self, account: u64, user: &str, body: &str) -> Result<(), i32> {
        if user.is_empty()
            || user.len() > 32
            || body.is_empty()
            || body.len() > 1024
            || body.as_bytes().contains(&0)
            || !user
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b".+_-".contains(&b))
        {
            return Err(-6);
        }
        // SAFETY: bounded buffers stay alive through the synchronous native copy.
        checked(unsafe {
            yv_peer_send(
                self.handle.as_ptr(),
                account,
                user.as_ptr(),
                user.len() as u32,
                body.as_ptr(),
                body.len() as u32,
            )
        })
    }
    /// Next conference message as (account token, sender extension, body), if any.
    pub fn peer_next(&mut self) -> Result<Option<(u64, String, Vec<u8>)>, i32> {
        let mut out = NativePeerMessage {
            account_token: 0,
            user_len: 0,
            user: [0; 32],
            len: 0,
            body: [0; 1024],
        };
        // SAFETY: repr(C) output matches bridge.h and is writable on the owner thread.
        match unsafe { yv_peer_next(self.handle.as_ptr(), &mut out) } {
            0 => Ok(None),
            1 => {
                let user = (out.user_len as usize).min(out.user.len());
                let len = (out.len as usize).min(out.body.len());
                Ok(Some((
                    out.account_token,
                    String::from_utf8_lossy(&out.user[..user]).into_owned(),
                    out.body[..len].to_vec(),
                )))
            }
            code => Err(code),
        }
    }
    /// Sends a chat text, or with `receipt` tells the sender's app that their text arrived.
    pub fn text_send(
        &mut self,
        account: u64,
        user: &str,
        body: &str,
        receipt: bool,
    ) -> Result<(), i32> {
        if user.is_empty() || user.len() > 32 || body.is_empty() || body.len() > 4096 {
            return Err(-6);
        }
        let send = if receipt {
            yv_text_receipt
        } else {
            yv_text_send
        };
        // SAFETY: bounded buffers stay alive through the synchronous native copy, which checks
        // the characters allowed in the extension and body.
        checked(unsafe {
            send(
                self.handle.as_ptr(),
                account,
                user.as_ptr(),
                user.len() as u32,
                body.as_ptr(),
                body.len() as u32,
            )
        })
    }
    /// Next chat event as (account token, kind, SIP status, extension, body), if any. Kind 1 is a
    /// text received, 2 a receipt, 3 the PBX's answer to a text sent.
    pub fn text_next(&mut self) -> Result<Option<(u64, i32, i32, String, Vec<u8>)>, i32> {
        let mut out = NativeTextEvent {
            account_token: 0,
            kind: 0,
            code: 0,
            user_len: 0,
            user: [0; 32],
            len: 0,
            body: [0; 4096],
        };
        // SAFETY: repr(C) output matches bridge.h and is writable on the owner thread.
        match unsafe { yv_text_next(self.handle.as_ptr(), &mut out) } {
            0 => Ok(None),
            1 => {
                let user = (out.user_len as usize).min(out.user.len());
                let len = (out.len as usize).min(out.body.len());
                Ok(Some((
                    out.account_token,
                    out.kind,
                    out.code,
                    String::from_utf8_lossy(&out.user[..user]).into_owned(),
                    out.body[..len].to_vec(),
                )))
            }
            code => Err(code),
        }
    }
    /// Signal level 0-255 of what a call receives; token 0 is the microphone.
    pub fn call_level(&mut self, token: u64) -> Result<i32, i32> {
        // SAFETY: live owner-thread handle and scalar token.
        let level = unsafe { yv_call_level(self.handle.as_ptr(), token) };
        if level < 0 { Err(level) } else { Ok(level) }
    }
    pub fn call(&mut self, token: u64) -> Result<NativeCall, i32> {
        let mut out = NativeCall::default();
        // SAFETY: repr(C) output matches bridge.h and is writable on the owner thread.
        checked(unsafe { yv_call_snapshot(self.handle.as_ptr(), token, &mut out) })?;
        Ok(out)
    }
    pub fn hangup(&mut self, token: u64) -> Result<(), i32> {
        // SAFETY: same-thread live handle and scalar application token.
        checked(unsafe { yv_call_hangup(self.handle.as_ptr(), token) })
    }
    pub fn mute(&mut self, token: u64, muted: bool) -> Result<(), i32> {
        // SAFETY: same-thread live handle, scalar token and validated boolean.
        checked(unsafe { yv_call_mute(self.handle.as_ptr(), token, i32::from(muted)) })
    }
    /// Test only: sends a steady tone into the call instead of the microphone (0 restores it).
    pub fn test_tone(&mut self, token: u64, hz: i32) -> Result<(), i32> {
        // SAFETY: same-thread live handle and scalar arguments.
        checked(unsafe { yv_call_test_tone(self.handle.as_ptr(), token, hz) })
    }
    pub fn start_recording(&mut self, token: u64, path: &str) -> Result<(), i32> {
        if path.is_empty() || path.len() > 4096 || path.as_bytes().contains(&0) {
            return Err(-6);
        }
        // SAFETY: path is bounded and remains alive through the synchronous native copy.
        checked(unsafe {
            yv_call_record_start(
                self.handle.as_ptr(),
                token,
                path.as_ptr(),
                path.len() as u32,
            )
        })
    }
    pub fn stop_recording(&mut self, token: u64) -> Result<(), i32> {
        // SAFETY: live same-thread handle and validated scalar token.
        checked(unsafe { yv_call_record_stop(self.handle.as_ptr(), token) })
    }
    pub fn dtmf(&mut self, token: u64, digit: char) -> Result<(), i32> {
        if !digit.is_ascii_digit() && digit != '*' && digit != '#' {
            return Err(-6);
        }
        let byte = digit as u8;
        // SAFETY: one validated DTMF digit remains live for the synchronous native call.
        checked(unsafe { yv_call_dtmf(self.handle.as_ptr(), token, &byte, 1) })
    }
    pub fn controls(&mut self, token: u64) -> Result<NativeCallControls, i32> {
        // SAFETY: live owner-thread handle; bridge checks thread affinity.

        let mut out = NativeCallControls::default();
        checked(unsafe { yv_call_controls(self.handle.as_ptr(), token, &mut out) })?;
        Ok(out)
    }
    /// Lets one more incoming call ring while a call is active (otherwise it gets Busy).
    pub fn set_call_waiting(&mut self, enabled: bool) -> Result<(), i32> {
        // SAFETY: live owner-thread handle; bridge checks thread affinity.
        checked(unsafe { yv_set_call_waiting(self.handle.as_ptr(), i32::from(enabled)) })
    }
    /// Tests turn the ringtone off so they do not wait on the machine's sound hardware.
    #[cfg(test)]
    pub fn set_ringtone(&mut self, enabled: bool) -> Result<(), i32> {
        // SAFETY: live owner-thread handle; bridge checks thread affinity.
        checked(unsafe { yv_set_ringtone(self.handle.as_ptr(), i32::from(enabled)) })
    }
    pub fn hold(&mut self, token: u64, held: bool) -> Result<(), i32> {
        // SAFETY: live owner-thread handle; bridge checks thread affinity.
        checked(unsafe { yv_call_hold(self.handle.as_ptr(), token, i32::from(held)) })
    }
    /// Joins two connected calls into one three-way call; any held call is resumed.
    pub fn merge(&mut self, first: u64, second: u64) -> Result<(), i32> {
        // SAFETY: live owner-thread handle; bridge checks thread affinity.
        checked(unsafe { yv_call_merge(self.handle.as_ptr(), first, second) })
    }
    pub fn transfer(&mut self, token: u64, uri: &str, consultation: u64) -> Result<(), i32> {
        // SAFETY: live owner-thread handle; bridge checks thread affinity.

        if uri.len() > 512 || uri.bytes().any(|x| x == 0) {
            return Err(-6);
        }
        checked(unsafe {
            yv_call_transfer(
                self.handle.as_ptr(),
                token,
                uri.as_ptr(),
                uri.len() as u32,
                consultation,
            )
        })
    }
    pub fn release_call(&mut self, token: u64) -> Result<(), i32> {
        // SAFETY: same-thread live handle, removes wrapper only outside callbacks.
        checked(unsafe { yv_call_release(self.handle.as_ptr(), token) })
    }

    pub fn add_account(
        &mut self,
        token: u64,
        account: &yeyofone_application::accounts::Account,
        password: &yeyofone_domain::SipCredentials,
        turn_password: Option<&yeyofone_domain::SipCredentials>,
    ) -> Result<(), i32> {
        account.validate().map_err(|_| -6)?;
        if account.host.contains(':') {
            return Err(-10);
        } // IPv6 transport profile requires separate verification.
        password.expose(|secret| {
            let config = NativeAccountConfig {
                token,
                username: account.username.as_ptr(),
                username_len: account.username.len() as u32,
                authentication_username: account.username.as_ptr(),
                authentication_username_len: account.username.len() as u32,
                host: account.host.as_ptr(),
                host_len: account.host.len() as u32,
                password: secret.as_ptr(),
                password_len: secret.len() as u32,
                port: u32::from(account.port),
                transport: match account.transport.as_str() {
                    "udp" => 0,
                    "tcp" => 1,
                    "tls" => 2,
                    _ => return Err(-6),
                },
            };
            // The same local SIP port on every launch keeps the account's Contact stable, so the PBX
            // replaces the previous launch's binding instead of ringing it until it expires.
            // SAFETY: live same-thread handle; numeric arguments only.
            checked(unsafe {
                yv_set_account_port(
                    self.handle.as_ptr(),
                    token,
                    u32::from(stable_sip_port(&account.id)),
                )
            })?;
            if account.uses_nat_settings() {
                return self.add_account_with_network(&config, account, turn_password);
            }
            // SAFETY: all pointers refer to validated, bounded buffers alive through this synchronous call. Native copies them and never retains Rust pointers.
            checked(unsafe {
                yv_account_add_with_media_policy(
                    self.handle.as_ptr(),
                    &config,
                    i32::from(account.require_srtp),
                )
            })
        })
    }
    /// Adds an account that uses STUN, ICE or TURN. Native rejects unsupported combinations (TURN
    /// without ICE, ICE without a server) with -6, and a second STUN server with -12.
    fn add_account_with_network(
        &mut self,
        config: &NativeAccountConfig,
        account: &yeyofone_application::accounts::Account,
        turn_password: Option<&yeyofone_domain::SipCredentials>,
    ) -> Result<(), i32> {
        use std::ffi::CString;
        let text = |value: &str| CString::new(value.as_bytes()).map_err(|_| -6);
        let host = |value: &Option<String>| value.clone().unwrap_or_default().to_lowercase();
        let stun = text(&host(&account.stun_server))?;
        let turn = text(&host(&account.turn_server))?;
        let turn_user = text(account.turn_username.as_deref().unwrap_or_default())?;
        let empty = text("")?;
        let mut turn_secret: Vec<u8> = Vec::new();
        if account.turn_server.is_some() {
            let secret = turn_password.ok_or(-6)?;
            secret.expose(|bytes| turn_secret.extend_from_slice(bytes));
            if turn_secret.contains(&0) {
                turn_secret.fill(0);
                return Err(-6);
            }
        }
        turn_secret.push(0);
        let network = NativeAccountNetwork {
            registrar: empty.as_ptr(),
            proxy: empty.as_ptr(),
            stun: stun.as_ptr(),
            turn: turn.as_ptr(),
            turn_user: turn_user.as_ptr(),
            turn_password: turn_secret.as_ptr().cast(),
            // The same registration interval the bridge uses when no network settings are given.
            expiry: 300,
            ice: i32::from(account.ice),
        };
        // SAFETY: every pointer refers to a NUL-terminated buffer alive through this synchronous call.
        // Native copies the strings and never retains Rust pointers.
        let result = checked(unsafe {
            yv_account_add_configured(
                self.handle.as_ptr(),
                config,
                i32::from(account.require_srtp),
                &network,
            )
        });
        // Wipe the temporary copy of the TURN password with volatile writes the optimiser keeps.
        for byte in turn_secret.iter_mut() {
            // SAFETY: `byte` is a valid, exclusive reference into the Vec.
            unsafe { std::ptr::write_volatile(byte, 0) };
        }
        result
    }
    /// Whether the call's audio is SRTP: `None` until the media stream exists.
    pub fn call_srtp(&mut self, token: u64) -> Option<bool> {
        match self.call_quality_raw(token)?.srtp_active {
            0 => Some(false),
            1 => Some(true),
            _ => None,
        }
    }
    /// Round trip and jitter in milliseconds and loss in tenths of a percent, each `None` until
    /// known; `None` altogether when the call has no audio stream to ask.
    pub fn call_quality(&mut self, token: u64) -> Option<[Option<i32>; 3]> {
        let out = self.call_quality_raw(token)?;
        Some([out.rtt_ms, out.jitter_ms, out.loss_tenths].map(|v| (v >= 0).then_some(v)))
    }
    fn call_quality_raw(&mut self, token: u64) -> Option<NativeCallQuality> {
        let mut out = NativeCallQuality {
            rtt_ms: -1,
            jitter_ms: -1,
            loss_tenths: -1,
            srtp_active: -1,
            codec: [0; 32],
        };
        // SAFETY: repr(C) layout matches bridge.h; synchronous same-thread valid output.
        checked(unsafe { yv_call_quality(self.handle.as_ptr(), token, &mut out) }).ok()?;
        Some(out)
    }
    pub fn remove_account(&mut self, token: u64) -> Result<(), i32> {
        // SAFETY: live same-thread handle, numeric generation token only.
        checked(unsafe { yv_account_remove(self.handle.as_ptr(), token) })
    }
    pub fn register(&mut self, token: u64, renew: bool) -> Result<(), i32> {
        // SAFETY: live same-thread handle; native validates token and boolean.
        checked(unsafe { yv_account_register(self.handle.as_ptr(), token, i32::from(renew)) })
    }
    pub fn registration(&mut self, token: u64) -> Result<NativeRegistration, i32> {
        let mut result = NativeRegistration::default();
        // SAFETY: repr(C) layout matches bridge.h, synchronous same-thread valid output.
        checked(unsafe { yv_registration(self.handle.as_ptr(), token, &mut result) })?;
        Ok(result)
    }
    pub fn failure_kind(status: i32, code: i32) -> i32 {
        // SAFETY: pure numeric classification, no pointers or mutable native state.
        unsafe { yv_failure_kind(status, code) }
    }
    pub fn network_online() -> Option<bool> {
        // SAFETY: bounded OS interface enumeration; no native engine state/pointers.
        match unsafe { yv_network_online() } {
            0 => Some(false),
            1 => Some(true),
            _ => None,
        }
    }
    /// A fingerprint of the usable network addresses; `None` when there are none or the platform
    /// can't tell.
    pub fn network_signature() -> Option<u64> {
        // SAFETY: bounded OS interface enumeration; no native engine state/pointers.
        match unsafe { yv_network_signature() } {
            0 => None,
            signature => Some(signature),
        }
    }
    /// Tells the engine its network changed: it re-registers and moves live calls to the new
    /// address instead of dropping them.
    /// The sound devices as `(name, input channels, output channels)`; empty while stopped.
    pub fn audio_devices(&mut self) -> Result<Vec<(String, u32, u32)>, i32> {
        let mut out = [NativeAudioDevice {
            name: [0; 128],
            inputs: 0,
            outputs: 0,
        }; 32];
        let mut count = 0;
        // SAFETY: live owner-thread handle; the capacity matches the buffer.
        checked(unsafe {
            yv_audio_list(
                self.handle.as_ptr(),
                out.as_mut_ptr(),
                out.len() as u32,
                &mut count,
            )
        })?;
        Ok(out
            .iter()
            .take(count as usize)
            .map(|d| {
                let end = d.name.iter().position(|&b| b == 0).unwrap_or(d.name.len());
                (
                    String::from_utf8_lossy(&d.name[..end]).into_owned(),
                    d.inputs,
                    d.outputs,
                )
            })
            .collect())
    }
    /// Picks the microphone and speaker by name; empty means the system default.
    pub fn select_audio(&mut self, input: &str, output: &str) -> Result<(), i32> {
        // SAFETY: live owner-thread handle; both buffers are valid for their lengths.
        checked(unsafe {
            yv_audio_select(
                self.handle.as_ptr(),
                input.as_ptr(),
                input.len() as u32,
                output.as_ptr(),
                output.len() as u32,
            )
        })
    }
    pub fn handle_ip_change(&mut self) -> Result<(), i32> {
        // SAFETY: the handle is live and used only from its owner thread (`Rc` marker).
        checked(unsafe { yv_handle_ip_change(self.handle.as_ptr()) })
    }
    pub fn create() -> Result<Self, i32> {
        let mut output = std::ptr::null_mut();
        // SAFETY: out-pointer is valid; C++ initializes it and contains all exceptions.
        checked(unsafe { yv_create(&mut output) })?;
        let handle = NonNull::new(output).ok_or(-3)?;
        Ok(Self {
            handle,
            _owner_only: PhantomData,
        })
    }
    pub fn start(&mut self, port: u16) -> Result<(), i32> {
        // SAFETY: unique live handle, called only on its creating thread (!Send/!Sync).
        checked(unsafe { yv_start(self.handle.as_ptr(), u32::from(port)) })
    }
    pub fn stop(&mut self) -> Result<(), i32> {
        // SAFETY: unique live handle remains valid after idempotent stop.
        checked(unsafe { yv_stop(self.handle.as_ptr()) })
    }
    pub fn pump(&mut self) -> Result<(), i32> {
        // SAFETY: same-thread live handle; no Rust callback or reference crosses FFI.
        checked(unsafe { yv_pump(self.handle.as_ptr()) })
    }
    pub fn next_event(&mut self) -> Result<Option<NativeEvent>, i32> {
        let mut event = NativeEvent::default();
        // SAFETY: ABI layout matches bridge.h; output is valid for this synchronous call.
        match unsafe { yv_next_event(self.handle.as_ptr(), &mut event) } {
            0 => Ok(None),
            1 => Ok(Some(event)),
            code => Err(code),
        }
    }
}
impl Drop for Native {
    fn drop(&mut self) {
        // SAFETY: last unique handle, on its creating thread. C++ disposes before deleting.
        // On native cleanup failure C++ deliberately retains the live allocation; no UAF.
        let _ = unsafe { yv_destroy(self.handle.as_ptr()) };
    }
}

/// A local SIP port for an account, the same on every launch: FNV-1a of the account id mapped into
/// 20000–59999. (Std's hasher is not stable across Rust releases, so it can't be used here.)
pub(crate) fn stable_sip_port(account_id: &str) -> u16 {
    let mut hash: u32 = 0x811c_9dc5;
    for byte in account_id.as_bytes() {
        hash ^= u32::from(*byte);
        hash = hash.wrapping_mul(0x0100_0193);
    }
    (20_000 + hash % 40_000) as u16
}

#[cfg(test)]
mod stable_port_tests {
    use super::stable_sip_port;

    #[test]
    fn port_is_stable_and_in_range() {
        let port = stable_sip_port("4c8ec151-71c2-491d-91a5-f8f834c934c5");
        assert_eq!(
            port,
            stable_sip_port("4c8ec151-71c2-491d-91a5-f8f834c934c5")
        );
        assert!((20_000..60_000).contains(&port));
        assert!((20_000..60_000).contains(&stable_sip_port("")));
    }

    #[test]
    fn different_accounts_usually_get_different_ports() {
        let ports: std::collections::HashSet<u16> = (0..50)
            .map(|i| stable_sip_port(&format!("account-{i}")))
            .collect();
        assert!(
            ports.len() >= 48,
            "{} distinct ports for 50 accounts",
            ports.len()
        );
    }

    #[test]
    fn known_value_pins_the_hash() {
        // FNV-1a("a") = 0xe40c292c; 0xe40c292c % 40000 = 2220 → 22220.
        assert_eq!(stable_sip_port("a"), 22_220);
    }
}
