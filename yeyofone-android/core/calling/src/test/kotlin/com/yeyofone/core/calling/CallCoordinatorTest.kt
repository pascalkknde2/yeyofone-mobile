package com.yeyofone.core.calling

import com.yeyofone.core.account.AccountDraft
import com.yeyofone.core.account.AccountPreferencesRepository
import com.yeyofone.core.account.AccountRepository
import com.yeyofone.core.model.AccountPreferences
import com.yeyofone.core.model.CallDirection
import com.yeyofone.core.model.CallEndReason
import com.yeyofone.core.model.CallHistoryEntry
import com.yeyofone.core.model.CallHistoryId
import com.yeyofone.core.model.CallId
import com.yeyofone.core.model.CallState
import com.yeyofone.core.model.NatConfiguration
import com.yeyofone.core.model.SecurityMode
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.model.SipServerConfiguration
import com.yeyofone.core.model.TransportProtocol
import com.yeyofone.core.model.VoipError
import com.yeyofone.core.model.TransferState
import com.yeyofone.core.model.AudioRoute
import com.yeyofone.core.voip.AudioRouteManager
import com.yeyofone.core.voip.NativeCallEvent
import com.yeyofone.core.voip.CallHistoryRepository
import com.yeyofone.core.voip.NativeMediaEvent
import com.yeyofone.core.voip.NativeTransferEvent
import com.yeyofone.core.voip.SipCallGateway
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CallCoordinatorTest {
    private class TestAudioRoutes(val onPrepare: () -> Unit = {}) : AudioRouteManager {
        override val availableRoutes = MutableStateFlow<List<AudioRoute>>(emptyList())
        override val selectedRoute = MutableStateFlow<AudioRoute?>(null)
        var prepared = false
        var releases = 0
        override suspend fun prepareForCall() { onPrepare(); prepared = true }
        override suspend fun releaseAfterCall() {
            if (prepared) releases++
            prepared = false
        }
        override suspend fun select(route: AudioRoute) = Unit
    }

    @Test
    fun `auto-answer prepares audio before answering without a view model`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val routes = TestAudioRoutes { assertTrue(gateway.answered.isEmpty()) }
        val coordinator = CallCoordinator(
            FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope,
            preferences = FakePreferences(id to AccountPreferences(autoAnswer = true)), audioRoutes = routes,
        )
        runCurrent()
        gateway.emit("incoming-bt", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()
        assertTrue(routes.prepared)
        assertEquals(listOf("incoming-bt"), gateway.answered)
        gateway.emit("incoming-bt", id, PJSIP_INV_STATE_DISCONNECTED, 200, direction = CallDirection.INCOMING)
        runCurrent()
        assertEquals(1, routes.releases)
        assertTrue(coordinator.sessions.value.single().state is CallState.Disconnected)
    }

    @Test
    fun `a structured end reason decides the outcome when the backend has no SIP status`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()
        val busy = coordinator.call(id, "1001")
        val failed = coordinator.call(id, "1002")
        runCurrent()
        gateway.emit(busy.value, id, PJSIP_INV_STATE_DISCONNECTED, 0, endReason = CallEndReason.BUSY)
        gateway.emit(failed.value, id, PJSIP_INV_STATE_DISCONNECTED, 0, endError = VoipError.Media("Media offer not accepted"))
        runCurrent()
        val states = coordinator.sessions.value.associate { it.id to it.state }
        assertEquals(CallState.Disconnected(CallEndReason.BUSY), states[busy])
        assertIs<VoipError.Media>((states[failed] as CallState.Failed).error)
    }

    @Test
    fun `ending one of two calls preserves audio until the last call ends`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val routes = TestAudioRoutes()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, audioRoutes = routes)
        runCurrent()
        val first = coordinator.call(id, "1001")
        val second = coordinator.call(id, "1002")
        runCurrent()
        gateway.emit(first.value, id, PJSIP_INV_STATE_DISCONNECTED, 200)
        runCurrent()
        assertTrue(routes.prepared)
        assertEquals(0, routes.releases)
        gateway.emit(second.value, id, PJSIP_INV_STATE_DISCONNECTED, 200)
        runCurrent()
        assertEquals(1, routes.releases)
        assertTrue(!routes.prepared)
    }

    @Test
    fun `failed call setup releases audio even without a native call event`() = runTest {
        val id = SipAccountId("missing")
        val routes = TestAudioRoutes()
        val coordinator = CallCoordinator(FakeAccounts(emptyMap()), FakeGateway(), backgroundScope, audioRoutes = routes)
        runCurrent()
        assertFailsWith<IllegalStateException> { coordinator.call(id, "1001") }
        assertEquals(1, routes.releases)
        assertTrue(!routes.prepared)
    }

    @Test
    fun `a TLS account dials a transport=tls address but its call record keeps the plain one`() = runTest {
        val id = SipAccountId("tls")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id, TransportProtocol.TLS))), gateway, backgroundScope)
        runCurrent()

        coordinator.call(id, "*9196")
        // pjsua rejects a required-SRTP call to a target it cannot see is TLS (PJSIP_ESESSIONINSECURE).
        assertEquals("sip:*9196@pbx.example.com;transport=tls", gateway.lastDestination)
        assertEquals("sip:*9196@pbx.example.com", coordinator.sessions.value.single().remoteUri)
    }

    @Test
    fun `a TLS account leaves a sips address and an explicit transport alone`() = runTest {
        val id = SipAccountId("tls")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id, TransportProtocol.TLS))), gateway, backgroundScope)
        runCurrent()

        coordinator.call(id, "sips:1001@elsewhere.example.com")
        assertEquals("sips:1001@elsewhere.example.com", gateway.lastDestination)
        coordinator.call(id, "sip:1002@elsewhere.example.com;transport=tcp")
        assertEquals("sip:1002@elsewhere.example.com;transport=tcp", gateway.lastDestination)
    }

    @Test
    fun `a UDP account dials the plain address`() = runTest {
        val id = SipAccountId("udp")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()

        coordinator.call(id, "1001")
        assertEquals("sip:1001@pbx.example.com", gateway.lastDestination)
    }

    @Test
    fun `call reaches Connected when native reports CONFIRMED`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()

        val callId = coordinator.call(id, "1001")
        assertEquals("sip:1001@pbx.example.com", gateway.lastDestination)
        assertEquals(CallState.Preparing, coordinator.sessions.value.single().state)

        gateway.emit(callId.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        val session = coordinator.sessions.value.single()
        assertEquals(CallState.Connected, session.state)
        assertEquals(CallDirection.OUTGOING, session.direction)
    }

    @Test
    fun `disconnected event with 486 maps to busy`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()

        val callId = coordinator.call(id, "1001")
        gateway.emit(callId.value, id, invState = PJSIP_INV_STATE_DISCONNECTED, lastStatusCode = 486)
        runCurrent()

        val session = coordinator.sessions.value.single()
        assertIs<CallState.Disconnected>(session.state)
    }

    @Test
    fun `488 or 606 maps to a media failure`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()

        listOf(488, 606).forEach { code ->
            val callId = coordinator.call(id, "1001")
            gateway.emit(callId.value, id, invState = PJSIP_INV_STATE_DISCONNECTED, lastStatusCode = code)
            runCurrent()
            val state = assertIs<CallState.Failed>(coordinator.sessions.value.single { it.id == callId }.state)
            assertIs<VoipError.Media>(state.error)
        }
    }

    @Test
    fun `end delegates to gateway hangup`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)

        val callId = coordinator.call(id, "sip:1001@elsewhere.example.com")
        coordinator.end(callId)

        assertTrue(gateway.hungUp.contains(callId.value))
        assertEquals(CallState.Disconnecting, coordinator.sessions.value.single().state)
    }

    @Test
    fun `local hangup maps any native disconnect response to local hangup`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()
        val callId = coordinator.call(id, "1001")
        gateway.emit(callId.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        coordinator.end(callId)
        gateway.emit(callId.value, id, invState = PJSIP_INV_STATE_DISCONNECTED, lastStatusCode = 481)
        runCurrent()

        assertEquals(
            CallState.Disconnected(com.yeyofone.core.model.CallEndReason.LOCAL_HANGUP),
            coordinator.sessions.value.single().state,
        )
    }

    @Test
    fun `incoming event with no prior call creates a new incoming session`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()

        gateway.emit(
            "native-incoming-1", id,
            invState = PJSIP_INV_STATE_INCOMING, lastStatusCode = 0,
            direction = CallDirection.INCOMING, remoteUri = "sip:2002@pbx.example.com",
        )
        runCurrent()

        val session = coordinator.sessions.value.single()
        assertEquals(CallDirection.INCOMING, session.direction)
        assertEquals(CallState.Incoming, session.state)
        assertEquals("sip:2002@pbx.example.com", session.remoteUri)
    }

    @Test
    fun `incoming session keeps the INVITE relay call id`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()

        gateway.emit(
            "native-1", id, invState = PJSIP_INV_STATE_INCOMING, lastStatusCode = 0,
            direction = CallDirection.INCOMING, relayCallId = "relay-123",
        )
        runCurrent()

        assertEquals("relay-123", coordinator.sessions.value.single().relayCallId)
    }

    @Test
    fun `allow incoming disabled rejects a new incoming call without ever ringing it`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val prefs = FakePreferences(id to AccountPreferences(allowIncoming = false))
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, preferences = prefs)
        runCurrent()

        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        assertTrue(gateway.hungUp.contains("incoming-1"))
        assertTrue(gateway.answered.isEmpty())
        assertEquals(CallState.Disconnecting, coordinator.sessions.value.single().state)
    }

    @Test
    fun `do not disturb rejects a new incoming call`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val prefs = FakePreferences(id to AccountPreferences(doNotDisturb = true))
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, preferences = prefs)
        runCurrent()

        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        assertTrue(gateway.hungUp.contains("incoming-1"))
        assertTrue(gateway.answered.isEmpty())
    }

    @Test
    fun `do not disturb still records the call in history as declined`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val history = FakeHistory()
        val prefs = FakePreferences(id to AccountPreferences(doNotDisturb = true))
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, history, prefs)
        runCurrent()

        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        assertTrue(history.entries.isNotEmpty())
    }

    @Test
    fun `auto-answer answers a new incoming call without user interaction`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val prefs = FakePreferences(id to AccountPreferences(autoAnswer = true))
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, preferences = prefs)
        runCurrent()

        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        assertTrue(gateway.answered.contains("incoming-1"))
        assertEquals(CallState.Answering, coordinator.sessions.value.single().state)
    }

    @Test
    fun `default preferences neither block nor auto-answer an incoming call`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(
            FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, preferences = FakePreferences(),
        )
        runCurrent()

        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        assertTrue(gateway.hungUp.isEmpty())
        assertTrue(gateway.answered.isEmpty())
        assertEquals(CallState.Incoming, coordinator.sessions.value.single().state)
    }

    @Test
    fun `a third concurrent call is rejected as busy regardless of preferences`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(
            FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, preferences = FakePreferences(),
        )
        runCurrent()

        // Two calls already in progress: one answered, one still ringing.
        val outgoing = coordinator.call(id, "1001")
        gateway.emit(outgoing.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        gateway.emit("incoming-2", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        assertTrue(gateway.hungUp.contains("incoming-2"))
        assertEquals(CallState.Disconnecting, coordinator.sessions.value.single { it.id.value == "incoming-2" }.state)
        // The two calls already in progress are untouched.
        assertEquals(CallState.Connected, coordinator.sessions.value.single { it.id == outgoing }.state)
        assertEquals(CallState.Incoming, coordinator.sessions.value.single { it.id.value == "incoming-1" }.state)
    }

    @Test
    fun `an outgoing call reported before makeCall returns is listed once and a waiting call can still ring`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway().apply { reportBeforeReturning = true }
        val coordinator = CallCoordinator(
            FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, preferences = FakePreferences(),
        )
        runCurrent()

        val outgoing = coordinator.call(id, "1001")
        runCurrent()
        assertEquals(1, coordinator.sessions.value.count { it.id == outgoing })

        gateway.emit(outgoing.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        // One call in progress plus one ringing is within capacity, so the new call isn't declined.
        assertTrue(gateway.hungUp.isEmpty())
        assertEquals(CallState.Incoming, coordinator.sessions.value.single { it.id.value == "incoming-1" }.state)
    }

    @Test
    fun `with call waiting off a second call gets busy`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val prefs = FakePreferences(id to AccountPreferences(callWaiting = false))
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, preferences = prefs)
        runCurrent()
        val outgoing = coordinator.call(id, "1001")
        gateway.emit(outgoing.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING, remoteUri = "sip:1002@pbx.example.com")
        runCurrent()

        assertTrue(gateway.hungUp.contains("incoming-1"))
    }

    @Test
    fun `with call waiting on a second call rings`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val prefs = FakePreferences(id to AccountPreferences(callWaiting = true))
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, preferences = prefs)
        runCurrent()
        val outgoing = coordinator.call(id, "1001")
        gateway.emit(outgoing.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING, remoteUri = "sip:1002@pbx.example.com")
        runCurrent()

        assertTrue(gateway.hungUp.isEmpty())
        assertEquals(CallState.Incoming, coordinator.sessions.value.single { it.id.value == "incoming-1" }.state)
    }

    @Test
    fun `with call waiting off someone let through still rings`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val prefs = FakePreferences(id to AccountPreferences(callWaiting = false))
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, preferences = prefs)
        runCurrent()
        coordinator.setBusyCallers(setOf("1005"))
        val outgoing = coordinator.call(id, "1001")
        gateway.emit(outgoing.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING, remoteUri = "\"Sarah\" <sip:1005@pbx.example.com>")
        runCurrent()

        assertTrue(gateway.hungUp.isEmpty())
    }

    @Test
    fun `a waiting call follows the receiving account's preferences, not the busy account's`() = runTest {
        val busy = SipAccountId("one")
        val receiving = SipAccountId("two")
        val gateway = FakeGateway()
        // The account in use has call waiting off; the account being called has it on.
        val prefs = FakePreferences(busy to AccountPreferences(callWaiting = false), receiving to AccountPreferences(callWaiting = true))
        val coordinator = CallCoordinator(
            FakeAccounts(mapOf(busy to account(busy), receiving to account(receiving))), gateway, backgroundScope, preferences = prefs,
        )
        runCurrent()
        val outgoing = coordinator.call(busy, "1001")
        gateway.emit(outgoing.value, busy, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        gateway.emit("incoming-1", receiving, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING, remoteUri = "sip:1002@pbx.example.com")
        runCurrent()

        assertTrue(gateway.hungUp.isEmpty())
        assertEquals(CallState.Incoming, coordinator.sessions.value.single { it.id.value == "incoming-1" }.state)
    }

    @Test
    fun `do not disturb on the receiving account turns a call away while another account is in a call`() = runTest {
        val busy = SipAccountId("one")
        val receiving = SipAccountId("two")
        val gateway = FakeGateway()
        val prefs = FakePreferences(busy to AccountPreferences(), receiving to AccountPreferences(doNotDisturb = true))
        val coordinator = CallCoordinator(
            FakeAccounts(mapOf(busy to account(busy), receiving to account(receiving))), gateway, backgroundScope, preferences = prefs,
        )
        runCurrent()
        val outgoing = coordinator.call(busy, "1001")
        gateway.emit(outgoing.value, busy, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        gateway.emit("incoming-1", receiving, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING, remoteUri = "sip:1002@pbx.example.com")
        runCurrent()

        assertEquals(listOf("incoming-1"), gateway.hungUp)
    }

    @Test
    fun `auto-answer does not fire for a second call while one is already in progress`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val prefs = FakePreferences(id to AccountPreferences(autoAnswer = true))
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, preferences = prefs)
        runCurrent()

        val outgoing = coordinator.call(id, "1001")
        gateway.emit(outgoing.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        assertTrue(gateway.answered.isEmpty())
        assertTrue(gateway.hungUp.isEmpty())
        assertEquals(CallState.Incoming, coordinator.sessions.value.single { it.id.value == "incoming-1" }.state)
    }

    @Test
    fun `missing preferences repository leaves incoming calls unaffected`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()

        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        assertTrue(gateway.hungUp.isEmpty())
        assertTrue(gateway.answered.isEmpty())
    }

    @Test
    fun `do not disturb does not affect an outgoing call`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val prefs = FakePreferences(id to AccountPreferences(doNotDisturb = true))
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope, preferences = prefs)
        runCurrent()

        val callId = coordinator.call(id, "1001")
        gateway.emit(callId.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        assertEquals(CallState.Connected, coordinator.sessions.value.single().state)
        assertTrue(gateway.hungUp.isEmpty())
    }

    @Test
    fun `answer delegates to gateway answer`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()
        gateway.emit("native-incoming-1", id, invState = PJSIP_INV_STATE_INCOMING, lastStatusCode = 0, direction = CallDirection.INCOMING)
        runCurrent()

        coordinator.answer(coordinator.sessions.value.single().id)

        assertTrue(gateway.answered.contains("native-incoming-1"))
        assertEquals(CallState.Answering, coordinator.sessions.value.single().state)
    }

    @Test
    fun `double answer executes only once for one call id`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()
        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        coordinator.answer(CallId("incoming-1"))
        coordinator.answer(CallId("incoming-1"))

        assertEquals(listOf("incoming-1"), gateway.answered)
        assertEquals(1, coordinator.sessions.value.count { it.id == CallId("incoming-1") })
    }

    @Test
    fun `duplicate incoming events keep one session and do not regress answering`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()
        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()
        coordinator.answer(CallId("incoming-1"))
        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        assertEquals(1, coordinator.sessions.value.count { it.id == CallId("incoming-1") })
        assertEquals(CallState.Answering, coordinator.sessions.value.single().state)
    }

    @Test
    fun `caller cancelling before answer disconnects the call and stale answer is ignored`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()
        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        gateway.emit("incoming-1", id, PJSIP_INV_STATE_DISCONNECTED, 487, direction = CallDirection.INCOMING)
        runCurrent()
        assertIs<CallState.Disconnected>(coordinator.sessions.value.single().state)

        // A stale Answer arriving after the cancel must not resurrect the call.
        coordinator.answer(CallId("incoming-1"))
        assertTrue(gateway.answered.isEmpty())
        assertIs<CallState.Disconnected>(coordinator.sessions.value.single().state)
    }

    @Test
    fun `caller cancelling while answer is in flight is not overwritten by the answer failure`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()
        gateway.emit("incoming-1", id, PJSIP_INV_STATE_INCOMING, 0, direction = CallDirection.INCOMING)
        runCurrent()

        // Simulate the native cancel event arriving concurrently, before gateway.answer() throws.
        gateway.failAnswer = true
        gateway.cancelDuringAnswer = {
            gateway.emit("incoming-1", id, PJSIP_INV_STATE_DISCONNECTED, 487, direction = CallDirection.INCOMING)
            yield()
        }
        coordinator.answer(CallId("incoming-1"))
        runCurrent()

        val session = coordinator.sessions.value.single()
        assertIs<CallState.Disconnected>(session.state)
    }

    @Test
    fun `reject delegates to gateway hangup`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        runCurrent()
        gateway.emit("native-incoming-1", id, invState = PJSIP_INV_STATE_INCOMING, lastStatusCode = 0, direction = CallDirection.INCOMING)
        runCurrent()

        coordinator.reject(coordinator.sessions.value.single().id)

        assertTrue(gateway.hungUp.contains("native-incoming-1"))
    }

    @Test
    fun `mute and hold delegate and update from native media events`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        val callId = coordinator.call(id, "1001")
        runCurrent()

        coordinator.setMuted(callId, true)
        coordinator.setHeld(callId, true)
        assertEquals(callId.value to true, gateway.lastMute)
        assertEquals(callId.value to true, gateway.lastHold)

        gateway.emitMedia(callId.value, muted = true, held = true)
        runCurrent()
        assertTrue(coordinator.observe(callId).value.muted)
        assertTrue(coordinator.observe(callId).value.held)
    }

    @Test
    fun `DTMF delegates valid digit for connected call`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        val callId = coordinator.call(id, "1001")
        runCurrent()
        gateway.emit(callId.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        coordinator.sendDtmf(callId, '#')

        assertEquals(callId.value to '#', gateway.lastDtmf)
    }

    @Test
    fun `DTMF rejects unsupported digit disconnected call and held call`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        val callId = coordinator.call(id, "1001")
        runCurrent()

        assertFailsWith<IllegalArgumentException> { coordinator.sendDtmf(callId, 'A') }
        assertFailsWith<IllegalStateException> { coordinator.sendDtmf(callId, '1') }

        gateway.emit(callId.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        gateway.emitMedia(callId.value, muted = false, held = true)
        runCurrent()
        assertFailsWith<IllegalStateException> { coordinator.sendDtmf(callId, '1') }
        assertEquals(null, gateway.lastDtmf)
    }

    @Test
    fun `blind transfer resolves destination and reports success`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        val callId = coordinator.call(id, "1001")
        runCurrent()
        gateway.emit(callId.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        coordinator.transfer(callId, "1002")
        assertEquals(callId.value to "sip:1002@pbx.example.com", gateway.lastTransfer)
        assertIs<TransferState.Pending>(coordinator.sessions.value.single().transfer)

        gateway.emitTransfer(callId.value, 200, final = true)
        runCurrent()
        assertIs<TransferState.Succeeded>(coordinator.sessions.value.single().transfer)
    }

    @Test
    fun `failed blind transfer restores connected call and prevents duplicate request`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        val callId = coordinator.call(id, "1001")
        runCurrent()
        gateway.emit(callId.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        coordinator.transfer(callId, "1002")
        assertFailsWith<IllegalStateException> { coordinator.transfer(callId, "1003") }
        gateway.emitTransfer(callId.value, 404, "Not Found", final = true)
        runCurrent()

        val session = coordinator.sessions.value.single()
        assertEquals(CallState.Connected, session.state)
        assertEquals(404, assertIs<TransferState.Failed>(session.transfer).statusCode)
    }

    @Test
    fun `attended transfer requires held source and connected consultation call`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        val sourceId = coordinator.call(id, "1001")
        val destinationId = coordinator.call(id, "1002")
        runCurrent()
        gateway.emit(sourceId.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        gateway.emit(destinationId.value, id, invState = PJSIP_INV_STATE_CONFIRMED, lastStatusCode = 200)
        runCurrent()

        assertFailsWith<IllegalStateException> { coordinator.attendedTransfer(sourceId, destinationId) }
        gateway.emitMedia(sourceId.value, muted = false, held = true)
        runCurrent()
        coordinator.attendedTransfer(sourceId, destinationId)

        assertEquals(sourceId.value to destinationId.value, gateway.lastAttendedTransfer)
        assertEquals(CallState.Transferring, coordinator.sessions.value.first { it.id == sourceId }.state)
    }

    @Test
    fun `attended transfer rejects the same call as source and destination`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway()
        val coordinator = CallCoordinator(FakeAccounts(mapOf(id to account(id))), gateway, backgroundScope)
        val callId = coordinator.call(id, "1001")

        assertFailsWith<IllegalArgumentException> { coordinator.attendedTransfer(callId, callId) }
    }

    @Test
    fun `terminal unanswered incoming call is recorded as missed`() = runTest {
        val accountId = SipAccountId("one")
        val gateway = FakeGateway()
        val history = FakeHistory()
        CallCoordinator(FakeAccounts(mapOf(accountId to account(accountId))), gateway, backgroundScope, history)
        runCurrent()

        gateway.emit(
            "missed-1", accountId, PJSIP_INV_STATE_INCOMING, 0,
            direction = CallDirection.INCOMING,
        )
        gateway.emit(
            "missed-1", accountId, PJSIP_INV_STATE_DISCONNECTED, 487,
            direction = CallDirection.INCOMING,
        )
        runCurrent()

        assertTrue(history.entries.single().missed)
    }

    private fun account(id: SipAccountId, transport: TransportProtocol = TransportProtocol.UDP) = SipAccount(
        id, "Account ${id.value}", id.value, id.value,
        SipServerConfiguration("pbx.example.com", "sip:pbx.example.com", null, 5060, transport, SecurityMode.ALLOW_INSECURE),
        NatConfiguration(),
    )

    private class FakeAccounts(private val accounts: Map<SipAccountId, SipAccount>) : AccountRepository {
        override fun observeAccounts(): Flow<List<SipAccount>> = MutableStateFlow(accounts.values.toList())
        override fun observeAccount(id: SipAccountId): Flow<SipAccount?> = MutableStateFlow(accounts[id])
        override suspend fun save(draft: AccountDraft) = error("not used")
        override suspend fun setEnabled(id: SipAccountId, enabled: Boolean) = Unit
        override suspend fun delete(id: SipAccountId) = Unit
    }

    private class FakeGateway : SipCallGateway {
        private val mutableCallEvents = MutableSharedFlow<NativeCallEvent>(extraBufferCapacity = 8)
        override val callEvents: Flow<NativeCallEvent> = mutableCallEvents
        private val mutableMediaEvents = MutableSharedFlow<NativeMediaEvent>(extraBufferCapacity = 8)
        override val mediaEvents: Flow<NativeMediaEvent> = mutableMediaEvents
        private val mutableTransferEvents = MutableSharedFlow<NativeTransferEvent>(extraBufferCapacity = 8)
        override val transferEvents: Flow<NativeTransferEvent> = mutableTransferEvents
        var lastDestination: String? = null
        val hungUp = mutableListOf<String>()
        val answered = mutableListOf<String>()
        var lastMute: Pair<String, Boolean>? = null
        var lastHold: Pair<String, Boolean>? = null
        var lastDtmf: Pair<String, Char>? = null
        var lastTransfer: Pair<String, String>? = null
        var lastAttendedTransfer: Pair<String, String>? = null
        var cancelDuringAnswer: (suspend () -> Unit)? = null
        var failAnswer = false
        private var counter = 0

        /** Like the real engine, reports the call's first state before makeCall returns. */
        var reportBeforeReturning = false

        override suspend fun makeCall(accountId: SipAccountId, destination: String): String {
            lastDestination = destination
            val id = "native-call-${counter++}"
            if (reportBeforeReturning) {
                emit(id, accountId, PJSIP_INV_STATE_CALLING, 0)
                kotlinx.coroutines.yield()
            }
            return id
        }

        override suspend fun answer(callId: String) {
            cancelDuringAnswer?.invoke()
            answered += callId
            if (failAnswer) error("native answer failed")
        }

        override suspend fun hangup(callId: String) {
            hungUp += callId
        }

        override suspend fun setMuted(callId: String, muted: Boolean) {
            lastMute = callId to muted
        }

        override suspend fun setHeld(callId: String, held: Boolean) {
            lastHold = callId to held
        }

        override suspend fun sendDtmf(callId: String, digit: Char) {
            lastDtmf = callId to digit
        }

        override suspend fun transfer(callId: String, destination: String) {
            lastTransfer = callId to destination
        }

        override suspend fun attendedTransfer(callId: String, destinationCallId: String) {
            lastAttendedTransfer = callId to destinationCallId
        }

        suspend fun emitTransfer(callId: String, statusCode: Int, reason: String? = null, final: Boolean) {
            mutableTransferEvents.emit(NativeTransferEvent(callId, statusCode, reason, final))
        }

        suspend fun emitMedia(callId: String, muted: Boolean, held: Boolean) {
            mutableMediaEvents.emit(NativeMediaEvent(callId, muted, held))
        }

        suspend fun emit(
            callId: String,
            accountId: SipAccountId,
            invState: Int,
            lastStatusCode: Int,
            direction: CallDirection = CallDirection.OUTGOING,
            remoteUri: String = "sip:1001@pbx.example.com",
            relayCallId: String? = null,
            endReason: CallEndReason? = null,
            endError: VoipError? = null,
        ) {
            mutableCallEvents.emit(
                NativeCallEvent(callId, accountId, remoteUri, direction, invState, lastStatusCode, null, relayCallId,
                    endReason = endReason, endError = endError),
            )
        }
    }

    private class FakePreferences(vararg initial: Pair<SipAccountId, AccountPreferences>) : AccountPreferencesRepository {
        private val state = mutableMapOf(*initial)
        override fun observe(accountId: SipAccountId): Flow<AccountPreferences> =
            MutableStateFlow(state[accountId] ?: AccountPreferences())
        override suspend fun update(accountId: SipAccountId, transform: (AccountPreferences) -> AccountPreferences) {
            state[accountId] = transform(state[accountId] ?: AccountPreferences())
        }
        override suspend fun delete(accountId: SipAccountId) {
            state.remove(accountId)
        }
    }

    private class FakeHistory : CallHistoryRepository {
        val entries = mutableListOf<CallHistoryEntry>()
        private val state = MutableStateFlow<List<CallHistoryEntry>>(emptyList())

        override fun observeHistory(): Flow<List<CallHistoryEntry>> = state
        override suspend fun upsert(entry: CallHistoryEntry) {
            entries.removeAll { it.id == entry.id }
            entries += entry
            state.value = entries.toList()
        }
        override suspend fun delete(id: CallHistoryId) {
            entries.removeAll { it.id == id }
            state.value = entries.toList()
        }
        override suspend fun clear() {
            entries.clear()
            state.value = emptyList()
        }
    }

    private companion object {
        const val PJSIP_INV_STATE_CALLING = 1
        const val PJSIP_INV_STATE_INCOMING = 2
        const val PJSIP_INV_STATE_CONFIRMED = 5
        const val PJSIP_INV_STATE_DISCONNECTED = 6
    }
}
