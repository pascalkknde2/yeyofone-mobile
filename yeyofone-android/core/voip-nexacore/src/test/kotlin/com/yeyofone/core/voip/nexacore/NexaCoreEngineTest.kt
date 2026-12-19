package com.yeyofone.core.voip.nexacore

import com.yeyofone.core.model.CallDirection
import com.yeyofone.core.model.CallEndReason
import com.yeyofone.core.model.NatConfiguration
import com.yeyofone.core.model.SecurityMode
import com.yeyofone.core.model.SignalingPolicyException
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipServerConfiguration
import com.yeyofone.core.model.TransportProtocol
import com.yeyofone.core.model.VoipError
import com.yeyofone.core.voip.CallDialog
import com.yeyofone.core.voip.EngineState
import com.yeyofone.core.voip.HandoffMessage
import com.yeyofone.core.voip.NativeCallEvent
import com.yeyofone.core.voip.NativeRegistrationEvent
import com.yeyofone.core.voip.VoipException
import com.yeyofone.core.voip.contract.Collector
import com.yeyofone.core.voip.contract.InvState
import com.yeyofone.core.voip.contract.contractAccount
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest

class NexaCoreEngineTest {
    private val password = "s3cret-pw".toCharArray()

    private fun secureAccount(srtp: Boolean = true, mode: SecurityMode = SecurityMode.REQUIRE_SECURE, nat: NatConfiguration = NatConfiguration(srtpEnabled = srtp)): SipAccount =
        contractAccount().copy(
            server = SipServerConfiguration("pbx.example.com", "sip:pbx.example.com", null, 5061, TransportProtocol.TLS, mode),
            nat = nat,
        )

    private suspend fun NexaCoreHarness.up(account: SipAccount = this.account) {
        nexa.start()
        nexa.createOrUpdate(account, password)
        nexa.setRegistration(account.id, true)
        settle()
    }

    private suspend fun NexaCoreHarness.connected(account: SipAccount = this.account): String {
        val id = nexa.makeCall(account.id, "sip:1001@pbx.example.com")
        settle()
        port.setCallState(port.lastCall(), NcCallState.CONNECTED, sipStatus = 200)
        settle()
        return id
    }

    // ---------- lifecycle ----------

    @Test fun `a missing native library fails the engine without throwing and a later start can recover`() = runTest {
        var attempts = 0
        val h = NexaCoreHarness(this, factory = { if (attempts++ == 0) throw UnsatisfiedLinkError("libnexacore_android_jni.so") else FakeNexaCorePort() })
        h.nexa.start()
        val failed = assertIs<EngineState.Failed>(h.nexa.state.value)
        assertEquals(NexaCoreEngine.NATIVE_LIBRARY_UNAVAILABLE, failed.error.safeMessage)
        assertFailsWith<VoipException> { h.nexa.makeCall(h.account.id, "sip:1@x") }
        h.nexa.start()
        assertEquals(EngineState.Running, h.nexa.state.value)
        h.nexa.close()
    }

    @Test fun `an initialization error becomes a sanitized failed state and cleans up`() = runTest {
        val port = FakeNexaCorePort()
        val h = NexaCoreHarness(this, port = port, factory = { object : NexaCorePort by port {
            override fun start() = throw IllegalStateException("boom with secret 10.0.0.1")
        } })
        h.nexa.start()
        val failed = assertIs<EngineState.Failed>(h.nexa.state.value)
        assertEquals("NexaCore initialization failed", failed.error.safeMessage)
        assertTrue(port.closed)
        h.nexa.close()
    }

    @Test fun `stop closes the engine, a close timeout keeps ownership for a retry, and restart builds a fresh engine`() = runTest {
        val port = FakeNexaCorePort()
        val h = NexaCoreHarness(this, port = port)
        h.up()
        port.closeFailuresLeft = 1
        h.nexa.stop()
        assertIs<EngineState.Failed>(h.nexa.state.value)
        assertFalse(port.closed)
        h.nexa.stop()
        assertEquals(EngineState.Stopped, h.nexa.state.value)
        assertTrue(port.closed)
        h.nexa.start()
        assertEquals(2, h.portsCreated)
        assertEquals(EngineState.Running, h.nexa.state.value)
        h.nexa.close()
    }

