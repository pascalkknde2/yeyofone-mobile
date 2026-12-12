package com.yeyofone.core.voip.pjsip

import com.yeyofone.core.model.CallDirection
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.voip.NativeCallEvent
import com.yeyofone.core.voip.NativeMediaEvent
import com.yeyofone.core.voip.NativeRegistrationEvent
import com.yeyofone.core.voip.NativeTransferEvent
import com.yeyofone.core.voip.SipCallGateway
import com.yeyofone.core.voip.SipEngine
import com.yeyofone.core.voip.SipHandoffGateway
import com.yeyofone.core.voip.SipRegistrationGateway
import com.yeyofone.core.voip.contract.GatewayContract
import com.yeyofone.core.voip.contract.GatewayHarness
import com.yeyofone.core.voip.contract.InvState
import com.yeyofone.core.voip.contract.contractAccount
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The same gateway scenarios the NexaCore module runs, here against the PJSIP engine with a scripted endpoint.
 * This is the reference behaviour NexaCore has to match at the gateway boundary.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PjsipContractTest {
    private class ScriptedEndpoint : EndpointBackend {
        var registrationCallback: ((NativeRegistrationEvent) -> Unit)? = null
        var callListener: ((NativeCallEvent) -> Unit)? = null
        var mediaListener: ((NativeMediaEvent) -> Unit)? = null
        var transferListener: ((NativeTransferEvent) -> Unit)? = null
        val callCallbacks = mutableMapOf<String, (NativeCallEvent) -> Unit>()
        val calls = mutableMapOf<String, NativeCallEvent>()
        val dtmf = mutableMapOf<String, String>()
        val muted = mutableSetOf<String>()
        val held = mutableSetOf<String>()
        var granted = 300
        private var counter = 0

        override fun create() = Unit
        override fun initialize(configuration: PjsipEngineConfiguration) = Unit
        override fun createTransports(transports: Set<SipTransport>, localPorts: Map<SipTransport, Int>) = Unit
        override fun start() = Unit
        override fun destroy() = Unit
        override fun setCallEventListener(callback: (NativeCallEvent) -> Unit) { callListener = callback }
        override fun setMediaEventListener(callback: (NativeMediaEvent) -> Unit) { mediaListener = callback }
        override fun setTransferEventListener(callback: (NativeTransferEvent) -> Unit) { transferListener = callback }

        override fun createOrUpdateAccount(account: SipAccount, password: CharArray, callback: (NativeRegistrationEvent) -> Unit) {
            registrationCallback = callback
        }
        override fun setRegistration(accountId: SipAccountId, renew: Boolean) {
            if (renew) registrationCallback?.invoke(NativeRegistrationEvent(accountId, 200, "OK", granted.toLong()))
        }

        fun emit(callId: String, state: Int, status: Int = 0) {
            val previous = calls.getValue(callId)
            val event = previous.copy(invState = state, lastStatusCode = status)
            calls[callId] = event
            (callCallbacks[callId] ?: callListener)?.invoke(event)
        }

        override fun makeCall(accountId: SipAccountId, destination: String, callback: (NativeCallEvent) -> Unit): String {
            val id = "pjsip-call-${++counter}"
            callCallbacks[id] = callback
            calls[id] = NativeCallEvent(id, accountId, destination, CallDirection.OUTGOING, InvState.CALLING, 0, null)
            callback(calls.getValue(id))
            return id
        }
        fun incoming(from: String, accountId: SipAccountId) {
            val id = "pjsip-call-${++counter}"
            calls[id] = NativeCallEvent(id, accountId, "sip:$from@pbx.example.com", CallDirection.INCOMING, InvState.INCOMING, 0, null)
            callListener?.invoke(calls.getValue(id))
        }
        // Like Pjsua2EndpointBackend: answer and hangup of an unknown call are ignored, DTMF throws.
        override fun answerCall(callId: String) { if (callId in calls) emit(callId, InvState.CONFIRMED, 200) }
        override fun hangupCall(callId: String) = Unit
        override fun sendDtmf(callId: String, digit: Char) { checkNotNull(calls[callId]) { "Native call does not exist" }; dtmf[callId] = dtmf[callId].orEmpty() + digit }
        override fun transferCall(callId: String, destination: String) = Unit
        override fun setMuted(callId: String, muted: Boolean) {
            if (muted) this.muted += callId else this.muted -= callId
            mediaListener?.invoke(NativeMediaEvent(callId, callId in this.muted, callId in held))
        }
        override fun setHeld(callId: String, held: Boolean) {
            if (held) this.held += callId else this.held -= callId
            mediaListener?.invoke(NativeMediaEvent(callId, callId in muted, callId in this.held))
        }
    }

    private class Harness(testScope: TestScope) : GatewayHarness {
        val backend = ScriptedEndpoint()
        val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        val pjsip = PjsipEngine(backend, PjsipEngineConfiguration(), dispatcher)
        override val engine: SipEngine get() = pjsip
        override val registration: SipRegistrationGateway get() = pjsip
        override val calls: SipCallGateway get() = pjsip
        override val handoff: SipHandoffGateway get() = pjsip
        override val scope: CoroutineScope = testScope.backgroundScope
        override val account: SipAccount = contractAccount()
        override val grantedExpirySeconds: Int get() = backend.granted
        private val scheduler = testScope.testScheduler
        override suspend fun settle() { scheduler.runCurrent() }
        override suspend fun remoteRings(callId: String) = backend.emit(callId, InvState.EARLY, 180)
        override suspend fun remoteAnswers(callId: String) = backend.emit(callId, InvState.CONFIRMED, 200)
        override suspend fun remoteBusy(callId: String) = backend.emit(callId, InvState.DISCONNECTED, 486)
        override suspend fun remoteHangsUp(callId: String) = backend.emit(callId, InvState.DISCONNECTED, 200)
        override suspend fun remoteConfirmsLocalHangup(callId: String) = backend.emit(callId, InvState.DISCONNECTED, 200)
        override suspend fun remoteCallsIn(fromUser: String) = backend.incoming(fromUser, account.id)
        override suspend fun remoteTransferResult(callId: String, success: Boolean) {
            backend.transferListener?.invoke(NativeTransferEvent(callId, if (success) 200 else 503, null, final = true))
        }
        override fun dtmfSent(callId: String): String = backend.dtmf[callId].orEmpty()
    }

    private fun run(name: String) = runTest { GatewayContract.all.single { it.first == name }.second(Harness(this)) }

    @Test fun `scenario list is complete`() = assertEquals(10, GatewayContract.all.size)
    @Test fun `engine starts and stops`() = run("engine starts and stops")
    @Test fun `registration reports a 2xx status and the granted expiry`() = run("registration reports a 2xx status and the granted expiry")
    @Test fun `outgoing call progresses and a local hangup ends it`() = run("outgoing call progresses and a local hangup ends it")
    @Test fun `incoming call can be answered`() = run("incoming call can be answered")
    @Test fun `remote hangup ends the call normally`() = run("remote hangup ends the call normally")
    @Test fun `busy is reported as busy`() = run("busy is reported as busy")
    @Test fun `mute and hold report the effective state`() = run("mute and hold report the effective state")
    @Test fun `dtmf is sent`() = run("dtmf is sent")
    @Test fun `unknown call ids are rejected`() = run("unknown call ids are rejected")
    @Test fun `transfer reports a final result and a failure is never a success`() =
        run("transfer reports a final result and a failure is never a success")
}
