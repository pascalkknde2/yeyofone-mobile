package com.yeyofone.app.diagnostics

import com.yeyofone.core.model.RegistrationState
import com.yeyofone.core.model.VoipError
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SetupChecksTest {
    private val registered = RegistrationState.Registered(Instant.now())

    @Test
    fun `a registered account with the microphone allowed is ready for the echo call`() {
        val checks = setupChecks(enabled = true, online = true, registration = registered, micAllowed = true)
        assertEquals(listOf(CheckState.PASS, CheckState.PASS), checks.map { it.state })
        assertTrue(checks.readyForEchoCall())
    }

    @Test
    fun `a failed registration carries its cause and blocks the call`() {
        val checks = setupChecks(true, true, RegistrationState.Failed(VoipError.Dns("nxdomain")), micAllowed = true)
        assertEquals(CheckState.FAIL, checks[0].state)
        assertEquals(Cause.SERVER_NOT_FOUND, checks[0].cause)
        assertFalse(checks.readyForEchoCall())
    }

    @Test
    fun `still connecting waits rather than fails`() {
        val checks = setupChecks(true, true, RegistrationState.Registering, micAllowed = true)
        assertEquals(CheckState.WAITING, checks[0].state)
        assertFalse(checks.readyForEchoCall())
    }

    @Test
    fun `a refused microphone blocks the call even when registered`() {
        val checks = setupChecks(true, true, registered, micAllowed = false)
        assertEquals(CheckState.FAIL, checks[1].state)
        assertFalse(checks.readyForEchoCall())
    }

    @Test
    fun `offline and turned off are reported as failures with their cause`() {
        assertEquals(Cause.NO_INTERNET, setupChecks(true, false, RegistrationState.Registering, true)[0].cause)
        assertEquals(Cause.TURNED_OFF, setupChecks(false, true, registered, true)[0].cause)
    }
}
