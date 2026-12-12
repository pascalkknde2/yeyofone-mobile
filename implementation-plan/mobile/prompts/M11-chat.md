# M11 Text chat and attachments

**Scope** — Both mobile clients. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#other-visible-or-planned-features) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Choose the transport and persistence contract. Deliver durable peer-to-peer text with observable send failures first. Track attachments separately after text passes.

## Finding and acceptance criteria

Android’s send action marks a message SENT in an in-memory conversation. iOS also appends to an in-memory thread. Neither send path delivers chat to a peer or restores it after restart. Attach, camera and voice-message actions show a coming-soon notice. Keep experimental entries gated until two devices can exchange persisted text, show failure and retry. Add attachments as a separate milestone.

## Source entry points

- [ChatViewModel.kt](../../../yeyofone-android/app/src/main/kotlin/com/yeyofone/app/ui/chat/ChatViewModel.kt)
- [ChatScreen.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/ChatScreen.swift)
- [AppStore.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Model/AppStore.swift)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update M11 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