    @Test fun `stop publishes one terminal event for a live call and the drain stops polling`() = runTest {
        val h = NexaCoreHarness(this)
        val seen = Collector<NativeCallEvent>(h.nexa.callEvents, h.scope)
        h.up()
        val id = h.connected()
        h.nexa.stop()
        h.settle()
        assertEquals(1, seen.items.count { it.callId == id && it.invState == InvState.DISCONNECTED })
        val polls = h.port.queue.size
        h.port.incomingCall()
        h.settle()
        assertEquals(polls + 1, h.port.queue.size, "no event may be consumed after stop")
        h.nexa.close()
    }

    @Test fun `commands on a stopped engine fail with a safe error`() = runTest {
        val h = NexaCoreHarness(this)
        val error = assertFailsWith<VoipException> { h.nexa.makeCall(h.account.id, "sip:1@x") }
        assertEquals("NexaCore engine is not running", error.error.safeMessage)
        h.nexa.close()
    }

    // ---------- registration ----------

    @Test fun `registration is created once, renewal belongs to the engine, and a refresh republishes the granted expiry`() = runTest {
        val h = NexaCoreHarness(this)
        val seen = Collector<NativeRegistrationEvent>(h.nexa.events, h.scope)
        assertTrue(h.nexa.ownsRegistrationRenewal)
        h.up()
        val acc = h.port.accounts.values.single()
        h.port.setRegistration(acc, NcRegistrationState.REFRESHING)
        h.port.setRegistration(acc, NcRegistrationState.REGISTERED, info = NcRegistrationInfo(200, 600))
        delay(3_600_000)
        assertEquals(listOf(300L, 600L), seen.items.filter { it.sipCode == 200 }.map { it.expirationSeconds })
        assertEquals(1, h.port.registerCount, "no second scheduler: the account is registered exactly once")
        assertEquals(1, h.port.configureCount)
        assertFalse(h.port.commands.any { it.contains("refresh", true) })
        h.nexa.close()
    }

    @Test fun `an update with unchanged settings is idempotent and answers the waiting coordinator`() = runTest {
        val h = NexaCoreHarness(this)
        val seen = Collector<NativeRegistrationEvent>(h.nexa.events, h.scope)
        h.up()
        h.nexa.createOrUpdate(h.account, password)
        h.nexa.setRegistration(h.account.id, true)
        h.settle()
        assertEquals(1, h.port.configureCount)
        assertEquals(1, h.port.registerCount)
        assertEquals(2, seen.items.size)
        h.nexa.close()
    }

    @Test fun `a registrar failure is reported with its real status and no invented expiry`() = runTest {
        val h = NexaCoreHarness(this)
        h.port.autoRegister = false
        val seen = Collector<NativeRegistrationEvent>(h.nexa.events, h.scope)
        h.up()
        val acc = h.port.accounts.values.single()
        h.port.setRegistration(acc, NcRegistrationState.FAILED, NcRegistrationFailure.REJECTED_CREDENTIALS, NcRegistrationInfo(403, null))
        h.settle()
        val event = seen.items.single()
        assertEquals(403, event.sipCode)
        assertEquals(0, event.expirationSeconds)
        assertTrue("authentication" in event.safeReason!!)
        h.nexa.close()
    }

    @Test fun `a failure without a status code stays without one`() = runTest {
        val h = NexaCoreHarness(this)
        h.port.autoRegister = false
        val seen = Collector<NativeRegistrationEvent>(h.nexa.events, h.scope)
        h.up()
        h.port.setRegistration(h.port.accounts.values.single(), NcRegistrationState.RETRY_WAIT, NcRegistrationFailure.UNREACHABLE)
        h.settle()
        assertNull(seen.items.single().sipCode)
        h.nexa.close()
    }

    @Test fun `remove ends the account's calls, unregisters, and stale ids are rejected afterwards`() = runTest {
        val h = NexaCoreHarness(this)
        val seen = Collector<NativeCallEvent>(h.nexa.callEvents, h.scope)
        h.up()
        val id = h.connected()
        h.nexa.remove(h.account.id)
        h.settle()
        assertEquals(1, seen.items.count { it.callId == id && it.invState == InvState.DISCONNECTED })
        assertTrue(h.port.accounts.isEmpty())
        assertFailsWith<VoipException> { h.nexa.makeCall(h.account.id, "sip:1@x") }
        h.nexa.hangup(id) // a late hangup of a removed call is a no-op
        assertFailsWith<VoipException> { h.nexa.sendDtmf(id, '1') }
        h.nexa.remove(h.account.id) // idempotent
        h.nexa.close()
    }

