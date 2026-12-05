package com.yeyofone.app

import android.content.Context
import androidx.core.content.edit
import com.yeyofone.core.voip.pjsip.SipTransport
import kotlin.random.Random

/**
 * One local SIP port per transport, chosen on first use and kept for the install, so every launch
 * registers the same Contact and the PBX replaces the previous launch's binding instead of ringing
 * it until it expires (see M19's stale-registration finding).
 */
internal object SipPortPreference {
    private const val PREFS = "yeyofone_sip_ports"
    val RANGE = 20000..59999

    fun ports(context: Context, transports: Set<SipTransport>): Map<SipTransport, Int> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = transports.associateWith { prefs.getInt(it.name, 0) }
        val chosen = choosePorts(transports, saved)
        if (chosen != saved) prefs.edit { chosen.forEach { (transport, port) -> putInt(transport.name, port) } }
        return chosen
    }
}

/** Keeps saved ports that are in range and distinct; picks new distinct ones for the rest. */
internal fun choosePorts(
    transports: Set<SipTransport>,
    saved: Map<SipTransport, Int>,
    random: Random = Random.Default,
): Map<SipTransport, Int> {
    val result = mutableMapOf<SipTransport, Int>()
    for (transport in transports.sortedBy { it.ordinal }) {
        val existing = saved[transport]
        result[transport] = if (existing != null && existing in SipPortPreference.RANGE && existing !in result.values) {
            existing
        } else {
            generateSequence { random.nextInt(SipPortPreference.RANGE.first, SipPortPreference.RANGE.last + 1) }
                .first { it !in result.values && it !in saved.values }
        }
    }
    return result
}
