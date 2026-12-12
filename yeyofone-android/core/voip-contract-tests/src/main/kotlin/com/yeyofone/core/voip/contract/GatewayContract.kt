package com.yeyofone.core.voip.contract

import com.yeyofone.core.model.CallDirection
import com.yeyofone.core.model.CallEndReason
import com.yeyofone.core.model.NatConfiguration
import com.yeyofone.core.model.SecurityMode
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.model.SipServerConfiguration
import com.yeyofone.core.model.TransportProtocol
import com.yeyofone.core.voip.EngineState
import com.yeyofone.core.voip.NativeCallEvent
import com.yeyofone.core.voip.NativeMediaEvent
import com.yeyofone.core.voip.NativeRegistrationEvent
import com.yeyofone.core.voip.NativeTransferEvent
import com.yeyofone.core.voip.SipCallGateway
import com.yeyofone.core.voip.SipEngine
import com.yeyofone.core.voip.SipHandoffGateway
import com.yeyofone.core.voip.SipRegistrationGateway
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * A backend under test plus a scripted far end. Each backend supplies one: PJSIP drives a fake endpoint,
 * NexaCore drives a fake engine port. Scenarios only use this surface, so both stacks are held to the same
 * observable behaviour at the gateway boundary.
 */
interface GatewayHarness {
    val engine: SipEngine
    val registration: SipRegistrationGateway
    val calls: SipCallGateway
    val handoff: SipHandoffGateway
    val scope: CoroutineScope
    val account: SipAccount

    /** The expiry the scripted registrar grants. */
    val grantedExpirySeconds: Int

    /** Lets all queued work and timers run. */
    suspend fun settle()

    // The scripted far end. [callId] is the app call ID the gateway returned or reported.
    suspend fun remoteRings(callId: String)
    suspend fun remoteAnswers(callId: String)
    suspend fun remoteBusy(callId: String)
    suspend fun remoteHangsUp(callId: String)
    /** The call ends because we hung up (the far end confirms the BYE). */
    suspend fun remoteConfirmsLocalHangup(callId: String)
    suspend fun remoteCallsIn(fromUser: String)
    suspend fun remoteTransferResult(callId: String, success: Boolean)
    /** Digits the gateway has sent to the far end for [callId]. */
    fun dtmfSent(callId: String): String
}

class Collector<T>(flow: Flow<T>, scope: CoroutineScope) {
    val items = mutableListOf<T>()
    init { scope.launch(start = CoroutineStart.UNDISPATCHED) { flow.collect { items += it } } }
}

/** The numbering the app's coordinators interpret (`NativeCallEvent.invState`). */
object InvState { const val CALLING = 1; const val INCOMING = 2; const val EARLY = 3; const val CONNECTING = 4; const val CONFIRMED = 5; const val DISCONNECTED = 6 }

fun NativeCallEvent.endedNormallyByRemote() =
    endError == null && (endReason == CallEndReason.REMOTE_HANGUP || (endReason == null && lastStatusCode in 200..299))

fun NativeCallEvent.endedBusy() = endError == null && (endReason == CallEndReason.BUSY || (endReason == null && lastStatusCode in setOf(486, 600)))

fun contractAccount() = SipAccount(
    id = SipAccountId("contract"),
    displayName = "Contract",
    username = "1000",
    server = SipServerConfiguration("pbx.example.com", "sip:pbx.example.com", null, 5060, TransportProtocol.UDP, SecurityMode.ALLOW_INSECURE),
    nat = NatConfiguration(),
)

object GatewayContract {
    val all: List<Pair<String, suspend (GatewayHarness) -> Unit>> = listOf(
        "engine starts and stops" to ::engineStartsAndStops,
        "registration reports a 2xx status and the granted expiry" to ::registrationReportsStatusAndExpiry,
        "outgoing call progresses and a local hangup ends it" to ::outgoingCallProgressesAndLocalHangupEnds,
        "incoming call can be answered" to ::incomingCallCanBeAnswered,
        "remote hangup ends the call normally" to ::remoteHangupEndsNormally,
        "busy is reported as busy" to ::busyIsReportedAsBusy,
        "mute and hold report the effective state" to ::muteAndHoldReportEffectiveState,
        "dtmf is sent" to ::dtmfIsSent,
        "unknown call ids are rejected" to ::unknownCallIdsAreRejected,
        "transfer reports a final result and a failure is never a success" to ::transferReportsFinalResult,
    )

    private suspend fun register(h: GatewayHarness) {
        h.engine.start()
        h.registration.createOrUpdate(h.account, "secret".toCharArray())
        h.registration.setRegistration(h.account.id, true)
        h.settle()
    }

    private suspend fun connectedOutgoing(h: GatewayHarness): String {
        register(h)
        val id = h.calls.makeCall(h.account.id, "sip:1001@pbx.example.com")
        h.settle()
        h.remoteRings(id); h.settle()
        h.remoteAnswers(id); h.settle()
        return id
    }

    suspend fun engineStartsAndStops(h: GatewayHarness) {
        assertEquals(EngineState.Uninitialized, h.engine.state.value)
        h.engine.start(); h.settle()
        assertEquals(EngineState.Running, h.engine.state.value)
        h.engine.start() // idempotent
        assertEquals(EngineState.Running, h.engine.state.value)
        h.engine.stop(); h.settle()
        assertEquals(EngineState.Stopped, h.engine.state.value)
    }

