package com.yeyofone.core.registration

import com.yeyofone.core.account.AccountDraft
import com.yeyofone.core.account.AccountRepository
import com.yeyofone.core.account.AccountSecretProvider
import com.yeyofone.core.model.NatConfiguration
import com.yeyofone.core.model.RegistrationState
import com.yeyofone.core.model.SecurityMode
import com.yeyofone.core.model.SignalingPolicyException
import com.yeyofone.core.model.SignalingPolicyViolation
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.model.SipServerConfiguration
import com.yeyofone.core.model.TransportProtocol
import com.yeyofone.core.model.VoipError
import com.yeyofone.core.voip.NativeRegistrationEvent
import com.yeyofone.core.voip.SipRegistrationGateway
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RegistrationCoordinatorTest {
    @Test
    fun `successful registration preserves safe details and expiry`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway { NativeRegistrationEvent(id, 200, "OK", 300) }
        val manager = manager(mapOf(id to account(id)), gateway) { awaitCancellation() }

        manager.register(id)
        runCurrent()

        assertIs<RegistrationState.Registered>(manager.observe(id).value)
        assertEquals(200, manager.observeDetails(id).value.sipResponseCode)
        assertEquals("sip:pbx.example.com", manager.observeDetails(id).value.registrar)
    }

    @Test
    fun `a backend that owns renewal is submitted once and only observed`() = runTest {
        val id = SipAccountId("owned")
        val gateway = FakeGateway(ownsRegistrationRenewal = true) { NativeRegistrationEvent(it, 200, null, 300) }
        val delays = mutableListOf<Long>()
        val manager = manager(mapOf(id to account(id)), gateway) { delays += it }

        manager.register(id)
        runCurrent()
        assertIs<RegistrationState.Registered>(manager.observe(id).value)

        // The engine refreshes on its own: a later event moves the state, nothing is re-submitted.
        gateway.emit(NativeRegistrationEvent(id, 200, null, 600))
        runCurrent()
        assertEquals(1, gateway.createCount)
        assertEquals(1, gateway.registrationRequests[id])
        assertTrue(delays.isEmpty(), "no refresh timer may run beside the engine's own renewal")

        // A failure the engine will retry is shown, and a later success clears it, still without a second scheduler.
        gateway.emit(NativeRegistrationEvent(id, 503, null, 0))
        runCurrent()
        assertIs<RegistrationState.Failed>(manager.observe(id).value)
        gateway.emit(NativeRegistrationEvent(id, 200, null, 300))
        runCurrent()
        assertIs<RegistrationState.Registered>(manager.observe(id).value)
        assertEquals(1, gateway.createCount)
        assertTrue(delays.isEmpty())
    }

    @Test
    fun `a backend that owns renewal still reports an authentication reason without a status code`() = runTest {
        val id = SipAccountId("owned-auth")
        val gateway = FakeGateway(ownsRegistrationRenewal = true) { NativeRegistrationEvent(it, null, "registration authentication rejected", 0) }
        val manager = manager(mapOf(id to account(id)), gateway) { }

        manager.register(id)
        runCurrent()

        val state = assertIs<RegistrationState.Failed>(manager.observe(id).value)
        assertIs<VoipError.Authentication>(state.error)
    }

    @Test
    fun `authentication failure does not retry`() = runTest {
        val id = SipAccountId("auth")
        val gateway = FakeGateway { NativeRegistrationEvent(id, 403, "Forbidden", 0) }
        val delays = mutableListOf<Long>()
        val manager = manager(mapOf(id to account(id)), gateway) { delays += it }

        manager.register(id)
        runCurrent()

        assertIs<RegistrationState.Failed>(manager.observe(id).value)
        assertEquals(1, gateway.registrationRequests[id])
        assertTrue(delays.isEmpty())
    }

    @Test
    fun `certificate failure is a TLS error and does not retry`() = runTest {
        val id = SipAccountId("tls")
        val gateway = FakeGateway {
            NativeRegistrationEvent(id, 503, "SSL certificate verification error (PJSIP_TLS_ECERTVERIF)", 0)
        }
        val delays = mutableListOf<Long>()
        val manager = manager(mapOf(id to account(id)), gateway) { delays += it }

        manager.register(id)
        runCurrent()

        val state = assertIs<RegistrationState.Failed>(manager.observe(id).value)
        assertIs<VoipError.Tls>(state.error)
        assertEquals(null, state.retryAt)
        assertEquals(1, gateway.registrationRequests[id])
        assertTrue(delays.isEmpty())
    }

    @Test
    fun `server failures back off independently per account`() = runTest {
        val one = SipAccountId("one")
        val two = SipAccountId("two")
        val gateway = FakeGateway { NativeRegistrationEvent(it, 503, "Unavailable", 0) }
        val delays = mutableListOf<Long>()
        val manager = manager(mapOf(one to account(one), two to account(two)), gateway) {
            delays += it
            awaitCancellation()
        }

        manager.register(one)
        manager.register(two)
        runCurrent()

        assertEquals(1, gateway.registrationRequests[one])
        assertEquals(1, gateway.registrationRequests[two])
        assertEquals(2, delays.size)
        assertTrue(delays.all { it in 1_000..1_500 })
    }

    @Test
    fun `unregister cancels retry and disposes only requested account`() = runTest {
        val one = SipAccountId("one")
        val two = SipAccountId("two")
        val gateway = FakeGateway { NativeRegistrationEvent(it, 503, "Unavailable", 0) }
        val manager = manager(mapOf(one to account(one), two to account(two)), gateway) { awaitCancellation() }
        manager.register(one)
        manager.register(two)
        runCurrent()

        manager.unregister(one)

        assertEquals(RegistrationState.Unregistered, manager.observe(one).value)
        assertEquals(listOf(one), gateway.removed)
        assertIs<RegistrationState.Failed>(manager.observe(two).value)
    }

    @Test
    fun `a network switch hands PJSIP the IP change and follows its re-registration`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway { NativeRegistrationEvent(id, 200, "OK", 300) }
        val changes = MutableSharedFlow<Unit>()
        val manager = manager(mapOf(id to account(id)), gateway, changes) { awaitCancellation() }
        manager.register(id)
        runCurrent()
        assertEquals(1, gateway.registrationRequests[id])

        gateway.onNetworkChange = { gateway.emit(NativeRegistrationEvent(id, 200, "OK", 600)) }
        changes.emit(Unit)
        runCurrent()

        assertEquals(1, gateway.networkChanges)
        // The IP change's own REGISTER is followed; no second registration is requested.
        assertEquals(1, gateway.registrationRequests[id])
        val state = assertIs<RegistrationState.Registered>(manager.observe(id).value)
        assertEquals(Instant.parse("2026-09-15T12:10:00Z"), state.expiresAt)
    }

    @Test
    fun `a failed re-registration after a network switch falls back to registering again`() = runTest {
        val id = SipAccountId("one")
        val gateway = FakeGateway { NativeRegistrationEvent(id, 200, "OK", 300) }
        val changes = MutableSharedFlow<Unit>()
        val manager = manager(mapOf(id to account(id)), gateway, changes) { awaitCancellation() }
        manager.register(id)
        runCurrent()

        gateway.onNetworkChange = { gateway.emit(NativeRegistrationEvent(id, 408, "Request Timeout", 0)) }
        changes.emit(Unit)
        runCurrent()

        assertEquals(2, gateway.registrationRequests[id])
        assertIs<RegistrationState.Registered>(manager.observe(id).value)
    }

    @Test
    fun `network changes ignore the first network and report switches and returns`() = runTest {
        val seen = mutableListOf<Unit>()
        networkChanges(kotlinx.coroutines.flow.flowOf("wifi|1", "wifi|1", "cell|2", null, "cell|2", "cell|3", "wifi|1"))
            .collect { seen += it }
        // cell|2 (switch), cell|2 after a loss (return), cell|3 (new address), wifi|1 (switch back).
        assertEquals(4, seen.size)
        val none = mutableListOf<Unit>()
        networkChanges(kotlinx.coroutines.flow.flowOf(null, "wifi|1", "wifi|1")).collect { none += it }
        assertTrue(none.isEmpty())
    }

    @Test
    fun `SIP and native failures map to typed safe errors`() {
        val id = SipAccountId("mapping")
        assertIs<VoipError.Authentication>(NativeRegistrationEvent(id, 401, "raw", 0).toVoipError())
        assertIs<VoipError.SipResponse>(NativeRegistrationEvent(id, 488, "raw", 0).toVoipError())
        assertIs<VoipError.SipResponse>(NativeRegistrationEvent(id, 503, "raw", 0).toVoipError())
        assertIs<VoipError.Dns>(IllegalStateException("DNS resolve failed for redacted host").toVoipError())
        assertIs<VoipError.Transport>(IllegalStateException("transport unavailable").toVoipError())
        assertIs<VoipError.Tls>(IllegalStateException("TLS certificate failure").toVoipError())
        assertIs<VoipError.Tls>(NativeRegistrationEvent(id, 503, "Certificate verification error", 0).toVoipError())
        assertIs<VoipError.Tls>(NativeRegistrationEvent(id, null, "SSL handshake failed", 0).toVoipError())
        assertIs<VoipError.Tls>(IllegalStateException("TLS transport is unavailable").toVoipError())
        assertIs<VoipError.Tls>(
            SignalingPolicyException(SignalingPolicyViolation("registrarUri", "sets transport=udp", true)).toVoipError(),
        )
        assertIs<VoipError.InvalidConfiguration>(
            SignalingPolicyException(SignalingPolicyViolation("registrarUri", "uses sips:", false)).toVoipError(),
        )
    }

    private fun kotlinx.coroutines.test.TestScope.manager(
        accounts: Map<SipAccountId, SipAccount>,
        gateway: FakeGateway,
        changes: Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
        delay: suspend (Long) -> Unit,
    ) = RegistrationCoordinator(
        FakeAccounts(accounts),
        AccountSecretProvider { _, consumer -> consumer("test-only".toCharArray()); true },
        gateway,
        object : NetworkStatus {
            override fun online(): Flow<Boolean> = MutableStateFlow(true)
            override fun changes(): Flow<Unit> = changes
        },
        backgroundScope,
        Clock.fixed(Instant.parse("2026-09-15T12:00:00Z"), ZoneOffset.UTC),
        Random(1),
        delay,
    )

    private fun account(id: SipAccountId) = SipAccount(
        id, "Account ${id.value}", id.value, id.value,
        SipServerConfiguration("pbx.example.com", "sip:pbx.example.com", null, 5060, TransportProtocol.UDP, SecurityMode.ALLOW_INSECURE),
        NatConfiguration(),
    )

    private class FakeAccounts(private val accounts: Map<SipAccountId, SipAccount>) : AccountRepository {
        override fun observeAccounts(): Flow<List<SipAccount>> = MutableStateFlow(accounts.values.toList())
        override fun observeAccount(id: SipAccountId): Flow<SipAccount?> = MutableStateFlow(accounts[id])
        override suspend fun save(draft: AccountDraft) = error("not used")
        override suspend fun setEnabled(id: SipAccountId, enabled: Boolean) = Unit
        override suspend fun delete(id: SipAccountId) = Unit
    }

    private class FakeGateway(
        override val ownsRegistrationRenewal: Boolean = false,
        private val response: (SipAccountId) -> NativeRegistrationEvent,
    ) : SipRegistrationGateway {
        private val mutableEvents = MutableSharedFlow<NativeRegistrationEvent>(extraBufferCapacity = 8)
        suspend fun emit(event: NativeRegistrationEvent) = mutableEvents.emit(event)
        var createCount = 0
        override val events: Flow<NativeRegistrationEvent> = mutableEvents
        val registrationRequests = mutableMapOf<SipAccountId, Int>()
        val removed = mutableListOf<SipAccountId>()
        var networkChanges = 0
        var onNetworkChange: suspend () -> Unit = {}
        override suspend fun handleNetworkChange() { networkChanges++; onNetworkChange() }
        override suspend fun createOrUpdate(account: SipAccount, password: CharArray) { createCount++ }
        override suspend fun setRegistration(accountId: SipAccountId, renew: Boolean) {
            if (renew) {
                registrationRequests[accountId] = (registrationRequests[accountId] ?: 0) + 1
                mutableEvents.emit(response(accountId))
            }
        }
        override suspend fun remove(accountId: SipAccountId) { removed += accountId }
    }
}