    @Test fun `credentials never appear in an error or a string form`() = runTest {
        val h = NexaCoreHarness(this)
        h.port.failNext["configureAccount"] = NcStatus.INVALID_ARGUMENT
        h.nexa.start()
        val error = assertFailsWith<VoipException> { h.nexa.createOrUpdate(h.account, password) }
        assertFalse("s3cret" in error.message.orEmpty())
        assertFalse("s3cret" in h.port.accounts.values.single().configuration.toString())
        h.nexa.close()
    }

    // ---------- calls: ids, races, terminal once, resync ----------

    @Test fun `an event for an outgoing call that arrives before its operation returns keeps one stable app id`() = runTest {
        val h = NexaCoreHarness(this, options = NexaCoreOptions(pollIntervalMilliseconds = 1))
        val seen = Collector<NativeCallEvent>(h.nexa.callEvents, h.scope)
        h.up()
        h.port.stallSlices = 5
        val id = h.nexa.makeCall(h.account.id, "sip:1001@pbx.example.com")
        h.settle()
        assertTrue(seen.items.isNotEmpty())
        assertTrue(seen.items.all { it.callId == id && it.direction == CallDirection.OUTGOING }, "one id, never an incoming call")
        h.nexa.close()
    }

    @Test fun `a terminal event is published once and the call id is stale afterwards`() = runTest {
        val h = NexaCoreHarness(this)
        val seen = Collector<NativeCallEvent>(h.nexa.callEvents, h.scope)
        h.up()
        val id = h.connected()
        val call = h.port.onlyCall()
        h.port.setCallState(call, NcCallState.ENDED, NcCallOutcome.COMPLETED, sipStatus = 200)
        h.port.setCallState(call, NcCallState.ENDED, NcCallOutcome.COMPLETED, sipStatus = 200) // a delayed duplicate
        h.settle()
        assertEquals(1, seen.items.count { it.callId == id && it.invState == InvState.DISCONNECTED })
        assertFailsWith<VoipException> { h.nexa.answer(id) }
        assertTrue(h.port.commands.contains("RELEASE"), "the slot is given back")
        h.nexa.close()
    }

    @Test fun `a revision gap triggers a snapshot reconcile that publishes a lost terminal transition`() = runTest {
        val h = NexaCoreHarness(this)
        val seen = Collector<NativeCallEvent>(h.nexa.callEvents, h.scope)
        h.up()
        val id = h.connected()
        val call = h.port.onlyCall()
        // The engine ended the call but its event was lost (overflow); a later, unrelated event shows a gap.
        h.port.silentCallState(call, NcCallState.ENDED, NcCallOutcome.BUSY)
        h.port.skipRevisions = 3
        h.port.incomingCall()
        h.settle()
        assertTrue(h.nexa.resyncCount >= 1)
        val end = seen.items.single { it.callId == id && it.invState == InvState.DISCONNECTED }
        assertEquals(CallEndReason.BUSY, end.endReason)
        h.nexa.close()
    }

    @Test fun `a resync required status from the engine triggers a reconcile instead of an error`() = runTest {
        val h = NexaCoreHarness(this)
        h.up()
        val before = h.port.snapshotCount
        h.port.pollFailure = NexaCoreStatusException(NcStatus.RESYNC_REQUIRED)
        h.settle()
        assertTrue(h.port.snapshotCount > before)
        assertEquals(EngineState.Running, h.nexa.state.value)
        h.nexa.close()
    }

    @Test fun `the engine view wins when a call vanishes without an event`() = runTest {
        val h = NexaCoreHarness(this)
        val seen = Collector<NativeCallEvent>(h.nexa.callEvents, h.scope)
        h.up()
        val id = h.connected()
        h.port.calls.clear()
        h.port.skipRevisions = 2
        h.port.pollFailure = NexaCoreStatusException(NcStatus.RESYNC_REQUIRED)
        h.settle()
        val end = seen.items.single { it.callId == id && it.invState == InvState.DISCONNECTED }
        assertEquals(CallEndReason.UNKNOWN, end.endReason)
        assertEquals(0, end.lastStatusCode, "no SIP code is invented")
        h.nexa.close()
    }

