package com.yeyofone.core.model

enum class PreferenceToggle { AutoAnswer, CallWaiting, Voicemail, DoNotDisturb, AllowIncoming, Vibrate, FlipToMute, AnnounceCaller }

/**
 * Per-account incoming-call behavior, persisted and enforced against the account a call arrives
 * on. `CallCoordinator` applies [allowIncoming], [doNotDisturb], [callWaiting] and [autoAnswer]
 * before the call rings. The app's `IncomingCallService` applies [vibrate], [flipToMute] and
 * [announceCaller] while it rings.
 *
 * [autoAnswer] defaults to false: this preference was previously cosmetic (toggle existed but did
 * nothing), so defaulting it to true the moment it becomes real would silently make every
 * incoming call answer itself with no ring for anyone who had left the old, inert toggle on.
 */
data class AccountPreferences(
    val autoAnswer: Boolean = false,
    val callWaiting: Boolean = true,
    val voicemail: Boolean = false,
    val doNotDisturb: Boolean = false,
    val allowIncoming: Boolean = true,
    val vibrate: Boolean = true,
    val flipToMute: Boolean = true,
    val announceCaller: Boolean = false,
)
