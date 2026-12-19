package com.yeyofone.core.registration

import com.yeyofone.core.account.AccountRepository
import com.yeyofone.core.account.AccountSecretProvider
import com.yeyofone.core.model.RegistrationDetails
import com.yeyofone.core.model.RegistrationState
import com.yeyofone.core.model.SignalingPolicyException
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.model.VoipError
import com.yeyofone.core.voip.NativeRegistrationEvent
import com.yeyofone.core.voip.RegistrationManager
import com.yeyofone.core.voip.SipRegistrationGateway
import java.time.Clock
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

class RegistrationCoordinator(
    private val accounts: AccountRepository,
    private val secrets: AccountSecretProvider,
    private val gateway: SipRegistrationGateway,
    private val network: NetworkStatus,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.systemUTC(),
    private val random: Random = Random.Default,
    private val delayMillis: suspend (Long) -> Unit = { delay(it) },
) : RegistrationManager {
    private val states = ConcurrentHashMap<SipAccountId, MutableStateFlow<RegistrationState>>()
    private val details = ConcurrentHashMap<SipAccountId, MutableStateFlow<RegistrationDetails>>()
    private val jobs = ConcurrentHashMap<SipAccountId, Job>()

    init {
        // A network switch leaves the PBX with a stale contact and active calls with dead media
        // addresses. PJSIP's IP-change handling fixes both (M08); each account's loop is then
        // restarted to follow the re-registration it sends instead of sending another.
        scope.launch {
            network.changes().collect {
                val active = jobs.keys.toList()
                // Listen before asking for the change, so the REGISTER it sends can't be missed.
                val reregistered = active.associateWith { id ->
                    scope.async(start = CoroutineStart.UNDISPATCHED) {
                        withTimeoutOrNull(15_000) { gateway.events.filter { it.accountId == id }.first() }
                    }
                }
                val handled = runCatching { gateway.handleNetworkChange() }.isSuccess
                active.forEach { id ->
                    jobs.remove(id)?.cancel()
                    val pending = reregistered.getValue(id).takeIf { handled }
                    if (pending == null) reregistered.getValue(id).cancel()
                    jobs[id] = scope.launch { registrationLoop(id, pending) }
                }
            }
        }
    }

    override fun observe(accountId: SipAccountId): StateFlow<RegistrationState> =
        states.getOrPut(accountId) { MutableStateFlow(RegistrationState.Unregistered) }

    override fun observeDetails(accountId: SipAccountId): StateFlow<RegistrationDetails> =
        details.getOrPut(accountId) { MutableStateFlow(RegistrationDetails()) }

    override suspend fun register(accountId: SipAccountId) {
        jobs.remove(accountId)?.cancel()
        jobs[accountId] = scope.launch { registrationLoop(accountId) }
    }

    override suspend fun unregister(accountId: SipAccountId) {
        jobs.remove(accountId)?.cancel()
        state(accountId).value = RegistrationState.Unregistering
        runCatching { gateway.setRegistration(accountId, false) }
        gateway.remove(accountId)
        state(accountId).value = RegistrationState.Unregistered
    }

    /** [afterNetworkChange]: the account's re-registration from PJSIP's IP-change handling, to follow first. */
    private suspend fun registrationLoop(id: SipAccountId, afterNetworkChange: Deferred<NativeRegistrationEvent?>? = null) {
        val account = accounts.observeAccount(id).first()
        if (account == null || !account.enabled) {
            state(id).value = RegistrationState.Disabled
            return
        }
        if (gateway.ownsRegistrationRenewal) {
            observeOwnedRegistration(id, account)
            return
        }
        var attempt = 0
        var followed = afterNetworkChange
        while (true) {
            if (!network.online().first()) {
                state(id).value = RegistrationState.Failed(VoipError.Network("Device is offline"))
                network.online().filter { it }.first()
            }
            state(id).value = if (attempt == 0) RegistrationState.Registering else RegistrationState.Refreshing
            val started = clock.instant()
            // Follow the IP change's own REGISTER; if it doesn't succeed in time, register normally.
            val viaNetworkChange = followed?.let { pending -> followed = null; pending.await() }
            val result = viaNetworkChange?.takeIf { it.sipCode in 200..299 && it.expirationSeconds > 0 }?.let { Result.success(it) }
                ?: runCatching { registerOnce(id, account) }
            val event = result.getOrNull()
            if (event != null && event.sipCode in 200..299 && event.expirationSeconds > 0) {
                attempt = 0
                val now = clock.instant()
                val expires = now.plusSeconds(event.expirationSeconds)
                state(id).value = RegistrationState.Registered(expires)
                detail(id).value = RegistrationDetails(
                    event.sipCode, event.safeReason, java.time.Duration.between(started, now).toMillis().milliseconds,
                    now, null, expires, account.server.transport, account.server.registrarUri,
                )
                delayMillis(((event.expirationSeconds - 5).coerceAtLeast(1)) * 1_000)
                continue
            }
            val now = clock.instant()
            val error = result.exceptionOrNull()?.toVoipError() ?: event.toVoipError()
            val recoverable = error !is VoipError.Authentication && error !is VoipError.Tls &&
                error !is VoipError.InvalidConfiguration
            val wait = if (recoverable) retryDelay(attempt++) else null
            val retryAt = wait?.let(now::plusMillis)
            state(id).value = RegistrationState.Failed(error, retryAt)
            detail(id).update { it.copy(
                sipResponseCode = event?.sipCode, reason = event?.safeReason, lastFailure = now,
                transport = account.server.transport, registrar = account.server.registrarUri,
            ) }
            if (wait == null) return
            delayMillis(wait)
        }
    }

    /**
     * For a backend that renews and retries by itself: submit the account once (retrying only a
     * failed submission) and then only observe its events. No refresh timer and no re-registration
     * is scheduled here, so the backend is the single renewal owner.
     */
    private suspend fun observeOwnedRegistration(id: SipAccountId, account: com.yeyofone.core.model.SipAccount) =
        coroutineScope {
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                gateway.events.filter { it.accountId == id }.collect { onOwnedEvent(id, account, it) }
            }
            var attempt = 0
            while (true) {
                if (!network.online().first()) {
                    state(id).value = RegistrationState.Failed(VoipError.Network("Device is offline"))
                    network.online().filter { it }.first()
                }
                state(id).value = RegistrationState.Registering
                val result = runCatching {
                    secrets.consume(id) { password ->
                        gateway.createOrUpdate(account, password)
                        gateway.setRegistration(id, true)
                    }
                }
                if (result.getOrNull() == true) break
                val error = result.exceptionOrNull()?.toVoipError()
                    ?: VoipError.Authentication("Account credential is unavailable")
                val recoverable = error !is VoipError.Authentication && error !is VoipError.Tls &&
                    error !is VoipError.InvalidConfiguration
                val wait = if (recoverable) retryDelay(attempt++) else null
                state(id).value = RegistrationState.Failed(error, wait?.let(clock.instant()::plusMillis))
                detail(id).update { it.copy(lastFailure = clock.instant()) }
                if (wait == null) {
                    collector.cancel()
                    return@coroutineScope
                }
                delayMillis(wait)
            }
            collector.join()
        }

    private fun onOwnedEvent(id: SipAccountId, account: com.yeyofone.core.model.SipAccount, event: NativeRegistrationEvent) {
        val now = clock.instant()
        if (event.sipCode in 200..299 && event.expirationSeconds > 0) {
            val expires = now.plusSeconds(event.expirationSeconds)
            state(id).value = RegistrationState.Registered(expires)
            detail(id).value = RegistrationDetails(
                event.sipCode, event.safeReason, null, now, null, expires,
                account.server.transport, account.server.registrarUri,
            )
        } else {
            // The backend keeps retrying; the failure is shown until its next event.
            state(id).value = RegistrationState.Failed(event.toVoipError(), null)
            detail(id).update { it.copy(
                sipResponseCode = event.sipCode, reason = event.safeReason, lastFailure = now,
                transport = account.server.transport, registrar = account.server.registrarUri,
            ) }
        }
    }

    private suspend fun registerOnce(id: SipAccountId, account: com.yeyofone.core.model.SipAccount): NativeRegistrationEvent =
        coroutineScope {
            val event = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeout(15_000) { gateway.events.filter { it.accountId == id }.first() }
            }
            val found = secrets.consume(id) { password ->
                gateway.createOrUpdate(account, password)
                gateway.setRegistration(id, true)
            }
            if (!found) throw IllegalStateException("Account credential is unavailable")
            event.await()
        }

    private fun retryDelay(attempt: Int): Long {
        val base = min(60_000L, 1_000L shl attempt.coerceAtMost(6))
        return base + random.nextLong(0, base / 2 + 1)
    }

    private fun state(id: SipAccountId) = states.getOrPut(id) { MutableStateFlow(RegistrationState.Unregistered) }
    private fun detail(id: SipAccountId) = details.getOrPut(id) { MutableStateFlow(RegistrationDetails()) }
}