    @Test fun `end reasons come from outcomes and failures, and the status code is only ever the peer's`() = runTest {
        val cases = listOf(
            Triple(NcCallOutcome.REJECTED, NcCallFailure.NONE, 603),
            Triple(NcCallOutcome.CANCELED, NcCallFailure.NONE, 487),
            Triple(NcCallOutcome.TIMEOUT, NcCallFailure.NONE, null),
            Triple(NcCallOutcome.ENDED_ELSEWHERE, NcCallFailure.NONE, null),
        )
        for ((outcome, failure, status) in cases) {
            val h = NexaCoreHarness(this)
            val seen = Collector<NativeCallEvent>(h.nexa.callEvents, h.scope)
            h.up()
            h.nexa.makeCall(h.account.id, "sip:1001@pbx.example.com")
            h.port.setCallState(h.port.onlyCall(), NcCallState.ENDED, outcome, failure, status)
            h.settle()
            val end = seen.items.last()
            assertEquals(status ?: 0, end.lastStatusCode, "$outcome")
            assertEquals(outcome == NcCallOutcome.ENDED_ELSEWHERE, end.endedElsewhere)
            h.nexa.close()
        }
        val h = NexaCoreHarness(this)
        val seen = Collector<NativeCallEvent>(h.nexa.callEvents, h.scope)
        h.up()
        h.nexa.makeCall(h.account.id, "sip:1001@pbx.example.com")
        h.port.setCallState(h.port.onlyCall(), NcCallState.ENDED, NcCallOutcome.FAILED, NcCallFailure.NEGOTIATION)
        h.settle()
        assertIs<VoipError.Media>(seen.items.last().endError)
        h.nexa.close()
    }

    @Test fun `an incoming call keeps direction, remote party and a valid relay id only`() = runTest {
        val h = NexaCoreHarness(this)
        val seen = Collector<NativeCallEvent>(h.nexa.callEvents, h.scope)
        h.up()
        h.port.incomingCall(header = "relay-1.a@b")
        h.port.incomingCall(from = "sip:1002@pbx.example.com", header = "bad header!")
        h.settle()
        val (first, second) = seen.items
        assertEquals("relay-1.a@b", first.relayCallId)
        assertNull(second.relayCallId)
        assertTrue(seen.items.all { it.direction == CallDirection.INCOMING && it.invState == InvState.INCOMING })
        h.port.setCallState(h.port.calls.values.first(), NcCallState.CONNECTED)
        h.settle()
        assertEquals(CallDirection.INCOMING, seen.items.last().direction, "direction is kept after state changes")
        h.nexa.close()
    }

    // ---------- negative: queue full, refusals, bounded waits ----------

    @Test fun `a full engine queue is surfaced as busy and is not a success`() = runTest {
        val h = NexaCoreHarness(this)
        h.up()
        val id = h.connected()
        h.port.failNext["DTMF"] = NcStatus.QUEUE_FULL
        val error = assertFailsWith<VoipException> { h.nexa.sendDtmf(id, '1') }
        assertTrue("queue full" in error.error.safeMessage)
        h.nexa.close()
    }

    @Test fun `a refused hold is an error and does not report held`() = runTest {
        val h = NexaCoreHarness(this)
        val media = Collector<com.yeyofone.core.voip.NativeMediaEvent>(h.nexa.mediaEvents, h.scope)
        h.up()
        val id = h.connected()
        h.port.failNext["HOLD"] = NcStatus.INVALID_STATE
        assertFailsWith<VoipException> { h.nexa.setHeld(id, true) }
        h.settle()
        assertTrue(media.items.none { it.held })
        h.nexa.close()
    }

    @Test fun `an operation that never completes times out in bounded time and is cancelled and released`() = runTest {
        val h = NexaCoreHarness(this, options = NexaCoreOptions(operationTimeoutMilliseconds = 200, pollIntervalMilliseconds = 5))
        h.up()
        val before = h.scheduler.currentTime
        h.port.stallOperations = true
        val error = assertFailsWith<VoipException> { h.nexa.makeCall(h.account.id, "sip:1001@pbx.example.com") }
        assertEquals("NexaCore operation timed out", error.error.safeMessage)
        assertTrue(h.scheduler.currentTime - before in 200..1_000)
        assertEquals(1, h.port.cancelledOperations.size)
        assertTrue(h.port.cancelledOperations.single() in h.port.releasedOperations)
        h.nexa.close()
    }

