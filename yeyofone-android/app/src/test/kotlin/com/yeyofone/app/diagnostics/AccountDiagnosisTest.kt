package com.yeyofone.app.diagnostics

import com.yeyofone.core.model.RegistrationState
import com.yeyofone.core.model.VoipError
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class AccountDiagnosisTest {
    private fun failed(error: VoipError) = RegistrationState.Failed(error)

    @Test
    fun `the faults met in testing are each named`() {
        // Wrong password: the PBX answers 401/403 to the retried REGISTER.
        assertEquals(Diagnosis(Cause.WRONG_CREDENTIALS, 403), diagnose(true, true, failed(VoipError.SipResponse(403, "Forbidden"))))
        assertEquals(Cause.WRONG_CREDENTIALS, diagnose(true, true, failed(VoipError.Authentication("bad"))).cause)
        // Wrong port or blocked network: nothing answers.
        assertEquals(Cause.SERVER_NOT_ANSWERING, diagnose(true, true, failed(VoipError.Transport("timeout"))).cause)
        assertEquals(Cause.SERVER_NOT_ANSWERING, diagnose(true, true, failed(VoipError.SipResponse(408, "Timeout"))).cause)
        // Wrong host name.
        assertEquals(Cause.SERVER_NOT_FOUND, diagnose(true, true, failed(VoipError.Dns("nxdomain"))).cause)
        // TLS certificate or port mismatch.
        assertEquals(Cause.SECURE_CONNECTION_FAILED, diagnose(true, true, failed(VoipError.Tls("handshake"))).cause)
        // Airplane mode, even though the engine reports a failure it caused.
        assertEquals(Cause.NO_INTERNET, diagnose(true, false, failed(VoipError.Transport("timeout"))).cause)
    }

    @Test
    fun `healthy, connecting and disabled accounts`() {
        assertEquals(Cause.WORKING, diagnose(true, true, RegistrationState.Registered(Instant.now())).cause)
        assertEquals(Cause.WORKING, diagnose(true, true, RegistrationState.Refreshing).cause)
        assertEquals(Cause.CONNECTING, diagnose(true, true, RegistrationState.Registering).cause)
        assertEquals(Cause.TURNED_OFF, diagnose(false, true, failed(VoipError.Dns("x"))).cause)
        // A registered account stays "working" through a brief network blip.
        assertEquals(Cause.WORKING, diagnose(true, false, RegistrationState.Registered(Instant.now())).cause)
    }

    @Test
    fun `server answers are told apart`() {
        assertEquals(Cause.UNKNOWN_EXTENSION, diagnose(true, true, failed(VoipError.SipResponse(404, "Not Found"))).cause)
        assertEquals(Diagnosis(Cause.SERVER_REFUSED, 488), diagnose(true, true, failed(VoipError.SipResponse(488, "x"))))
        assertEquals(Cause.SETTINGS_INVALID, diagnose(true, true, failed(VoipError.InvalidConfiguration("bad"))).cause)
        assertEquals(Cause.NOT_REGISTERED, diagnose(true, true, RegistrationState.Unregistered).cause)
    }
}
