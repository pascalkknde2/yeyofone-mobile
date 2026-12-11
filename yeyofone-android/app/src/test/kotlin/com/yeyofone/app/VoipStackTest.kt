package com.yeyofone.app

import com.yeyofone.core.voip.EngineState
import com.yeyofone.core.voip.VoipBackend
import com.yeyofone.core.voip.nexacore.NexaCorePort
import com.yeyofone.core.voip.pjsip.PjsipEngineConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoipStackTest {
    private val port: () -> NexaCorePort = { error("the port is not built in these tests") }

    private fun stack(build: String?, remote: String?, withPort: Boolean) =
        VoipStack.create(build, remote, PjsipEngineConfiguration(), if (withPort) port else null).also { it.close() }

    @Test fun `a build without the NexaCore module has no port, so every flag value runs PJSIP`() {
        if (NexaCoreBackend.included) return   // A -PvoipBackend=nexacore build has the port; the tests below cover it.
        assertNull(NexaCoreBackend.portFactory(null))
        for (flag in listOf(null, "", "pjsip", "nexacore", "NEXACORE", "garbage")) {
            assertEquals(VoipBackend.PJSIP, stack(flag, null, withPort = false).backend, "flag=$flag")
        }
    }

    @Test fun `pjsip is the default even when a NexaCore port exists`() {
        assertEquals(VoipBackend.PJSIP, stack(null, null, withPort = true).backend)
        assertEquals(VoipBackend.PJSIP, stack("pjsip", null, withPort = true).backend)
    }

    @Test fun `nexacore runs only when asked for and present, and a remote value rolls it back`() {
        assertEquals(VoipBackend.NEXACORE, stack("nexacore", null, withPort = true).backend)
        assertEquals(VoipBackend.NEXACORE, stack(null, "nexacore", withPort = true).backend)
        assertEquals(VoipBackend.PJSIP, stack("nexacore", "pjsip", withPort = true).backend)
    }

    @Test fun `the stack starts uninitialized and its engine is the one the gateways share`() {
        val s = VoipStack.create("nexacore", null, PjsipEngineConfiguration(), port)
        assertEquals(EngineState.Uninitialized, s.engine.state.value)
        assertTrue(s.engine === s.registration)
        assertTrue(s.engine === s.calls)
        assertTrue(s.engine === s.handoff)
        s.close()
    }
}