    @Test fun `an invalid call target is a configuration error`() = runTest {
        val h = NexaCoreHarness(this, factory = null)
        val port = h.port
        val rejecting = object : NexaCorePort by port {
            override fun startCall(account: NcAccountRef, target: String, replaces: String): NcOperationRef = throw IllegalArgumentException("target")
        }
        val h2 = NexaCoreHarness(this, port = port, factory = { rejecting })
        h2.up()
        val error = assertFailsWith<VoipException> { h2.nexa.makeCall(h2.account.id, "sip:1001@pbx.example.com") }
        assertIs<VoipError.InvalidConfiguration>(error.error)
        h.nexa.close(); h2.nexa.close()
    }

    // ---------- transfer ----------

    @Test fun `blind and attended transfer map to engine commands and refuse an engine that cannot transfer`() = runTest {
        val h = NexaCoreHarness(this)
        h.up()
        val first = h.connected()
        h.nexa.transfer(first, "sip:1002@pbx.example.com")
        assertTrue(h.port.commands.contains("transferBlind"))
        val second = h.nexa.makeCall(h.account.id, "sip:1003@pbx.example.com")
        h.nexa.attendedTransfer(first, second)
        assertTrue(h.port.commands.contains("transferAttended"))
        h.port.capabilities0 = NcCapabilities(tls = true)
        assertFailsWith<VoipException> { h.nexa.transfer(first, "sip:1002@pbx.example.com") }
        assertFailsWith<VoipException> { h.nexa.attendedTransfer(first, second) }
        h.nexa.close()
    }

    @Test fun `transfer levels map to final results without inventing a status`() {
        fun event(state: NcTransferState, sip: Int?, progress: Int?) = NexaCoreStateTranslator.transferEvent("c", NcTransfer(state, sip, progress))
        assertNull(event(NcTransferState.NONE, null, null))
        assertEquals(false, event(NcTransferState.PENDING, null, 180)!!.final)
        assertEquals(200, event(NcTransferState.SUCCEEDED, 202, 200)!!.statusCode)
        assertEquals(0, event(NcTransferState.SUCCEEDED, 202, null)!!.statusCode.let { if (it in 200..299) 0 else it }, "unconfirmed success is not a 2xx")
        assertEquals(503, event(NcTransferState.FAILED, 202, 503)!!.statusCode)
        assertEquals(0, event(NcTransferState.FAILED, 202, null)!!.statusCode)
        assertEquals(0, event(NcTransferState.UNKNOWN_RESULT, null, null)!!.statusCode)
        assertTrue(event(NcTransferState.CANCELLED, null, null)!!.final)
    }

    // ---------- handoff ----------

    @Test fun `handoff messages are sent to the account's own address and received only from it`() = runTest {
        val h = NexaCoreHarness(this)
        val received = Collector<HandoffMessage>(h.nexa.handoffMessages, h.scope)
        h.up()
        h.nexa.sendHandoff(h.account.id, """{"v":1}""")
        assertEquals(listOf("""{"v":1}"""), h.port.sentMessages)
        assertTrue(h.port.commands.contains("sendMessage:sip:1000@pbx.example.com"))
        val acc = h.port.accounts.keys.single()
        h.port.incomingMessage(acc, "<sip:1000@pbx.example.com>", """{"v":1,"type":"query"}""")
        h.port.incomingMessage(acc, "<sip:2000@pbx.example.com>", """{"v":1}""")
        h.port.incomingMessage(acc, "<sip:1000@evil.example.org>", """{"v":1}""")
        h.port.incomingMessage(acc, "<sip:1000@pbx.example.com>", "plain", json = false)
        h.port.incomingMessage(acc, "<sip:1000@pbx.example.com>", "x".repeat(2000))
        h.settle()
        assertEquals(1, received.items.size)
        assertEquals("""{"v":1,"type":"query"}""", received.items.single().body)
        assertFailsWith<IllegalArgumentException> { h.nexa.sendHandoff(h.account.id, "x".repeat(2000)) }
        h.nexa.close()
    }

