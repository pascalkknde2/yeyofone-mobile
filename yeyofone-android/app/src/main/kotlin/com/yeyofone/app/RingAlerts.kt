package com.yeyofone.app

import com.yeyofone.core.model.AccountPreferences

/**
 * The alerts [IncomingCallService] plays for a ringing call. They come from the receiving
 * account's preferences and the phone's ringer mode. The ringtone itself follows the ringer
 * mode through the ring stream. Vibration stops only when the phone is silenced. The caller is
 * announced only when the phone may ring aloud.
 */
internal data class RingAlerts(val vibrate: Boolean, val announce: Boolean, val flipToMute: Boolean) {
    enum class RingerMode { NORMAL, VIBRATE, SILENT }

    companion object {
        fun from(preferences: AccountPreferences, ringerMode: RingerMode) = RingAlerts(
            vibrate = preferences.vibrate && ringerMode != RingerMode.SILENT,
            announce = preferences.announceCaller && ringerMode == RingerMode.NORMAL,
            flipToMute = preferences.flipToMute,
        )
    }
}

/**
 * Flip to Mute: reports a mute once the phone is turned face down. The phone must first be seen
 * in another position, so a call that arrives while it already lies face down still rings.
 */
internal class FlipDetector {
    private var seenFaceUp = false

    /** [z] is the accelerometer's z axis in m/s² (about -9.8 face down). Returns true to mute. */
    fun onAcceleration(z: Float): Boolean {
        if (z > FACE_DOWN_Z) {
            seenFaceUp = true
            return false
        }
        return seenFaceUp
    }

    private companion object {
        const val FACE_DOWN_Z = -8.0f
    }
}
