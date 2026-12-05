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