internal fun NativeRegistrationEvent?.toVoipError(): VoipError {
    val code = this?.sipCode
    val reason = this?.safeReason.orEmpty().lowercase()
    return when {
        // PJSIP reports certificate failures as locally generated 503s with a TLS/SSL reason
        // (PJSIP_TLS_ECERTVERIF). Generic handshake errors carry bare OpenSSL text and stay
        // retryable, since a network reset mid-handshake looks the same.
        "certificate" in reason || "tls" in reason || "ssl" in reason -> VoipError.Tls("Secure transport failed")
        "authentication" in reason -> VoipError.Authentication("Registration authentication failed")
        code == 401 || code == 403 || code == 407 -> VoipError.Authentication("Registration authentication failed")
        code != null && code >= 500 -> VoipError.SipResponse(code, "Registration server error")
        code != null -> VoipError.SipResponse(code, "Registration rejected")
        else -> VoipError.Network("Registration timed out")
    }
}

internal fun Throwable.toVoipError(): VoipError {
    if (this is kotlinx.coroutines.TimeoutCancellationException) return VoipError.Network("Registration timed out")
    if (this is CancellationException) throw this
    if (this is com.yeyofone.core.voip.VoipException) return error
    if (this is SignalingPolicyException) {
        return if (violation.bypassesTls) VoipError.Tls("Secure signaling policy violated")
        else VoipError.InvalidConfiguration("SIP transport configuration conflict")
    }
    val safe = message.orEmpty().lowercase()
    return when {
        "credential" in safe -> VoipError.Authentication("Account credential is unavailable")
        "tls" in safe || "certificate" in safe -> VoipError.Tls("Secure transport failed")
        "dns" in safe || "resolve" in safe -> VoipError.Dns("Registrar could not be resolved")
        "transport" in safe -> VoipError.Transport("SIP transport failed")
        else -> VoipError.Network("Registration failed")
    }
}
