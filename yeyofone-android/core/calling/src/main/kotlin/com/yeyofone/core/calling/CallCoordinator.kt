package com.yeyofone.core.calling

import com.yeyofone.core.account.AccountPreferencesRepository
import com.yeyofone.core.account.AccountRepository
import com.yeyofone.core.model.CallDirection
import com.yeyofone.core.model.CallEndReason
import com.yeyofone.core.model.CallId
import com.yeyofone.core.model.CallHistoryEntry
import com.yeyofone.core.model.CallHistoryId
import com.yeyofone.core.model.CallSession
import com.yeyofone.core.model.CallState
import com.yeyofone.core.model.MediaState
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.model.TransferState
import com.yeyofone.core.model.TransportProtocol
import com.yeyofone.core.model.VoipError
import com.yeyofone.core.voip.AudioRouteManager
import com.yeyofone.core.voip.CallDialog
import com.yeyofone.core.voip.CallManager
import com.yeyofone.core.voip.CallHistoryRepository
import com.yeyofone.core.voip.MediaManager
import com.yeyofone.core.voip.NativeCallEvent
import com.yeyofone.core.voip.NativeTransferEvent
import com.yeyofone.core.voip.SipCallGateway
import com.yeyofone.core.voip.SipHandoffGateway
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class CallCoordinator(
    private val accounts: AccountRepository,
    private val gateway: SipCallGateway,
    scope: CoroutineScope,
    private val history: CallHistoryRepository? = null,
    private val preferences: AccountPreferencesRepository? = null,
    private val handoff: SipHandoffGateway? = null,
    private val audioRoutes: AudioRouteManager? = null,
) : CallManager, MediaManager {
    private val mutableSessions = MutableStateFlow<List<CallSession>>(emptyList())
    @Volatile private var busyCallers: Set<String> = emptySet()

    override fun setBusyCallers(extensions: Set<String>) {
        busyCallers = extensions
    }
    override val sessions: StateFlow<List<CallSession>> = mutableSessions.asStateFlow()
    private val mediaStates = mutableMapOf<CallId, MutableStateFlow<MediaState>>()
    private val locallyEndedCalls = ConcurrentHashMap.newKeySet<CallId>()
    private val commandMutex = Mutex()
    private val audioLifecycleMutex = Mutex()

    init {
        scope.launch {
            sessions.collect {
                audioLifecycleMutex.withLock { releaseAudioIfIdle() }
            }
        }
        scope.launch {
            gateway.callEvents.collect { event -> onCallEvent(event) }
        }
        scope.launch {
            gateway.mediaEvents.collect { event ->
                val id = CallId(event.callId)
                mediaState(id).value = mediaState(id).value.copy(muted = event.muted, held = event.held)
            }
        }
        scope.launch {
            gateway.transferEvents.collect { event -> onTransferEvent(event) }
        }
    }

    private suspend fun releaseAudioIfIdle() {
        if (sessions.value.all { it.state.isTerminal() }) audioRoutes?.releaseAfterCall()
    }

    // Own routing at the call layer, including auto-answer and handoff without an Activity.
    private suspend fun <T> withCallAudio(block: suspend () -> T): T = audioLifecycleMutex.withLock {
        try {
            audioRoutes?.prepareForCall()
            block()
        } finally {
            withContext(NonCancellable) { releaseAudioIfIdle() }
        }
    }

    override suspend fun call(accountId: SipAccountId, destination: String): CallId = withCallAudio {
        val account = accounts.observeAccount(accountId).first()
            ?: error("Account does not exist")
        val uri = destination.toSipUri(account.server.domain)
        val nativeId = gateway.makeCall(accountId, uri.forTransport(account.server.transport))
        val id = CallId(nativeId)
        val session = CallSession(
            id = id,
            accountId = accountId,
            remoteUri = uri,
            direction = CallDirection.OUTGOING,
            state = CallState.Preparing,
            createdAt = Instant.now(),
        )
        // The engine may already have reported this call (its first event can arrive before makeCall
        // returns), so never list it twice: a duplicate counts as a second live call and makes the
        // next incoming call look like it is over capacity.
        mutableSessions.update { current -> if (current.any { it.id == id }) current else current + session }
        history?.upsert(session.toHistoryEntry())
        id
    }

    /**
     * Takes over [offer], a call announced by another device of the same account: the INVITE
     * replaces that device's dialog, so the PBX moves the call here without the other party noticing.
     */
    suspend fun takeOver(offer: HandoffOffer): CallId = withCallAudio {
        val gateway = checkNotNull(handoff) { "Call handoff is not available" }
        val account = accounts.observeAccount(offer.accountId).first()
            ?: error("Account does not exist")
        val uri = offer.remote.toSipUri(account.server.domain)
        val nativeId = gateway.makeReplacingCall(
            offer.accountId,
            uri.forTransport(account.server.transport),
            CallDialog(offer.callId, offer.localTag, offer.remoteTag, offer.remote),
        )
        val id = CallId(nativeId)
        val session = CallSession(
            id = id,
            accountId = offer.accountId,
            remoteUri = uri,
            direction = CallDirection.OUTGOING,
            state = CallState.Preparing,
            createdAt = Instant.now(),
        )
        // The engine may already have reported this call (its first event can arrive before makeCall
        // returns), so never list it twice: a duplicate counts as a second live call and makes the
        // next incoming call look like it is over capacity.
        mutableSessions.update { current -> if (current.any { it.id == id }) current else current + session }
        history?.upsert(session.toHistoryEntry())
        id
    }

    /** The SIP dialog of a live call, for offering it to the account's other devices. */
    suspend fun dialog(callId: CallId): CallDialog? = handoff?.callDialog(callId.value)

    override suspend fun answer(callId: CallId) {
        commandMutex.withLock {
            val session = sessions.value.firstOrNull { it.id == callId } ?: return
            if (session.state != CallState.Incoming && session.state != CallState.Ringing) return
            mutableSessions.update { current ->
                current.map { if (it.id == callId) it.copy(state = CallState.Answering) else it }
            }
            try {
                withCallAudio {
                    // The caller may have hung up while a Bluetooth connection was pending.
                    if (sessions.value.any { it.id == callId && it.state == CallState.Answering }) {
                        gateway.answer(callId.value)
                    }
                }
            } catch (error: Exception) {
                mutableSessions.update { current ->
                    current.map {
                        // A concurrent native event (e.g. the caller cancelling) may have already
                        // moved this session on while gateway.answer() was in flight - don't
                        // resurrect a call that's already correctly Disconnected/Failed.
                        if (it.id == callId && it.state == CallState.Answering) {
                            it.copy(state = CallState.Failed(VoipError.Native(error.message ?: "Answer failed")))
                        } else it
                    }
                }
            }
        }
    }

    override suspend fun reject(callId: CallId) {
        commandMutex.withLock {
            val session = sessions.value.firstOrNull { it.id == callId } ?: return
            if (session.state == CallState.Disconnecting || session.state.isTerminal()) return
            if (session.state == CallState.Incoming || session.state == CallState.Ringing) {
                mutableSessions.update { current ->
                    current.map { if (it.id == callId) it.copy(state = CallState.Disconnecting) else it }
                }
            }
            try {
                gateway.hangup(callId.value)
            } catch (error: Exception) {
                mutableSessions.update { current ->
                    current.map {
                        // As with answer(), a concurrent native event may have already resolved
                        // this call while gateway.hangup() was in flight.
                        if (it.id == callId && !it.state.isTerminal()) {
                            it.copy(state = CallState.Failed(VoipError.Native(error.message ?: "Reject failed")))
                        } else it
                    }
                }
            }
        }
    }

    override suspend fun end(callId: CallId) {
        val session = sessions.value.firstOrNull { it.id == callId } ?: return
        if (session.state == CallState.Disconnecting || session.state.isTerminal()) return
        locallyEndedCalls += callId
        mutableSessions.update { current ->
            current.map { if (it.id == callId) it.copy(state = CallState.Disconnecting) else it }
        }
        try {
            gateway.hangup(callId.value)
        } catch (error: Exception) {
            locallyEndedCalls -= callId
            mutableSessions.update { current ->
                current.map {
                    if (it.id == callId && it.state == CallState.Disconnecting) {
                        it.copy(state = CallState.Failed(VoipError.Native(error.message ?: "Hangup failed")))
                    } else it
                }
            }
        }
    }

    override suspend fun sendDtmf(callId: CallId, digit: Char) {
        require(digit in DTMF_DIGITS) { "Unsupported DTMF digit" }
        val session = sessions.value.firstOrNull { it.id == callId }
            ?: error("Call does not exist")
        check(session.state == CallState.Connected) { "DTMF requires a connected call" }
        check(!mediaState(callId).value.held) { "DTMF is unavailable while the call is held" }
        gateway.sendDtmf(callId.value, digit)
    }

    override suspend fun transfer(callId: CallId, destination: String) {
        require(destination.isNotBlank()) { "Transfer destination must not be blank" }
        val session = sessions.value.firstOrNull { it.id == callId }
            ?: error("Call does not exist")
        check(session.state == CallState.Connected) { "Transfer requires a connected call" }
        check(!mediaState(callId).value.held) { "Transfer is unavailable while the call is held" }
        val account = accounts.observeAccount(session.accountId).first()
            ?: error("Account does not exist")
        val uri = destination.toSipUri(account.server.domain)
        mutableSessions.update { current ->
            current.map {
                if (it.id == callId) it.copy(state = CallState.Transferring, transfer = TransferState.Pending(uri)) else it
            }
        }
        try {
            gateway.transfer(callId.value, uri)
        } catch (error: Exception) {
            mutableSessions.update { current ->
                current.map {
                    if (it.id == callId) {
                        it.copy(
                            state = CallState.Connected,
                            transfer = TransferState.Failed(uri, null, error.message?.take(120)),
                        )
                    } else it
                }
            }
        }
    }

    override suspend fun attendedTransfer(callId: CallId, destinationCallId: CallId) {
        require(callId != destinationCallId) { "Attended transfer requires two different calls" }
        commandMutex.withLock {
            val source = sessions.value.firstOrNull { it.id == callId }
                ?: error("Source call does not exist")
            val destination = sessions.value.firstOrNull { it.id == destinationCallId }
                ?: error("Destination call does not exist")
            check(source.accountId == destination.accountId) { "Calls must use the same SIP account" }
            check(source.state == CallState.Connected) { "Source call must be connected" }
            check(destination.state == CallState.Connected) { "Destination call must be connected" }
            check(mediaState(callId).value.held) { "Source call must be held" }
            check(source.transfer !is TransferState.Pending) { "Transfer is already pending" }
            val target = destination.remoteUri
            mutableSessions.update { current ->
                current.map {
                    if (it.id == callId) it.copy(state = CallState.Transferring, transfer = TransferState.Pending(target)) else it
                }
            }
            try {
                gateway.attendedTransfer(callId.value, destinationCallId.value)
            } catch (error: Exception) {
                mutableSessions.update { current ->
                    current.map {
                        // Only resurrect the session if it's still where we left it - a concurrent
                        // native disconnect event may have already moved it on while the transfer
                        // attempt was in flight.
                        if (it.id == callId && it.state == CallState.Transferring) {
                            it.copy(
                                state = CallState.Connected,
                                transfer = TransferState.Failed(target, null, error.message?.take(120)),
                            )
                        } else it
                    }
                }
            }
        }
    }

    override suspend fun startRecording(callId: CallId, path: String) {
        val session = sessions.value.firstOrNull { it.id == callId } ?: error("Call does not exist")
        check(session.state == CallState.Connected) { "Only a connected call can be recorded" }
        gateway.startRecording(callId.value, path)
    }

    override suspend fun stopRecording(callId: CallId) {
        gateway.stopRecording(callId.value)
    }

    override suspend fun inputLevel(callId: CallId?): Float = gateway.inputLevel(callId?.value)

    override suspend fun mergeCalls(callId: CallId, otherCallId: CallId) {
        require(callId != otherCallId) { "A conference needs two different calls" }
        commandMutex.withLock {
            val first = sessions.value.firstOrNull { it.id == callId } ?: error("First call does not exist")
            val second = sessions.value.firstOrNull { it.id == otherCallId } ?: error("Second call does not exist")
            check(first.state == CallState.Connected) { "First call must be connected" }
            check(second.state == CallState.Connected) { "Second call must be connected" }
            gateway.mergeCalls(callId.value, otherCallId.value)
        }
    }

    override fun observe(callId: CallId): StateFlow<MediaState> = mediaState(callId).asStateFlow()

    override suspend fun setMuted(callId: CallId, muted: Boolean) {
        gateway.setMuted(callId.value, muted)
    }

    override suspend fun setHeld(callId: CallId, held: Boolean) {
        gateway.setHeld(callId.value, held)
    }

    private fun mediaState(callId: CallId): MutableStateFlow<MediaState> =
        mediaStates.getOrPut(callId) { MutableStateFlow(MediaState()) }

    private suspend fun onCallEvent(event: NativeCallEvent) {
        val id = CallId(event.callId)
        val nativeState = event.toCallState()
        val state = if (event.invState == PJSIP_INV_STATE_DISCONNECTED && locallyEndedCalls.remove(id)) {
            CallState.Disconnected(CallEndReason.LOCAL_HANGUP)
        } else if (event.invState == PJSIP_INV_STATE_DISCONNECTED && event.endedElsewhere) {
            CallState.Disconnected(CallEndReason.ELSEWHERE)
        } else if (event.invState == PJSIP_INV_STATE_DISCONNECTED && event.endError != null) {
            CallState.Failed(event.endError!!)
        } else if (event.invState == PJSIP_INV_STATE_DISCONNECTED && event.endReason != null) {
            CallState.Disconnected(event.endReason!!)
        } else {
            nativeState
        }
        // A fresh incoming call is exactly the session that doesn't exist in mutableSessions yet;
        // later events for the same callId (180, 200, BYE, ...) go through the update branch
        // below instead, so this only ever fires once per call.
        val isNewIncomingCall = event.direction == CallDirection.INCOMING &&
            sessions.value.none { it.id == id } &&
            (state == CallState.Incoming || state == CallState.Ringing)
        val now = Instant.now()
        mutableSessions.update { sessions ->
            if (sessions.none { it.id == id }) {
                sessions + CallSession(
                    id = id,
                    accountId = event.accountId,
                    remoteUri = event.remoteUri,
                    direction = event.direction,
                    state = state,
                    createdAt = now,
                    connectedAt = now.takeIf { state == CallState.Connected },
                    endedAt = now.takeIf { state is CallState.Disconnected || state is CallState.Failed },
                    relayCallId = event.relayCallId,
                )
            } else {
                sessions.map { session ->
                    if (session.id != id) return@map session
                    if ((session.state == CallState.Answering ||
                            session.state == CallState.Connecting ||
                            session.state == CallState.Connected) &&
                        (state == CallState.Incoming || state == CallState.Ringing)
                    ) return@map session
                    session.copy(
                        state = state,
                        connectedAt = session.connectedAt ?: now.takeIf { state == CallState.Connected },
                        endedAt = session.endedAt ?: now.takeIf { state is CallState.Disconnected || state is CallState.Failed },
                    )
                }
            }
        }
        mutableSessions.value.firstOrNull { it.id == id }?.let { history?.upsert(it.toHistoryEntry()) }
        if (isNewIncomingCall) applyIncomingPreferences(id, event.accountId)
    }

    /**
     * Capacity / Allow Incoming / Do Not Disturb / Auto-Answer, enforced the instant a new
     * incoming call exists - before IncomingCallService's own [sessions] collector has a
     * realistic chance to post a notification or start ringing, since both subscribe to the same
     * hot [sessions] flow and this runs synchronously in the same event-processing coroutine.
     * Reuses [reject]/[answer] rather than calling the gateway directly so blocked/auto-answered
     * calls go through the same guarded state transitions and history recording as a manual
     * decline/accept.
     *
     * The app's call UI supports at most one foreground call plus one waiting/held call (the same
     * shape attended transfer already uses); a third concurrent call has nowhere to go, so it's
     * rejected as busy before preferences are even considered.
     */
    private suspend fun applyIncomingPreferences(id: CallId, accountId: SipAccountId) {
        val concurrentCalls = sessions.value.count { it.id != id && !it.state.isTerminal() }
        if (concurrentCalls >= MAX_CONCURRENT_CALLS) {
            reject(id)
            return
        }
        val prefs = preferences?.observe(accountId)?.first() ?: return
        val caller = sessions.value.firstOrNull { it.id == id }?.remoteUri?.let { SIP_USER.find(it)?.groupValues?.get(1) }
        when {
            !prefs.allowIncoming || prefs.doNotDisturb -> reject(id)
            // Call Waiting off: a second call gets busy, unless it's someone let through (rejoining a conference).
            concurrentCalls > 0 && !prefs.callWaiting && caller !in busyCallers -> reject(id)
            // Only when nothing else is in progress: auto-answering a second call would connect
            // it without ever holding the first, and nothing else in the media pipeline expects
            // two simultaneously-unheld calls.
            prefs.autoAnswer && concurrentCalls == 0 -> answer(id)
        }
    }

    private fun onTransferEvent(event: NativeTransferEvent) {
        val id = CallId(event.callId)
        mutableSessions.update { sessions ->
            sessions.map { session ->
                if (session.id != id) return@map session
                val destination = when (val transfer = session.transfer) {
                    is TransferState.Pending -> transfer.destination
                    is TransferState.Succeeded -> transfer.destination
                    is TransferState.Failed -> transfer.destination
                    TransferState.Idle -> return@map session
                }
                when {
                    !event.final -> session
                    event.statusCode in 200..299 -> session.copy(
                        transfer = TransferState.Succeeded(destination),
                    )
                    else -> session.copy(
                        state = CallState.Connected,
                        transfer = TransferState.Failed(destination, event.statusCode, event.safeReason),
                    )
                }
            }
        }
    }
}