    suspend fun registrationReportsStatusAndExpiry(h: GatewayHarness) {
        val seen = Collector<NativeRegistrationEvent>(h.registration.events, h.scope)
        register(h)
        val event = assertNotNull(seen.items.lastOrNull { it.sipCode != null }, "a registration event")
        assertEquals(h.account.id, event.accountId)
        assertTrue(event.sipCode in 200..299, "status ${event.sipCode}")
        assertEquals(h.grantedExpirySeconds.toLong(), event.expirationSeconds)
    }

    suspend fun outgoingCallProgressesAndLocalHangupEnds(h: GatewayHarness) {
        val seen = Collector<NativeCallEvent>(h.calls.callEvents, h.scope)
        val id = connectedOutgoing(h)
        assertTrue(id.isNotBlank())
        h.calls.hangup(id); h.settle()
        h.remoteConfirmsLocalHangup(id); h.settle()
        val mine = seen.items.filter { it.callId == id }
        assertTrue(mine.all { it.direction == CallDirection.OUTGOING })
        val order = mine.map { it.invState }.filter { it in setOf(InvState.EARLY, InvState.CONFIRMED, InvState.DISCONNECTED) }
        assertEquals(listOf(InvState.EARLY, InvState.CONFIRMED, InvState.DISCONNECTED), order)
    }

    suspend fun incomingCallCanBeAnswered(h: GatewayHarness) {
        val seen = Collector<NativeCallEvent>(h.calls.callEvents, h.scope)
        register(h)
        h.remoteCallsIn("1001"); h.settle()
        val first = assertNotNull(seen.items.firstOrNull { it.invState == InvState.INCOMING }, "incoming event")
        assertEquals(CallDirection.INCOMING, first.direction)
        assertTrue("1001" in first.remoteUri)
        assertEquals(h.account.id, first.accountId)
        h.calls.answer(first.callId); h.settle()
        assertTrue(seen.items.any { it.callId == first.callId && it.invState == InvState.CONFIRMED }, "connected after answer")
    }

    suspend fun remoteHangupEndsNormally(h: GatewayHarness) {
        val seen = Collector<NativeCallEvent>(h.calls.callEvents, h.scope)
        val id = connectedOutgoing(h)
        h.remoteHangsUp(id); h.settle()
        val end = assertNotNull(seen.items.lastOrNull { it.callId == id && it.invState == InvState.DISCONNECTED })
        assertTrue(end.endedNormallyByRemote(), "ended normally: status=${end.lastStatusCode} reason=${end.endReason}")
    }

    suspend fun busyIsReportedAsBusy(h: GatewayHarness) {
        val seen = Collector<NativeCallEvent>(h.calls.callEvents, h.scope)
        register(h)
        val id = h.calls.makeCall(h.account.id, "sip:1001@pbx.example.com"); h.settle()
        h.remoteBusy(id); h.settle()
        val end = assertNotNull(seen.items.lastOrNull { it.callId == id && it.invState == InvState.DISCONNECTED })
        assertTrue(end.endedBusy(), "busy: status=${end.lastStatusCode} reason=${end.endReason}")
    }

    suspend fun muteAndHoldReportEffectiveState(h: GatewayHarness) {
        val media = Collector<NativeMediaEvent>(h.calls.mediaEvents, h.scope)
        val id = connectedOutgoing(h)
        h.calls.setMuted(id, true); h.settle()
        assertTrue(media.items.last { it.callId == id }.muted)
        h.calls.setHeld(id, true); h.settle()
        assertTrue(media.items.last { it.callId == id }.held)
        h.calls.setHeld(id, false); h.settle()
        assertEquals(false, media.items.last { it.callId == id }.held)
        h.calls.setMuted(id, false); h.settle()
        assertEquals(false, media.items.last { it.callId == id }.muted)
    }

    suspend fun dtmfIsSent(h: GatewayHarness) {
        val id = connectedOutgoing(h)
        h.calls.sendDtmf(id, '5'); h.settle()
        h.calls.sendDtmf(id, '#'); h.settle()
        assertEquals("5#", h.dtmfSent(id))
    }

    suspend fun unknownCallIdsAreRejected(h: GatewayHarness) {
        val seen = Collector<NativeCallEvent>(h.calls.callEvents, h.scope)
        register(h)
        // Sending DTMF to a call that does not exist fails. Answer and hangup may fail or do nothing (PJSIP ignores them, which
        // keeps a late hangup harmless), but a stale id must never act on, or report, any call.
        assertFails { h.calls.sendDtmf("no-such-call", '1') }
        runCatching { h.calls.answer("no-such-call") }
        runCatching { h.calls.hangup("no-such-call") }
        h.settle()
        assertTrue(seen.items.isEmpty(), "a stale id produced call events")
    }

    suspend fun transferReportsFinalResult(h: GatewayHarness) {
        val transfers = Collector<NativeTransferEvent>(h.calls.transferEvents, h.scope)
        val id = connectedOutgoing(h)
        h.calls.transfer(id, "sip:1002@pbx.example.com"); h.settle()
        h.remoteTransferResult(id, success = true); h.settle()
        val ok = assertNotNull(transfers.items.lastOrNull { it.callId == id && it.final }, "final transfer event")
        assertTrue(ok.statusCode in 200..299, "success status ${ok.statusCode}")

        val second = connectedOutgoing(h)
        h.calls.transfer(second, "sip:1003@pbx.example.com"); h.settle()
        h.remoteTransferResult(second, success = false); h.settle()
        val failed = assertNotNull(transfers.items.lastOrNull { it.callId == second && it.final }, "final failure event")
        assertTrue(failed.statusCode !in 200..299, "a failed transfer must not look like success: ${failed.statusCode}")
    }
}
