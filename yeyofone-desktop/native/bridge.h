#pragma once
#include <stdint.h>
#ifdef __cplusplus
#define YV_NOEXCEPT noexcept
extern "C" {
#else
#define YV_NOEXCEPT
#endif
struct YvHandle;
struct YvEvent { int32_t state; int32_t error_code; uint64_t dropped; };
struct YvRegistration {
    uint64_t token;
    uint64_t sequence;
    int32_t phase; /* 1 started, 2 final */
    int32_t renew;
    int32_t status;
    int32_t sip_code;
    uint32_t expires;
    int32_t failure_kind; /* 0 none, 1 SIP, 2 DNS, 3 TLS, 4 offline, 5 transport */
};
struct YvCall { uint64_t token; uint64_t account_token; uint64_t sequence; int32_t state; int32_t sip_code; int32_t audio_active; int32_t audio_error; int32_t muted; int32_t media_active; int32_t recording; int32_t native_code; int32_t failure_kind; int32_t incoming; int32_t caller_len; uint8_t caller[65]; uint64_t connected_ms; };
int32_t yv_call_list(struct YvHandle*, struct YvCall* output, uint32_t capacity, uint32_t* count) YV_NOEXCEPT;
int32_t yv_call_answer(struct YvHandle*, uint64_t token) YV_NOEXCEPT;
int32_t yv_call_answer_deferred(struct YvHandle*, uint64_t token) YV_NOEXCEPT;
/* Declines a ringing incoming call with 603, 486 or 480; other codes are refused. */
int32_t yv_call_reject(struct YvHandle*, uint64_t token, int32_t status) YV_NOEXCEPT;
int32_t yv_call_start(struct YvHandle*, uint64_t account, uint64_t token, const uint8_t* uri, uint32_t len, int32_t audio) YV_NOEXCEPT;
/* Like yv_call_start, but the call in progress may stay live (not on hold), to dial someone into a conference. */
int32_t yv_call_start_live(struct YvHandle*, uint64_t account, uint64_t token, const uint8_t* uri, uint32_t len, int32_t audio) YV_NOEXCEPT;
int32_t yv_call_snapshot(struct YvHandle*, uint64_t token, struct YvCall*) YV_NOEXCEPT;
int32_t yv_call_hangup(struct YvHandle*, uint64_t token) YV_NOEXCEPT;
struct YvCallControls { int32_t held; int32_t transfer_pending; int32_t transfer_code; };
int32_t yv_call_controls(struct YvHandle*, uint64_t token, struct YvCallControls*) YV_NOEXCEPT;
int32_t yv_call_hold(struct YvHandle*, uint64_t token, int32_t held) YV_NOEXCEPT;
/* Joins two connected calls into one three-way call; any held call is resumed. */
int32_t yv_call_merge(struct YvHandle*, uint64_t first, uint64_t second) YV_NOEXCEPT;
int32_t yv_call_transfer(struct YvHandle*, uint64_t token, const uint8_t* uri, uint32_t len, uint64_t consultation) YV_NOEXCEPT;
int32_t yv_call_mute(struct YvHandle*, uint64_t token, int32_t muted) YV_NOEXCEPT;
/* Test only: send a steady tone of `hz` into the call instead of the microphone; 0 restores it. */
int32_t yv_call_test_tone(struct YvHandle*, uint64_t token, int32_t hz) YV_NOEXCEPT;
/* Signal level 0-255 of what a call receives (token 0: the microphone); negative on error. */
int32_t yv_call_level(struct YvHandle*, uint64_t token) YV_NOEXCEPT;
int32_t yv_call_record_start(struct YvHandle*, uint64_t token, const uint8_t* path, uint32_t len) YV_NOEXCEPT;
int32_t yv_call_record_stop(struct YvHandle*, uint64_t token) YV_NOEXCEPT;
int32_t yv_call_dtmf(struct YvHandle*, uint64_t token, const uint8_t* digits, uint32_t len) YV_NOEXCEPT;
int32_t yv_call_release(struct YvHandle*, uint64_t token) YV_NOEXCEPT;
struct YvAccountConfig {
    uint64_t token;
    const uint8_t* username; uint32_t username_len;
    const uint8_t* authentication_username; uint32_t authentication_username_len;
    const uint8_t* host; uint32_t host_len;
    const uint8_t* password; uint32_t password_len;
    uint32_t port; int32_t transport; /* 0 UDP, 1 TCP, 2 TLS */
};
int32_t yv_account_add(struct YvHandle*, const struct YvAccountConfig*) YV_NOEXCEPT;
/* Additive entry point. Required SDES-SRTP (1) is accepted only over verified TLS. */
int32_t yv_account_add_with_media_policy(struct YvHandle*, const struct YvAccountConfig*, int32_t require_srtp) YV_NOEXCEPT;
/* Strings are borrowed NUL-terminated UTF-8 for the duration of the call. Empty means unset. */
struct YvAccountNetwork {
    const char *registrar, *proxy, *stun, *turn, *turn_user, *turn_password;
    uint32_t expiry;
    int32_t ice;
};
int32_t yv_account_add_configured(struct YvHandle*, const struct YvAccountConfig*, int32_t require_srtp,
                                  const struct YvAccountNetwork*) YV_NOEXCEPT;
int32_t yv_account_remove(struct YvHandle*, uint64_t token) YV_NOEXCEPT;
int32_t yv_account_register(struct YvHandle*, uint64_t token, int32_t renew) YV_NOEXCEPT;
int32_t yv_registration(struct YvHandle*, uint64_t token, struct YvRegistration*) YV_NOEXCEPT;
int32_t yv_failure_kind(int32_t status, int32_t sip_code) YV_NOEXCEPT;
int32_t yv_network_online(void) YV_NOEXCEPT;
/* Fingerprint of the usable network addresses; 0 when none or unsupported. */
uint64_t yv_network_signature(void) YV_NOEXCEPT;
int32_t yv_create(struct YvHandle** output) YV_NOEXCEPT;
int32_t yv_start(struct YvHandle* handle, uint32_t udp_port) YV_NOEXCEPT;
int32_t yv_stop(struct YvHandle* handle) YV_NOEXCEPT;
int32_t yv_pump(struct YvHandle* handle) YV_NOEXCEPT;
int32_t yv_next_event(struct YvHandle* handle, struct YvEvent* output) YV_NOEXCEPT;
int32_t yv_destroy(struct YvHandle* handle) YV_NOEXCEPT;
/* Whether incoming calls play the bridge's own ringtone (default 1). Hosts that ring through the
 * system, such as iOS CallKit, turn it off. */
int32_t yv_set_ringtone(struct YvHandle* handle, int32_t enabled) YV_NOEXCEPT;
/* Callers allowed to ring while another call is active, as newline-separated SIP user parts
 * ("1005\n1002"); everyone else is answered 486 Busy as before. An empty list (the default)
 * restores that for all callers. iOS uses it to let people who left a conference call back in. */
int32_t yv_set_busy_callers(struct YvHandle* handle, const uint8_t* users, uint32_t len) YV_NOEXCEPT;
/* Call waiting (default 0): when 1, one more incoming call may ring while a call is active; a
 * call beyond that is still answered 486 Busy. The host shows and answers the waiting call. */
int32_t yv_set_call_waiting(struct YvHandle* handle, int32_t enabled) YV_NOEXCEPT;
/* Opens (1) or closes (0) the default sound devices for the active calls without changing their
 * media connections. iOS CallKit hosts call this when the system activates or deactivates the
 * audio session, since audio must not start before activation. */
int32_t yv_audio_device(struct YvHandle* handle, int32_t open) YV_NOEXCEPT;
/* The device changed network or address (Wi-Fi to cellular, or back after a loss). Restarts the
 * SIP transports; each account re-registers and active calls are re-INVITEd with their new
 * contact and media addresses instead of being hung up. Registration updates follow as usual. */
int32_t yv_handle_ip_change(struct YvHandle* handle) YV_NOEXCEPT;
/* A sound device the engine can use. */
struct YvAudioDevice { char name[128]; uint32_t inputs; uint32_t outputs; };
/* Lists up to `capacity` sound devices; `count` receives how many were written. Empty while stopped. */
int32_t yv_audio_list(struct YvHandle* handle, struct YvAudioDevice* output, uint32_t capacity, uint32_t* count) YV_NOEXCEPT;
/* Microphone and speaker to use, by the names yv_audio_list gives. An empty name, or a device that
 * is not connected, means the system default. Applies to calls already in progress. */
int32_t yv_audio_select(struct YvHandle* handle, const uint8_t* input, uint32_t input_len, const uint8_t* output, uint32_t output_len) YV_NOEXCEPT;
/* Local SIP port (1024–65535) for the account with this token, applied when it is added; 0 clears it.
 * Hosts pass the same port on every launch so the account re-registers the same Contact and the
 * PBX replaces its old binding instead of keeping one per launch. A port in use falls back to any. */
int32_t yv_set_account_port(struct YvHandle* handle, uint64_t token, uint32_t port) YV_NOEXCEPT;
/* Sets remote call audio playback gain (0.5x–1.5x) for current and future calls. */
int32_t yv_set_call_receive_gain(struct YvHandle* handle, float gain) YV_NOEXCEPT;
/* Call handoff between devices of the same account. */
/* A call's SIP dialog as the PBX sees it, for another device's INVITE with Replaces (RFC 3891).
 * Lengths are 0 until the dialog is known. ended_elsewhere is 1 once the PBX ended the call with
 * "Reason: SIP;cause=200" (another device took it over, or answered it). */
struct YvCallDialog {
    int32_t ended_elsewhere;
    uint32_t call_id_len; uint8_t call_id[129];
    uint32_t local_tag_len; uint8_t local_tag[65];
    uint32_t remote_tag_len; uint8_t remote_tag[65];
    uint32_t remote_user_len; uint8_t remote_user[65];
};
int32_t yv_call_dialog(struct YvHandle*, uint64_t token, struct YvCallDialog*) YV_NOEXCEPT;
/* Like yv_call_start, but the INVITE replaces another device's dialog: call_id, and that device's
 * remote (to_tag) and local (from_tag) tags. */
int32_t yv_call_start_replacing(struct YvHandle*, uint64_t account, uint64_t token, const uint8_t* uri, uint32_t len,
                                const uint8_t* call_id, uint32_t call_id_len, const uint8_t* to_tag, uint32_t to_tag_len,
                                const uint8_t* from_tag, uint32_t from_tag_len) YV_NOEXCEPT;
/* Sends a device-to-device handoff message: a SIP MESSAGE to the account's own address, which the
 * PBX delivers to every registered device (including this one). body is at most 1024 bytes. */
int32_t yv_handoff_send(struct YvHandle*, uint64_t account, const uint8_t* body, uint32_t len) YV_NOEXCEPT;
/* Next handoff message received from the same account (oldest first). Returns 1 with a message, 0 when none. */
struct YvHandoffMessage { uint64_t account_token; uint32_t len; uint8_t body[1024]; };
int32_t yv_handoff_next(struct YvHandle*, struct YvHandoffMessage*) YV_NOEXCEPT;
/* Conference rosters between apps on different extensions: a SIP MESSAGE to another extension on the
   account's domain (user is the extension, up to 32 characters of letters, digits and . _ + -). */
int32_t yv_peer_send(struct YvHandle*, uint64_t account, const uint8_t* user, uint32_t user_len, const uint8_t* body, uint32_t len) YV_NOEXCEPT;
/* Next roster received from another extension of the same domain (oldest first). Returns 1 with a message, 0 when none. */
struct YvPeerMessage { uint64_t account_token; uint32_t user_len; uint8_t user[32]; uint32_t len; uint8_t body[1024]; };
int32_t yv_peer_next(struct YvHandle*, struct YvPeerMessage*) YV_NOEXCEPT;
/* Text chat between extensions of the account's domain: a text/plain SIP MESSAGE (user is the
   extension, up to 32 characters of letters, digits and . _ + -; body at most 4096 bytes, no NUL).
   The PBX answers 202 even when the recipient is offline, so arrival is only proven by a receipt. */
int32_t yv_text_send(struct YvHandle*, uint64_t account, const uint8_t* user, uint32_t user_len, const uint8_t* body, uint32_t len) YV_NOEXCEPT;
/* Tells the sender's app that the text `body` arrived. */
int32_t yv_text_receipt(struct YvHandle*, uint64_t account, const uint8_t* user, uint32_t user_len, const uint8_t* body, uint32_t len) YV_NOEXCEPT;
/* kind 1: a text from `user`; 2: a receipt from `user` for the text `body` sent to them;
   3: the PBX's answer (`code`, a SIP status) to a text sent to `user`. */
struct YvTextEvent { uint64_t account_token; int32_t kind; int32_t code; uint32_t user_len; uint8_t user[32]; uint32_t len; uint8_t body[4096]; };
/* Next text event (oldest first). Returns 1 with an event, 0 when none. */
int32_t yv_text_next(struct YvHandle*, struct YvTextEvent*) YV_NOEXCEPT;
/* Media quality of a live call's audio stream. rtt_ms and jitter_ms are milliseconds, loss_tenths the
 * share of packets lost in tenths of a percent (25 = 2.5%); each is -1 until it is known (the round
 * trip needs the other end to send RTCP). srtp_active is 1 when the audio is carried over SRTP, 0 when not,
 * -1 until the stream is known. codec is the negotiated codec name, empty when unknown. */
struct YvCallQuality { int32_t rtt_ms; int32_t jitter_ms; int32_t loss_tenths; int32_t srtp_active; char codec[32]; };
int32_t yv_call_quality(struct YvHandle*, uint64_t token, struct YvCallQuality*) YV_NOEXCEPT;
#ifdef __cplusplus
}
#endif