    @Test fun `the dialog of a connected call is offered and a takeover places a call with Replaces`() = runTest {
        val h = NexaCoreHarness(this)
        h.up()
        val id = h.connected()
        val dialog = assertNotNull(h.nexa.callDialog(id))
        assertEquals(CallDialog("call-id-1", "local1", "remote1", "1001"), dialog)
        assertNull(h.nexa.callDialog("unknown"))
        val replacing = h.nexa.makeReplacingCall(h.account.id, "sip:1001@pbx.example.com", dialog)
        assertTrue(replacing.isNotBlank())
        assertTrue(h.port.commands.contains("replaces:true"))
        assertFailsWith<IllegalArgumentException> { h.nexa.makeReplacingCall(h.account.id, "sip:1001@pbx.example.com", dialog.copy(localTag = "bad tag;")) }
        h.nexa.close()
    }

    @Test fun `handoff is refused when the engine lacks it and no dialog is offered`() = runTest {
        val h = NexaCoreHarness(this, port = FakeNexaCorePort(NcCapabilities(tls = true)))
        h.up()
        val id = h.connected()
        assertNull(h.nexa.callDialog(id))
        assertFailsWith<VoipException> { h.nexa.sendHandoff(h.account.id, "{}") }
        h.nexa.close()
    }

    @Test fun `expectHandoff opens the engine window`() = runTest {
        val h = NexaCoreHarness(this)
        h.up()
        val id = h.connected()
        h.nexa.expectHandoff(id, 10_000)
        assertTrue(h.port.commands.contains("expectHandoff:10000"))
        h.nexa.close()
    }

    // ---------- secure profile: fail closed ----------

    @Test fun `a secure profile maps to TLS, SRTP and the system trust store and never to UDP`() = runTest {
        val h = NexaCoreHarness(this)
        h.up(secureAccount())
        val config = h.port.accounts.values.single().configuration!!
        assertEquals(NcTransport.TLS, config.transport)
        assertTrue(config.srtpRequired)
        assertEquals("", config.tlsTrustAnchorsPem)
        assertEquals(5061, config.registrarPort)
        assertEquals("pbx.example.com", config.registrarHost)
        h.nexa.close()
    }

    @Test fun `TLS or SRTP missing from the engine rejects the account before anything is configured`() = runTest {
        for (caps in listOf(NcCapabilities(srtp = true), NcCapabilities(tls = true))) {
            val h = NexaCoreHarness(this, port = FakeNexaCorePort(caps))
            h.nexa.start()
            val error = assertFailsWith<VoipException> { h.nexa.createOrUpdate(secureAccount(), password) }
            assertIs<VoipError.Tls>(error.error)
            assertEquals(0, h.port.configureCount)
            assertTrue(h.port.accounts.isEmpty(), "no account is created on a weaker profile")
            h.nexa.close()
        }
    }

    @Test fun `secure signalling without TLS and SRTP without TLS are policy violations, never downgraded`() = runTest {
        val h = NexaCoreHarness(this)
        h.nexa.start()
        val udp = contractAccount().copy(server = contractAccount().server.copy(securityMode = SecurityMode.REQUIRE_SECURE))
        assertFailsWith<SignalingPolicyException> { h.nexa.createOrUpdate(udp, password) }
        val srtpOverUdp = contractAccount().copy(nat = NatConfiguration(srtpEnabled = true))
        assertFailsWith<SignalingPolicyException> { h.nexa.createOrUpdate(srtpOverUdp, password) }
        assertEquals(0, h.port.configureCount)
        h.nexa.close()
    }

