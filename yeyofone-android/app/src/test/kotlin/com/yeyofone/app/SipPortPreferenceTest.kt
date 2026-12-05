package com.yeyofone.app

import com.yeyofone.core.voip.pjsip.SipTransport
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SipPortPreferenceTest {
    private val all = setOf(SipTransport.UDP, SipTransport.TCP, SipTransport.TLS)

    @Test
    fun `first launch picks distinct ports in range`() {
        val ports = choosePorts(all, emptyMap(), Random(1))
        assertEquals(all, ports.keys)
        assertTrue(ports.values.all { it in SipPortPreference.RANGE })
        assertEquals(3, ports.values.toSet().size)
    }

    @Test
    fun `saved ports are kept on later launches`() {
        val first = choosePorts(all, emptyMap(), Random(1))
        assertEquals(first, choosePorts(all, first, Random(99)))
    }

    @Test
    fun `out-of-range or clashing saved ports are replaced`() {
        val saved = mapOf(SipTransport.UDP to 5060, SipTransport.TCP to 30000, SipTransport.TLS to 30000)
        val ports = choosePorts(all, saved, Random(7))
        assertEquals(30000, ports[SipTransport.TCP])
        assertTrue(ports.getValue(SipTransport.UDP) in SipPortPreference.RANGE)
        assertTrue(ports.getValue(SipTransport.TLS) != 30000)
        assertEquals(3, ports.values.toSet().size)
    }
}
