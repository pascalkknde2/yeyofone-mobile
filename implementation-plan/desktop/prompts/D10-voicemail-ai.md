# D10 Voicemail and AI notes

**Scope** — Desktop + PBX. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#integration-and-release-work) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Test a real WAV voicemail and two-speaker recording through the existing pipeline. Record unsupported formats and only add decoding for formats promised to users.

## Finding and acceptance criteria

The PBX can return WAV or MP3. The desktop client accepts RIFF audio and rejects MP3 for transcription. Notes are post-call. Local Whisper processes audio, and the optional summary service receives transcript text and call facts. For WAV, verify a real voicemail and a two-speaker recording through transcription, search and notes. Add MP3 decoding if the target PBX uses it.

## Source entry points

- [api.php](../../../yeyofone-desktop/pbx/yeyofone/api.php)
- [pbx.rs](../../../yeyofone-desktop/src-tauri/src/pbx.rs)
- [ai-notes.md](../../../yeyofone-desktop/docs/ai-notes.md)

## Handoff

Capture the baseline first. Where a required device, account or service is unavailable, record the exact prerequisite and the checks still pending. Update D10 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

Run on 2026-12-17 on this Mac with the installed `ggml-small.bin` model. Nothing left this computer: no AI service was called.

**Real WAV voicemail (PBX storage, mailbox 1005, 44 files, all WAV; no MP3 on this PBX).** 36.5 s, 8 kHz, copied read-only over SSH. Three segments, in French, about 8 s to transcribe: "Oui, bonjour. J'ai appelé pour savoir comment des choses marchent au niveau du département … vous avez reçu mon message, vous pouvez me rappeler sur mon numéro 1001. Merci." Search found it by the word "caller" from the saved text. The other voicemails are silent or a hang-up (3 s or less, no sound); they correctly give no transcript.

**Real call recording (two tracks).** Transcribed with the right speaker labels on the real "you" and "them" tracks and found by search.

**Two-speaker dialogue.** Two synthetic voices, one per track, four turns. Every line is on the right speaker, in time order, 51% share for "you", 3 switches, 0 interruptions.

**Bug found and fixed.** A speaker who started talking late was timed from the start of their track (a caller who spoke at 0:05 showed at 0:00), and one line's tail swallowed the next. Segment times are now corrected against where each track really has speech (`wav::speech_regions`, `wav::snap_span`; 5 unit tests).

**MP3 voicemail.** This PBX stores WAV only, but the add-on can serve MP3, so the desktop now accepts it: the file type is read from the first bytes, saved as `.mp3`, and decoded by macOS `afconvert` (test with a generated MP3). Only macOS can decode MP3 here; other systems would need a decoder.

**Commands**

```
YF_SPEECH_MODEL_DIR=<folder with ggml-small.bin> YF_VM_FILE=<voicemail.wav> \
YF_REC_DIR=<call-recordings folder> YF_REC_ID=<recording id> \
cargo test -p yeyofone-desktop --features whisper -- --ignored real_media --nocapture
YF_SPEECH_MODEL_DIR=<folder> cargo test -p yeyofone-desktop --features whisper -- --ignored two_speaker --nocapture
cargo test -p yeyofone-ai -p yeyofone-desktop --features whisper
```

**Still open**

- Notes from a live AI service on a real voicemail: needs your approval to send that transcript to the chosen provider (a Gemini key is already saved). The note request and reply handling are covered by the earlier provider tests with a stand-in server.
- The desktop app is not yet connected to the PBX add-on (needs a FusionPBX user with an API key and a linked extension), so the download-and-transcribe path through the app was not run end to end.
- MP3 on Windows or Linux.