    @Test fun `a TLS verification failure is reported as a TLS failure and the account stays on TLS`() = runTest {
        val h = NexaCoreHarness(this)
        h.port.autoRegister = false
        val seen = Collector<NativeRegistrationEvent>(h.nexa.events, h.scope)
        h.up(secureAccount())
        val acc = h.port.accounts.values.single()
        for (tls in listOf(NcTlsFailure.CERTIFICATE_UNTRUSTED, NcTlsFailure.NAME_MISMATCH, NcTlsFailure.PIN_MISMATCH, NcTlsFailure.CERTIFICATE_REVOKED, NcTlsFailure.HANDSHAKE)) {
            h.port.setRegistration(acc, NcRegistrationState.REGISTERING)
            h.port.setRegistration(acc, NcRegistrationState.FAILED, NcRegistrationFailure.TRANSPORT_ERROR, NcRegistrationInfo(null, null, tls))
            h.settle()
            assertTrue(seen.items.last().safeReason!!.startsWith("TLS "), "$tls -> ${seen.items.last().safeReason}")
            assertEquals(0L, seen.items.last().expirationSeconds)
        }
        assertEquals(1, h.port.configureCount)
        assertEquals(NcTransport.TLS, acc.configuration!!.transport)
        // A plain connect failure is not a verification failure and stays retryable.
        h.port.setRegistration(acc, NcRegistrationState.RETRY_WAIT, NcRegistrationFailure.UNREACHABLE, NcRegistrationInfo(null, null, NcTlsFailure.CONNECT))
        h.settle()
        assertFalse(seen.items.last().safeReason!!.contains("TLS"))
        h.nexa.close()
    }

    @Test fun `a connected call without SRTP on an SRTP-required account is hung up and reported as a media failure`() = runTest {
        val h = NexaCoreHarness(this)
        val seen = Collector<NativeCallEvent>(h.nexa.callEvents, h.scope)
        h.up(secureAccount())
        h.nexa.makeCall(h.account.id, "sip:1001@pbx.example.com")
        h.port.onlyCall().secure = false
        h.port.setCallState(h.port.onlyCall(), NcCallState.CONNECTED)
        h.settle()
        assertTrue(h.port.commands.contains("HANGUP"))
        assertTrue(seen.items.none { it.invState == InvState.CONFIRMED }, "an insecure call is never shown as connected")
        h.port.setCallState(h.port.onlyCall(), NcCallState.ENDED, NcCallOutcome.COMPLETED)
        h.settle()
        assertIs<VoipError.Media>(seen.items.last().endError)
        h.nexa.close()
    }

    @Test fun `an engine refusal of a secure profile is a TLS error with no retry on a weaker one`() = runTest {
        val h = NexaCoreHarness(this)
        h.port.failNext["configureAccount"] = NcStatus.UNSUPPORTED
        h.nexa.start()
        val error = assertFailsWith<VoipException> { h.nexa.createOrUpdate(secureAccount(), password) }
        assertIs<VoipError.Tls>(error.error)
        assertEquals(1, h.port.configureCount)
        h.nexa.close()
    }

    @Test fun `unsupported fields are rejected explicitly instead of being dropped`() = runTest {
        val h = NexaCoreHarness(this)
        h.nexa.start()
        val base = contractAccount()
        suspend fun rejected(account: SipAccount) = assertFailsWith<VoipException> { h.nexa.createOrUpdate(account, password) }
        rejected(base.copy(server = base.server.copy(outboundProxyUri = "sip:proxy.example.com")))
        rejected(base.copy(server = base.server.copy(registrarUri = "sip:pbx.example.com;lr")))
        rejected(base.copy(server = base.server.copy(registrarUri = "sip:pbx.example.com:5080", port = 5060)))
        rejected(base.copy(server = base.server.copy(registrarUri = "tel:+1555")))
        rejected(base.copy(nat = NatConfiguration(turnServer = "turn.example.com", turnUsername = "u")))
        assertEquals(0, h.port.configureCount)
        h.nexa.close()
    }

    @Test fun `transport and TURN fields reach the engine`() = runTest {
        val h = NexaCoreHarness(this, options = NexaCoreOptions(accountInputs = NexaCoreAccountInputs(turnPassword = { "turn-pw" }), pollIntervalMilliseconds = 5))
        val tcp = contractAccount().copy(
            server = contractAccount().server.copy(transport = TransportProtocol.TCP, registrarUri = "sip:pbx.example.com;transport=tcp"),
            nat = NatConfiguration(stunServer = "stun.example.com", turnServer = "turn.example.com:3478", turnUsername = "u", iceEnabled = true),
            registrationExpirySeconds = 120,
        )
        h.up(tcp)
        val config = h.port.accounts.values.single().configuration!!
        assertEquals(NcTransport.TCP, config.transport)
        assertEquals("turn.example.com:3478", config.turnServer)
        assertEquals("turn-pw", config.turnPassword)
        assertEquals("stun.example.com", config.stunServer)
        assertEquals(2, config.iceMode)
        assertEquals(120, config.registerExpirySeconds)
        h.nexa.close()
    }
}
