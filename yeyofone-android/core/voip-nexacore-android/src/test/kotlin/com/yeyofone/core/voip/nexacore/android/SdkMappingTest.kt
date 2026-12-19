package com.yeyofone.core.voip.nexacore.android

import com.nexacore.AccountId
import com.nexacore.AccountSnapshot
import com.nexacore.AccountTransport
import com.nexacore.CallFailure
import com.nexacore.CallId
import com.nexacore.CallOutcome
import com.nexacore.CallSnapshot
import com.nexacore.CallState
import com.nexacore.CallTransfer
import com.nexacore.EngineEvent
import com.nexacore.RegistrationFailure
import com.nexacore.RegistrationState
import com.nexacore.SrtpMode
import com.nexacore.TlsFailure
import com.yeyofone.core.voip.nexacore.NcAccountConfiguration
import com.yeyofone.core.voip.nexacore.NcAccountRef
import com.yeyofone.core.voip.nexacore.NcCallFailure
import com.yeyofone.core.voip.nexacore.NcCallOutcome
import com.yeyofone.core.voip.nexacore.NcCallRef
import com.yeyofone.core.voip.nexacore.NcCallState
import com.yeyofone.core.voip.nexacore.NcEventKind
import com.yeyofone.core.voip.nexacore.NcRegistrationFailure
import com.yeyofone.core.voip.nexacore.NcRegistrationState
import com.yeyofone.core.voip.nexacore.NcTlsFailure
import com.yeyofone.core.voip.nexacore.NcTransferState
import com.yeyofone.core.voip.nexacore.NcTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Runs on the JVM against the SDK's data classes and enums only: no Engine is created, so the JNI library is never loaded. */
class SdkMappingTest {
    private enum class Future { BRAND_NEW_STATE }

    @Test fun `every SDK enum value has an adapter value of the same name`() {
        RegistrationState.entries.forEach { assertEquals(it.name, it.mapByName(NcRegistrationState.UNKNOWN).name) }
        RegistrationFailure.entries.forEach { assertEquals(it.name, it.mapByName(NcRegistrationFailure.UNKNOWN).name) }
        CallState.entries.forEach { assertEquals(it.name, it.mapByName(NcCallState.UNKNOWN).name) }
        CallOutcome.entries.forEach { assertEquals(it.name, it.mapByName(NcCallOutcome.UNKNOWN).name) }
        CallFailure.entries.forEach { assertEquals(it.name, it.mapByName(NcCallFailure.UNKNOWN).name) }
        TlsFailure.entries.forEach { assertEquals(it.name, it.toNc().name) }
        CallTransfer.State.entries.forEach { assertEquals(it.name, it.mapByName(NcTransferState.UNRECOGNISED).name) }
        NcTransport.entries.forEach { assertEquals(it.name, it.toSdk().name) }
    }

    @Test fun `an SDK value the adapter does not know becomes the explicit fallback, never a neighbour`() {
        assertEquals(NcCallState.UNKNOWN, Future.BRAND_NEW_STATE.mapByName(NcCallState.UNKNOWN))
        assertEquals(NcTlsFailure.OTHER, Future.BRAND_NEW_STATE.mapByName(NcTlsFailure.OTHER))
    }

    @Test fun `snapshots and events keep their identities and decoded flags`() {
        val account = AccountId(7, 2, 1)
        val accountSnapshot = AccountSnapshot(account, RegistrationState.FAILED.code, 1 or (RegistrationFailure.FORBIDDEN.code shl 8)).toNc()
        assertEquals(NcAccountRef(7, 2, 1), accountSnapshot.account)
        assertEquals(NcRegistrationState.FAILED, accountSnapshot.state)
        assertEquals(NcRegistrationFailure.FORBIDDEN, accountSnapshot.failure)

        val call = CallSnapshot(CallState.CONNECTED.code, CallOutcome.NONE.code, 1 or 4 or 128, account, "peer").toNc()
        assertEquals(NcCallState.CONNECTED, call.state)
        assertTrue(call.locallyHeld && call.muted && call.secure)
        assertEquals("peer", call.remoteParty)

        val event = EngineEvent(9, 4, 0, null, 0, 0, account, CallId(7, 3, 0), 4, 0).toNc()
        assertEquals(NcEventKind.CALL_CHANGED, event.kind)
        assertEquals(NcCallRef(7, 3, 0), event.call)
        assertEquals(NcEventKind.OTHER, eventKindOf(99))
    }

    @Test fun `capability bits decode one by one`() {
        val none = capabilitiesOf(0)
        assertFalse(none.tls || none.srtp || none.turn || none.callTransfer || none.callHandoff || none.concurrentCalls || none.tlsPinning)
        assertTrue(capabilitiesOf(8192).turn)
        assertTrue(capabilitiesOf(1L shl 26).tls)
        assertTrue(capabilitiesOf(1L shl 29).callHandoff)
        assertTrue(supportsRecovery(32768))
        assertFalse(supportsRecovery(8192))
    }

    @Test fun `account settings carry every field across, secure media included`() {
        val sdk = NcAccountConfiguration(
            domain = "example.test", username = "u", password = "p", authUsername = "a", registrarHost = "r.example.test", registrarPort = 5061,
            userAgent = "ua", stunServer = "", iceMode = 2, registerExpirySeconds = 300, transport = NcTransport.TLS,
            turnServer = "t.example.test", turnUsername = "tu", turnPassword = "tp", tlsTrustAnchorsPem = "", tlsServerName = "n.example.test",
            srtpRequired = true,
        ).toSdk()
        assertEquals(AccountTransport.TLS, sdk.transport)
        assertEquals(SrtpMode.REQUIRED, sdk.srtp)
        assertEquals(2, sdk.ice)
        assertEquals(5061, sdk.registrarPort)
        assertEquals("tp", sdk.turnPassword)
        assertEquals("n.example.test", sdk.tlsServerName)
    }
}