private fun CallState.isTerminal(): Boolean = this is CallState.Disconnected || this is CallState.Failed

private fun String.toSipUri(domain: String): String = when {
    startsWith("sip:", ignoreCase = true) || startsWith("sips:", ignoreCase = true) -> this
    contains('@') -> "sip:$this"
    else -> "sip:$this@$domain"
}

/**
 * The address handed to the SIP engine. A "require SRTP" account only dials a target it can see is
 * reached over TLS (pjsua refuses with PJSIP_ESESSIONINSECURE otherwise, before any INVITE is sent),
 * so a TLS account marks the address transport=tls. The call's own record keeps the plain address.
 */
internal fun String.forTransport(transport: TransportProtocol): String =
    if (transport == TransportProtocol.TLS && !startsWith("sips:", ignoreCase = true) &&
        !contains(";transport=", ignoreCase = true)
    ) {
        "$this;transport=tls"
    } else {
        this
    }

private fun CallSession.toHistoryEntry() = CallHistoryEntry(
    id = CallHistoryId(id.value),
    accountId = accountId,
    remoteUri = remoteUri,
    direction = direction,
    startedAt = createdAt,
    connectedAt = connectedAt,
    endedAt = endedAt,
    endReason = when (val current = state) {
        is CallState.Disconnected -> current.reason
        is CallState.Failed -> if (current.error is VoipError.Media) CallEndReason.MEDIA_FAILURE else CallEndReason.UNKNOWN
        else -> null
    },
)

