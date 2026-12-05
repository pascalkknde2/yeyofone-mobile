# M06 iOS incoming-call preferences

**Scope** — iOS + Android. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#voice-mvp-gaps) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Apply the receiving account’s settings before ringing or answering. Cover DND, Allow Incoming, auto-answer and waiting interactions. Connect or disable the remaining alert controls on each platform.

## Finding and acceptance criteria

Preferences persist and call waiting reaches the engine. The incoming-call branches do not apply Allow Incoming, DND or Auto Answer before reporting a normal call. Flip-to-mute, announcement, vibration and ringtone controls also lack an identified call-delivery consumer. Android enforces allow/DND/auto-answer, but flip-to-mute and caller announcement are saved without enforcement. Enforce policy against the receiving account, including when another account has an active call. Define which alerts the OS controls. Hide or disable unsupported controls. Place a real call for each setting after restart and verify the observable result.

## Source entry points

- [SettingsScreens.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/SettingsScreens.swift)
- [AppStore.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Model/AppStore.swift)
- [CallCoordinator.kt](../../../yeyofone-android/core/calling/src/main/kotlin/com/yeyofone/core/calling/CallCoordinator.kt)
- [AccountPreferences.kt](../../../yeyofone-android/core/model/src/main/kotlin/com/yeyofone/core/model/AccountPreferences.kt)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update M06 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
