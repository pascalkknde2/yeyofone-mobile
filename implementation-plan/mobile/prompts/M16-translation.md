# M16 Live translation and multilingual notes

**Scope** — Both mobile clients. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#other-visible-or-planned-features) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Separate UI language, recorded notes and live translation in settings. Scope an initial language pair and measure latency and failure handling before promising live translation.

## Finding and acceptance criteria

Translate is informational. Existing call notes process recorded audio, and Android downloads an English Vosk model. An app-language or accent change does not supply live translated call audio. Clarify these three features in settings. If translation is selected, choose a language pair and verify a complete two-party conversation, latency and failure behavior.

## Source entry points

- [SettingsPages.kt](../../../yeyofone-android/app/src/main/kotlin/com/yeyofone/app/ui/settings/SettingsPages.kt)
- [SettingsPages.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/SettingsPages.swift)
- [CallNotesProcessor.kt](../../../yeyofone-android/app/src/main/kotlin/com/yeyofone/app/ai/CallNotesProcessor.kt)
- [CallNotes.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Model/CallNotes.swift)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update M16 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

**Done (6 December 2026): the three features are separated in settings; live translation stays deferred.**

**The three things, as they are**
1. *App language* (Settings › Language): changes YeyoFone's own text and menus (English, Spanish, French, German). Nothing else.
2. *Call notes* (from a recording): Android transcribes on the phone with the Vosk English model (about 40 MB, downloaded on first use); iOS uses Apple speech recognition fixed to `en-US`. English only on both; nothing is translated.
3. *Live translation of a call:* not built.

**What was misleading, and what changed**
- An **Auto-Translate** switch ("Translate incoming messages") saved a preference on both platforms that nothing read. Removed, with its strings.
- The section was titled "Voice & Translation". Android now titles it "Voice" and keeps **Voice Accent**, which is now actually used: the incoming-call announcement picks the chosen voice locale (it was stored but ignored). iOS had the same setting with no spoken announcement to apply it to (iOS announces through Siri's Announce Calls), so the setting is removed there.
- The Language page says it changes the app's text only and doesn't translate calls or messages. The Translate page says it is separate from App language and from call notes, which are English only for now.
- Checks: Android unit tests, release compile and lint-vital pass; iOS Release build passes; the Android Language page was viewed on the Samsung. The announcement's spoken accent was not listened to by ear.

**Options for live translation (if funded)**
1. *Captions only, one pair, cloud speech-to-text and translation.* Recommended first step: English ↔ Spanish, text under the call, not spoken. Audio leaves the device, so it needs a consent notice for both parties and a data-processing decision.
2. *Spoken translation.* Adds text-to-speech and a second audio path; latency and echo make it a later step.
3. *On-device.* Possible for recognition (Vosk models per language) but translation models are large; not suitable for mid-range phones.

**Acceptance if chosen (not run):** two phones holding a full two-party conversation in the chosen pair, caption delay measured end to end (target under about 2 s), and failure behaviour: the call is never affected, captions show "unavailable" and recover, and the other person is told captions are on.

**Outstanding product decision:** whether to fund live translation, the first language pair, and who pays for the cloud service (this also touches the AI add-on in M15).
