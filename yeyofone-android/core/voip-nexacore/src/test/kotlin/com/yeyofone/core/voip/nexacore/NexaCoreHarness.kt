package com.yeyofone.core.voip.nexacore

import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.voip.SipCallGateway
import com.yeyofone.core.voip.SipEngine
import com.yeyofone.core.voip.SipHandoffGateway
import com.yeyofone.core.voip.SipRegistrationGateway
import com.yeyofone.core.voip.contract.GatewayHarness
import com.yeyofone.core.voip.contract.contractAccount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope

@OptIn(ExperimentalCoroutinesApi::class)
class NexaCoreHarness(
    testScope: TestScope,
    val port: FakeNexaCorePort = FakeNexaCorePort(),
    options: NexaCoreOptions = NexaCoreOptions(pollIntervalMilliseconds = 5),
    factory: (() -> NexaCorePort)? = null,
) : GatewayHarness {
    val scheduler = testScope.testScheduler
    val dispatcher = StandardTestDispatcher(scheduler)
    var portsCreated = 0
    val nexa = NexaCoreEngine(
        portFactory = { portsCreated++; factory?.invoke() ?: port },
        dispatcher = dispatcher,
        options = options,
        nowMilliseconds = { scheduler.currentTime },
    )
    override val engine: SipEngine get() = nexa
    override val registration: SipRegistrationGateway get() = nexa
    override val calls: SipCallGateway get() = nexa
    override val handoff: SipHandoffGateway get() = nexa
    override val scope: CoroutineScope = testScope.backgroundScope
    override val account: SipAccount = contractAccount()
    override val grantedExpirySeconds: Int get() = port.grantedExpirySeconds

    init {
        // However the test ends (including a failed assertion) the engine's drain loop must stop, or runTest never goes idle.
        testScope.backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { nexa.close() }
        }
    }

    private val known = LinkedHashMap<String, FakeNexaCorePort.FakeCall>()
    fun fake(callId: String): FakeNexaCorePort.FakeCall =
        known.getOrPut(callId) { port.calls.values.first { it !in known.values } }

    override suspend fun settle() { delay(100) }

    override suspend fun remoteRings(callId: String) = port.setCallState(fake(callId), NcCallState.EARLY)
    override suspend fun remoteAnswers(callId: String) = port.setCallState(fake(callId), NcCallState.CONNECTED, sipStatus = 200)
    override suspend fun remoteBusy(callId: String) =
        port.setCallState(fake(callId), NcCallState.ENDED, NcCallOutcome.BUSY, sipStatus = 486)
    override suspend fun remoteHangsUp(callId: String) =
        port.setCallState(fake(callId), NcCallState.ENDED, NcCallOutcome.COMPLETED, sipStatus = 200)
    override suspend fun remoteConfirmsLocalHangup(callId: String) = remoteHangsUp(callId)
    override suspend fun remoteCallsIn(fromUser: String) { port.incomingCall("sip:$fromUser@pbx.example.com") }
    override suspend fun remoteTransferResult(callId: String, success: Boolean) {
        // The failure case carries a 202 from the REFER: it must never be reported as a success.
        if (success) port.setTransfer(fake(callId), NcTransferState.SUCCEEDED, sip = 202, progress = 200)
        else port.setTransfer(fake(callId), NcTransferState.FAILED, sip = 202, progress = null)
    }
    override fun dtmfSent(callId: String): String = fake(callId).dtmf
}
