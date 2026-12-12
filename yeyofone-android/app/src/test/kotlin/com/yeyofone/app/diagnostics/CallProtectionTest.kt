package com.yeyofone.app.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CallProtectionTest {
    @Test
    fun `only TLS plus SRTP counts as encrypted`() {
        assertEquals(Protection.ENCRYPTED, protectionOf(tls = true, srtp = true))
        assertEquals(Protection.SETUP_ONLY, protectionOf(tls = true, srtp = false))
        assertEquals(Protection.NONE, protectionOf(tls = false, srtp = false))
    }

    @Test
    fun `SRTP keyed over an unprotected connection is not called encrypted`() {
        // SDES sends the key in the call setup, so without TLS it can be read by anyone on the path.
        assertEquals(Protection.AUDIO_KEYS_EXPOSED, protectionOf(tls = false, srtp = true))
    }

    @Test
    fun `nothing is claimed before the stream is known`() = assertNull(protectionOf(tls = true, srtp = null))
}
