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
