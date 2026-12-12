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

## Verification

**Decision (6 December 2026): text goes over SIP MESSAGE through the PBX** (`text/plain`, up to 4096 bytes, between extensions on the account's domain). Options not taken: a relay-hosted store-and-forward service (needs a new backend; the relay isn't deployed) and deferring chat. Attachments, camera and voice messages stay a separate milestone and still show "Coming soon".

**What was built (both platforms)**
- The shared bridge got `yv_text_send`, `yv_text_receipt` and `yv_text_next` (additive; desktop unchanged). Android uses PJSUA2's `Buddy.sendInstantMessage` and the same callbacks.
- History is saved on the device (Android `chat.json`, iOS `chat` in the app's Application Support), 500 texts per person.
- The chat tab is now shown in release builds on both platforms, with an unread count per contact.

**Finding that shaped the design:** FreeSWITCH answers `202 Accepted` to a text even when the recipient's app is stopped or its registration is stale, and the text is then lost (reproduced: Moto app force-stopped, Samsung sent, `text answered: 202 Accepted`, never arrived). So a PBX answer can't mean delivered. The receiving app now returns a receipt (`application/vnd.yeyofone.receipt`, body is the original text):
- one tick: the PBX accepted it; two ticks: the other app confirmed it;
- no PBX answer in 20 s, a refusal, or no receipt within 30 s of acceptance: "Not delivered · Tap to retry";
- a text still waiting when the app stops is shown as not delivered on the next launch.

**Device evidence (6 December 2026)**
- Android, Samsung (1001) ↔ Moto (1005), debug builds: send, receive, reply; both threads intact after force-stopping and relaunching both apps; recipient stopped → "Not delivered" after 30 s → recipient started → retry → two ticks, text on the Moto.
- iPhone (1008) ↔ Samsung, `ChatDeviceTests` over USB: iPhone → Samsung delivered (two ticks) and shown on the Samsung; Samsung → iPhone received within 2 s (list preview, thread); Samsung app stopped → iPhone shows "Not delivered" after 33 s → Samsung started → retry → delivered; texts still present after relaunching the iPhone app.
- Fixed on the way: with the keyboard open, the Android chat screen was pushed up by twice the keyboard height (the system resized the window and `imePadding` added the same again). `MainActivity` now uses `windowSoftInputMode="adjustNothing"` so Compose owns the keyboard inset; checked on the Samsung and Moto.

**Tests:** Android `ChatCoordinatorTest` and `ChatViewModelTest` (status rules, timeouts, receipts, restart); iOS `tests/ChatLogTests.swift`; device scripts `YeyofoneUITests/ChatDeviceTests.swift` (`TEST_RUNNER_YF_M11=send|receive|offline|persist`).

**Known limits / remaining work**
- A text only arrives while the other app is running and registered. Android keeps its registration in a service, but shows no notification for a text yet (only the unread count). iOS gets texts only in the foreground until PushKit (M04). The PBX doesn't queue, so the sender retries.
- Apps that don't send receipts (anything older than this change) show "Not delivered" although the text arrived; a retry would duplicate it.
- A text is sent from the first enabled account; there's no per-conversation account choice.
- Desktop has no text chat.

## Android notification for new texts (6 December 2026)

A text that arrives while no YeyoFone screen is showing now raises a notification on Android, from the connection the app already keeps to the PBX. Tapping it opens that conversation; reading the conversation, or tapping, removes it. While a screen is showing, nothing is posted, since the unread count on the Chat list covers that.

- **Privacy:** the notification is private on the lock screen. It shows only "New message" there, not the sender or the text; both appear once the phone is unlocked.
- **Channel:** "Messages" (high importance), so the person can mute it separately from calls.
- **Name:** the contact's name if the extension is in Contacts, otherwise the extension.
- **Opening it:** the tap intent accepts only a plain extension (letters, digits and `. _ + -`, up to 32 characters), so another app can't make YeyoFone open an arbitrary string.

**Evidence (Samsung, debug build; Moto sending):** with the Samsung on its home screen, a text from the Moto produced a "Sarah Ndion — Notify test from Moto" notification in the YeyoFone group; tapping it opened that conversation with the text at the bottom and the notification was gone from the active list afterwards (1 before, 0 after). With the app open on its Home screen, a text from the Moto posted none (0 active). Unit tests (`ChatCoordinatorTest`: incoming callback once per text, read callback; `ChatNotificationIntentTest`), release compile and lint pass.

**Not done**
- One notification per person, replaced by each new text; a burst shows only the latest, not a stack of lines or a reply action.
- Texts arrive only while the phone's connection to the PBX is up. If Android has stopped the service (battery limits) or the phone is offline, the text is lost, as the PBX does not queue (see the limits above). Push through the relay (M05) is the fix.
- iOS has no equivalent: a background iPhone is not registered until PushKit (M04).
- Not checked: the lock-screen appearance on the device, and the notification permission prompt on a fresh install (the Samsung already had it allowed).
