package com.yeyofone.core.voip

/** The SIP stack a process runs. PJSIP is the production default until the NexaCore acceptance gates pass. */
enum class VoipBackend { PJSIP, NEXACORE }

/**
 * Chooses the backend once per process. NexaCore runs only when it is asked for explicitly (a build
 * default or a remote value of exactly "nexacore") and the build contains it; everything else,
 * including a missing, blank, misspelled or unknown value, selects PJSIP. A remote value overrides the
 * build default in both directions, so "pjsip" is the rollback switch.
 *
 * The choice is read when the process starts and never re-evaluated while it lives: a backend never
 * changes under a live call, and there is no automatic fallback inside a process. Rolling back means
 * changing the flag; the next process start runs PJSIP.
 */
object VoipBackendSelection {
    const val NEXACORE_VALUE = "nexacore"
    const val PJSIP_VALUE = "pjsip"

    fun resolve(buildDefault: String?, remoteValue: String?, nexaCoreIncluded: Boolean): VoipBackend {
        val requested = remoteValue?.trim()?.takeIf { it.isNotEmpty() } ?: buildDefault?.trim().orEmpty()
        return if (nexaCoreIncluded && requested.equals(NEXACORE_VALUE, ignoreCase = true)) VoipBackend.NEXACORE else VoipBackend.PJSIP
    }
}