private fun NativeCallEvent.toCallState(): CallState = when (invState) {
    PJSIP_INV_STATE_CALLING -> CallState.Calling
    PJSIP_INV_STATE_INCOMING -> CallState.Incoming
    PJSIP_INV_STATE_EARLY -> CallState.Ringing
    PJSIP_INV_STATE_CONNECTING -> CallState.Connecting
    PJSIP_INV_STATE_CONFIRMED -> CallState.Connected
    PJSIP_INV_STATE_DISCONNECTED -> disconnectedState(lastStatusCode)
    else -> CallState.Failed(VoipError.Native("Unknown call state"))
}

private fun disconnectedState(statusCode: Int): CallState = when (statusCode) {
    486, 600 -> CallState.Disconnected(CallEndReason.BUSY)
    603 -> CallState.Disconnected(CallEndReason.DECLINED)
    487 -> CallState.Disconnected(CallEndReason.CANCELLED)
    408 -> CallState.Disconnected(CallEndReason.TIMEOUT)
    in 200..299 -> CallState.Disconnected(CallEndReason.REMOTE_HANGUP)
    0 -> CallState.Disconnected(CallEndReason.NETWORK_FAILURE)
    // 488 Not Acceptable Here / 606 Not Acceptable: the peer refused the SDP offer, e.g. a PBX
    // without SRTP support when SRTP is required, or no common codec.
    488, 606 -> CallState.Failed(VoipError.Media("Media offer not accepted"))
    else -> CallState.Failed(VoipError.SipResponse(statusCode, "Call failed"))
}

// Mirrors org.pjsip.pjsua2.pjsip_inv_state, kept dependency-free here since this module has no
// PJSIP binding on its classpath.
private const val PJSIP_INV_STATE_NULL = 0
private const val PJSIP_INV_STATE_CALLING = PJSIP_INV_STATE_NULL + 1
private const val PJSIP_INV_STATE_INCOMING = PJSIP_INV_STATE_CALLING + 1
private const val PJSIP_INV_STATE_EARLY = PJSIP_INV_STATE_INCOMING + 1
private const val PJSIP_INV_STATE_CONNECTING = PJSIP_INV_STATE_EARLY + 1
private const val PJSIP_INV_STATE_CONFIRMED = PJSIP_INV_STATE_CONNECTING + 1
private const val PJSIP_INV_STATE_DISCONNECTED = PJSIP_INV_STATE_CONFIRMED + 1
private const val DTMF_DIGITS = "0123456789*#"

/** One foreground call plus one waiting/held call - see [CallCoordinator.applyIncomingPreferences]. */
private const val MAX_CONCURRENT_CALLS = 2
private val SIP_USER = Regex("sips?:([^@;>]+)@")
