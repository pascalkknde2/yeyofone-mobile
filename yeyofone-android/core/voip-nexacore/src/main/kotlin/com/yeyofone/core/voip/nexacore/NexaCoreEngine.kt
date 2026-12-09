package com.yeyofone.core.voip.nexacore

import com.yeyofone.core.model.CallDirection
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.model.VoipError
import com.yeyofone.core.voip.CallDialog
import com.yeyofone.core.voip.EngineState
import com.yeyofone.core.voip.HandoffMessage
import com.yeyofone.core.voip.NativeCallEvent
import com.yeyofone.core.voip.NativeMediaEvent
import com.yeyofone.core.voip.NativeRegistrationEvent
import com.yeyofone.core.voip.NativeTransferEvent
import com.yeyofone.core.voip.SipCallGateway
import com.yeyofone.core.voip.SipEngine
import com.yeyofone.core.voip.SipHandoffGateway
import com.yeyofone.core.voip.SipRegistrationGateway
import com.yeyofone.core.voip.VoipException
import java.io.Closeable
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Tunables with production defaults; tests shorten them. */
data class NexaCoreOptions(
    val accountInputs: NexaCoreAccountInputs = NexaCoreAccountInputs(),
    val pollIntervalMilliseconds: Long = 20,
    /** Upper bound for one engine operation (admission or completion); not a SIP timer. */
    val operationTimeoutMilliseconds: Long = 5_000,
    /** A SIP MESSAGE completes when its exchange ends, up to 32 s on the wire. */
    val messageTimeoutMilliseconds: Long = 35_000,
    val closeTimeoutMilliseconds: Int = 5_000,
    val enableRecovery: Boolean = true,
    /**
     * The device's connectivity (`true` online), fed to the engine's recovery policy while it runs; null leaves the engine without network
     * reports. Only a change of this value is a report, so a handover that never goes offline is invisible here.
     */
    val networkOnline: Flow<Boolean>? = null,
)

/**
 * YeyoFone's backend on NexaCore: one engine owner, one event drain, one app-ID registry.
 *
 * Threading: every [NexaCorePort] call and every piece of mutable state here runs on [dispatcher], a single
 * thread. Waits are short slices with a yield between them, so a pending command never starves the event
 * drain (the engine's own waits hold its monitor). Events are hints and snapshots are authority: a revision
 * gap, an overflow or a `RESYNC_REQUIRED` status triggers a snapshot reconcile, which publishes only what
 * differs from what the app has already been told, and each call's terminal event is published once.
 *
 * Registration renewal belongs to NexaCore ([ownsRegistrationRenewal]); nothing here schedules a refresh.
 * Logging: this class logs nothing, and no message it throws carries credentials, SIP URIs or peer text.
 */
class NexaCoreEngine internal constructor(
    private val portFactory: () -> NexaCorePort,
    private val dispatcher: CoroutineDispatcher,
    private val dispatcherOwner: Closeable? = null,
    private val options: NexaCoreOptions = NexaCoreOptions(),
    private val nowMilliseconds: () -> Long = { System.nanoTime() / 1_000_000 },
) : SipEngine, SipRegistrationGateway, SipCallGateway, SipHandoffGateway, Closeable {

    private val lifecycleMutex = Mutex()
    private val mutableState = MutableStateFlow<EngineState>(EngineState.Uninitialized)
    override val state: StateFlow<EngineState> = mutableState.asStateFlow()

    private val mutableRegistration = MutableSharedFlow<NativeRegistrationEvent>(extraBufferCapacity = EVENT_BUFFER)
    override val events: SharedFlow<NativeRegistrationEvent> = mutableRegistration.asSharedFlow()
    override val ownsRegistrationRenewal: Boolean get() = true
    private val mutableCalls = MutableSharedFlow<NativeCallEvent>(extraBufferCapacity = EVENT_BUFFER)
    override val callEvents: SharedFlow<NativeCallEvent> = mutableCalls.asSharedFlow()
    private val mutableMedia = MutableSharedFlow<NativeMediaEvent>(extraBufferCapacity = EVENT_BUFFER)
    override val mediaEvents: SharedFlow<NativeMediaEvent> = mutableMedia.asSharedFlow()
    private val mutableTransfers = MutableSharedFlow<NativeTransferEvent>(extraBufferCapacity = EVENT_BUFFER)
    override val transferEvents: SharedFlow<NativeTransferEvent> = mutableTransfers.asSharedFlow()
    private val mutableHandoff = MutableSharedFlow<HandoffMessage>(extraBufferCapacity = EVENT_BUFFER)
    override val handoffMessages: SharedFlow<HandoffMessage> = mutableHandoff.asSharedFlow()

    // ---- State below is touched only on [dispatcher]. ----
    private val scope = CoroutineScope(dispatcher + SupervisorJob())
    private var port: NexaCorePort? = null
    private var undestroyedPort: NexaCorePort? = null
    private var drainJob: Job? = null
    private var networkJob: Job? = null
    private val accountsByApp = HashMap<SipAccountId, AccountRecord>()
    private val accountsByNative = HashMap<NcAccountRef, AccountRecord>()
    private val callsByApp = HashMap<String, CallRecord>()
    private val callsByNative = HashMap<NcCallRef, CallRecord>()
    private val parkedCalls = LinkedHashSet<NcCallRef>()
    private var pendingOutgoing = 0
    private var lastRevision = 0L
    private var needsResync = false

    /** Counters for diagnostics and tests; numbers only. */
    @Volatile var droppedSubscriberEvents = 0L; private set
    @Volatile var resyncCount = 0L; private set
    @Volatile var unclassifiedCalls = 0L; private set

    private class AccountRecord(val appId: SipAccountId, var native: NcAccountRef) {
        var username = ""
        var domain = ""
        var fingerprint: String? = null
        var lastKey: String? = null
        var requireSecureMedia = false
    }

    private class CallRecord(
        val appId: String,
        val native: NcCallRef,
        val account: AccountRecord,
        val direction: CallDirection,
        val remoteUri: String,
        val relayCallId: String?,
    ) {
        var inv = -1
        var muted = false
        var held = false
        var terminal = false
        var secureBreach = false
        var lastTransferKey: String? = null
    }

    // ===================== lifecycle (SipEngine) =====================

    override suspend fun start() { lifecycleMutex.withLock {
        if (state.value == EngineState.Running || state.value == EngineState.Initializing) return@withLock
        mutableState.value = EngineState.Initializing
        try {
            withContext(dispatcher) {
                undestroyedPort?.let { it.close(options.closeTimeoutMilliseconds); undestroyedPort = null }
                val created = portFactory()
                port = created
                try {
                    if (options.enableRecovery) runCatching { created.configureRecovery(true) }
                    created.start()
                    resetMaps()
                    reconcile(created.snapshot(), created)
                    startDrain()
                    startNetworkReports(created)
                } catch (failure: Throwable) {
                    destroyPortQuietly()
                    throw failure
                }
            }
            mutableState.value = EngineState.Running
        } catch (cancellation: CancellationException) {
            withContext(NonCancellable + dispatcher) { destroyPortQuietly() }
            mutableState.value = EngineState.Stopped
            throw cancellation
        } catch (_: LinkageError) {
            // No NexaCore library for this device's ABI (UnsatisfiedLinkError) or a failed static init.
            mutableState.value = EngineState.Failed(VoipError.Native(NATIVE_LIBRARY_UNAVAILABLE))
        } catch (_: Exception) {
            mutableState.value = EngineState.Failed(VoipError.Native("NexaCore initialization failed"))
        }
    } }

    override suspend fun stop() { lifecycleMutex.withLock {
        when (state.value) {
            EngineState.Uninitialized, EngineState.Stopped -> return@withLock
            is EngineState.Failed -> if (port == null && undestroyedPort == null) return@withLock
            else -> Unit
        }
        mutableState.value = EngineState.Stopping
        try {
            withContext(dispatcher) { shutdown() }
            mutableState.value = EngineState.Stopped
        } catch (_: Exception) {
            // The port keeps ownership; a later stop() or start() retries the close.
            mutableState.value = EngineState.Failed(VoipError.Native("NexaCore shutdown did not finish; retry"))
        }
    } }

    /** Stops the drain first (so nothing polls a closing engine), finishes live calls, then stop and close. */
    private suspend fun shutdown() {
        drainJob?.cancelAndJoin()
        drainJob = null
        networkJob?.cancelAndJoin()
        networkJob = null
        val current = port ?: undestroyedPort
        if (current != null && port != null) {
            finishAllLiveCalls()
            runCatching { current.stop() }
        }
        if (current != null) {
            try {
                current.close(options.closeTimeoutMilliseconds)
            } catch (failure: Exception) {
                undestroyedPort = current
                port = null
                throw failure
            }
        }
        port = null
        undestroyedPort = null
        resetMaps()
    }

    private fun destroyPortQuietly() {
        drainJob?.cancel()
        drainJob = null
        networkJob?.cancel()
        networkJob = null
        val current = port ?: return
        runCatching { current.stop() }
        try {
            current.close(options.closeTimeoutMilliseconds)
            port = null
        } catch (_: Exception) {
            undestroyedPort = current
            port = null
        }
    }

    override fun close() {
        scope.coroutineContext[Job]?.cancel()
        dispatcherOwner?.close()
    }

    private fun resetMaps() {
        accountsByApp.clear(); accountsByNative.clear(); callsByApp.clear(); callsByNative.clear()
        parkedCalls.clear(); pendingOutgoing = 0; lastRevision = 0; needsResync = false
    }

    // ===================== registration (SipRegistrationGateway) =====================

    override suspend fun createOrUpdate(account: SipAccount, password: CharArray) {
        requireRunning()
        onEngine {
            val engine = checkNotNull(port)
            val configuration = NexaCoreAccountMapper.map(account, password, engine.capabilities, options.accountInputs)
            val fingerprint = fingerprint(configuration)
            var record = accountsByApp[account.id]
            if (record != null && record.fingerprint == fingerprint) {
                // Idempotent update: nothing changed (setRegistration re-announces a registered account).
                return@onEngine
            }
            if (record == null) {
                val added = awaitOperation(engine.addAccount(), NcOperationKind.ACCOUNT)
                val native = added.account ?: throw VoipException(VoipError.Native("NexaCore returned no account"))
                record = AccountRecord(account.id, native)
                accountsByApp[account.id] = record
                accountsByNative[native] = record
            }
            val result = try {
                awaitOperation(engine.configureAccount(record.native, configuration), NcOperationKind.ACCOUNT)
            } catch (invalid: IllegalArgumentException) {
                throw VoipException(VoipError.InvalidConfiguration("NexaCore rejected the account settings"))
            }
            record.fingerprint = null
            requireOk(result.status, secure = configuration.transport == NcTransport.TLS || configuration.srtpRequired)
            record.fingerprint = fingerprint
            record.username = account.username
            record.domain = account.server.domain
            record.requireSecureMedia = configuration.srtpRequired
        }
    }

    override suspend fun setRegistration(accountId: SipAccountId, renew: Boolean) {
        onEngine {
            val engine = checkNotNull(port)
            val record = accountsByApp[accountId] ?: throw staleHandle()
            if (renew) {
                val snapshot = engine.accountSnapshot(record.native)
                when (snapshot.state) {
                    NcRegistrationState.REGISTERING, NcRegistrationState.REFRESHING, NcRegistrationState.UNREGISTERING -> return@onEngine
                    NcRegistrationState.REGISTERED -> { publishRegistration(record, force = true); return@onEngine }
                    else -> Unit
                }
                requireOk(awaitOperation(engine.registerAccount(record.native), NcOperationKind.PLAIN).status)
            } else {
                val status = awaitOperation(engine.unregisterAccount(record.native), NcOperationKind.PLAIN).status
                // Already idle: nothing to unregister.
                if (status != NcStatus.INVALID_STATE) requireOk(status)
            }
        }
    }

    override suspend fun remove(accountId: SipAccountId) {
        onEngine {
            val engine = port ?: return@onEngine
            val record = accountsByApp[accountId] ?: return@onEngine
            // Policy: removing an account ends its live calls and unregisters it first.
            callsByApp.values.filter { it.account === record && !it.terminal }.forEach { call ->
                runCatching { awaitOperation(engine.callCommand(call.native, NcCallCommand.HANGUP), NcOperationKind.PLAIN) }
                publishTerminal(call, CallEnd(com.yeyofone.core.model.CallEndReason.LOCAL_HANGUP, null), sip = null)
            }
            runCatching { awaitOperation(engine.unregisterAccount(record.native), NcOperationKind.PLAIN) }
            val status = awaitOperation(engine.removeAccount(record.native), NcOperationKind.PLAIN).status
            if (status != NcStatus.NOT_FOUND) requireOk(status)
            accountsByApp.remove(accountId)
            accountsByNative.remove(record.native)
        }
    }

    /** Publishes only a registered or failed state, and only when it differs from what was last published (or when [force]). */
    private fun publishRegistration(record: AccountRecord, force: Boolean = false, known: NcAccountSnapshot? = null) {
        val engine = port ?: return
        val snapshot = known ?: try {
            engine.accountSnapshot(record.native)
        } catch (failure: NexaCoreStatusException) {
            if (failure.status == NcStatus.NOT_FOUND) return else throw failure
        }
        val info = runCatching { engine.registrationInfo(record.native) }.getOrNull()
        val key = "${snapshot.state}|${snapshot.failure}|${info?.tlsFailure}|${info?.statusCode}|${info?.grantedExpirySeconds}"
        val changed = key != record.lastKey
        record.lastKey = key
        if (!changed && !force) return
        when (snapshot.state) {
            NcRegistrationState.REGISTERED ->
                emit(mutableRegistration, NativeRegistrationEvent(record.appId, info?.statusCode, null, (info?.grantedExpirySeconds ?: 0).toLong()))
            NcRegistrationState.FAILED, NcRegistrationState.RETRY_WAIT ->
                emit(
                    mutableRegistration,
                    NativeRegistrationEvent(
                        record.appId,
                        info?.statusCode,
                        NexaCoreStateTranslator.registrationFailureReason(snapshot.failure, info?.tlsFailure ?: NcTlsFailure.NONE),
                        0,
                    ),
                )
            NcRegistrationState.IDLE, NcRegistrationState.REGISTERING, NcRegistrationState.REFRESHING,
            NcRegistrationState.UNREGISTERING, NcRegistrationState.UNKNOWN -> Unit
        }
    }

    // ===================== calls (SipCallGateway) =====================

    override suspend fun makeCall(accountId: SipAccountId, destination: String): String = placeCall(accountId, destination, replaces = "")

    private suspend fun placeCall(accountId: SipAccountId, destination: String, replaces: String): String {
        requireRunning()
        return onEngine {
            val engine = checkNotNull(port)
            val account = accountsByApp[accountId] ?: throw staleHandle()
            pendingOutgoing++
            val record: CallRecord
            try {
                val started = try {
                    engine.startCall(account.native, destination, replaces)
                } catch (invalid: IllegalArgumentException) {
                    throw VoipException(VoipError.InvalidConfiguration("The call target is not valid"))
                }
                val result = awaitOperation(started, NcOperationKind.CALL)
                requireOk(result.status)
                val native = result.call ?: throw VoipException(VoipError.Native("NexaCore returned no call"))
                // The app ID exists before any event for the call is processed.
                record = callsByNative[native] ?: CallRecord(
                    UUID.randomUUID().toString(), native, account, CallDirection.OUTGOING, destination, null,
                ).also { callsByApp[it.appId] = it; callsByNative[native] = it }
            } finally {
                pendingOutgoing--
            }
            reprocessParked()
            refreshCall(record)
            record.appId
        }
    }

    override suspend fun answer(callId: String) = command(callId, NcCallCommand.ANSWER)

    override suspend fun hangup(callId: String) {
        onEngine {
            val engine = checkNotNull(port)
            // A hangup for a call that is already gone is a no-op, as in the PJSIP backend: a late "end call" is harmless.
            val record = callsByApp[callId] ?: return@onEngine
            val status = awaitOperation(engine.callCommand(record.native, NcCallCommand.HANGUP), NcOperationKind.PLAIN).status
            // The call ended while the command was queued: the terminal event is on its way.
            if (status != NcStatus.INVALID_STATE && status != NcStatus.NOT_FOUND) requireOk(status)
            refreshCall(record)
        }
    }

    override suspend fun sendDtmf(callId: String, digit: Char) {
        require(digit in DTMF_DIGITS) { "Unsupported DTMF digit" }
        command(callId, NcCallCommand.DTMF, digit.toString())
    }

    override suspend fun setMuted(callId: String, muted: Boolean) = command(callId, if (muted) NcCallCommand.MUTE else NcCallCommand.UNMUTE)

    /** A refused hold is an error and changes nothing; the held state the app shows comes only from the effective call flags. */
    override suspend fun setHeld(callId: String, held: Boolean) = command(callId, if (held) NcCallCommand.HOLD else NcCallCommand.RESUME)

    private suspend fun command(callId: String, command: NcCallCommand, payload: String = "") {
        requireRunning()
        onEngine {
            val engine = checkNotNull(port)
            val record = callsByApp[callId] ?: throw staleHandle()
            requireOk(awaitOperation(engine.callCommand(record.native, command, payload), NcOperationKind.PLAIN).status)
            refreshCall(record)
        }
    }

    override suspend fun transfer(callId: String, destination: String) {
        requireRunning()
        onEngine {
            val engine = checkNotNull(port)
            if (!engine.capabilities.callTransfer) throw VoipException(VoipError.Native("Call transfer is not supported by this NexaCore build"))
            val record = callsByApp[callId] ?: throw staleHandle()
            val operation = try {
                engine.transferBlind(record.native, destination)
            } catch (invalid: IllegalArgumentException) {
                throw VoipException(VoipError.InvalidConfiguration("The transfer target is not valid"))
            }
            requireOk(awaitOperation(operation, NcOperationKind.PLAIN).status)
        }
    }

    override suspend fun attendedTransfer(callId: String, destinationCallId: String) {
        requireRunning()
        onEngine {
            val engine = checkNotNull(port)
            if (!engine.capabilities.callTransfer || !engine.capabilities.concurrentCalls) {
                throw VoipException(VoipError.Native("Attended transfer is not supported by this NexaCore build"))
            }
            val held = callsByApp[callId] ?: throw staleHandle()
            val consultation = callsByApp[destinationCallId] ?: throw staleHandle()
            requireOk(awaitOperation(engine.transferAttended(held.native, consultation.native), NcOperationKind.PLAIN).status)
        }
    }

    // ===================== handoff (SipHandoffGateway) =====================

    override suspend fun sendHandoff(accountId: SipAccountId, body: String) {
        requireRunning()
        val bytes = body.toByteArray(Charsets.UTF_8)
        try {
            require(bytes.isNotEmpty() && bytes.size <= HANDOFF_MAX_BYTES) { "Handoff message too large" }
            onEngine {
                val engine = checkNotNull(port)
                requireHandoff(engine)
                val account = accountsByApp[accountId] ?: throw staleHandle()
                // The account's own address: the PBX delivers it to every registered device.
                val target = "sip:${account.username}@${account.domain}"
                val operation = engine.sendJsonMessage(account.native, target, bytes.copyOf())
                requireOk(awaitOperation(operation, NcOperationKind.PLAIN, options.messageTimeoutMilliseconds).status)
            }
        } finally {
            bytes.fill(0)
        }
    }

    override suspend fun callDialog(callId: String): CallDialog? {
        if (state.value != EngineState.Running) return null
        return onEngine {
            val engine = checkNotNull(port)
            if (!engine.capabilities.callHandoff) return@onEngine null
            val record = callsByApp[callId] ?: return@onEngine null
            val dialog = try {
                engine.callDialog(record.native)
            } catch (failure: NexaCoreStatusException) {
                // Not established yet, already over, or unsupported: there is no dialog to offer.
                if (failure.status in setOf(NcStatus.INVALID_STATE, NcStatus.NOT_FOUND, NcStatus.UNSUPPORTED)) return@onEngine null
                throw failure
            }
            CallDialog(dialog.callId, dialog.localTag, dialog.remoteTag, remoteUser(record.remoteUri))
        }
    }

    override suspend fun makeReplacingCall(accountId: SipAccountId, destination: String, replaces: CallDialog): String {
        requireRunning()
        require(
            isSipToken(replaces.callId, 128, callId = true) && isSipToken(replaces.localTag, 64) && isSipToken(replaces.remoteTag, 64),
        ) { "Invalid dialog to replace" }
        onEngine { requireHandoff(checkNotNull(port)) }
        // to-tag is the far party's tag in the other device's dialog, from-tag that device's own tag.
        return placeCall(accountId, destination, "${replaces.callId};to-tag=${replaces.remoteTag};from-tag=${replaces.localTag}")
    }

    /**
     * Opens the engine's handoff window for a connected call (ADR 0042) so that a far-party BYE inside it is reported as
     * "ended elsewhere". The current YeyoFone handoff protocol has no message that announces a takeover in advance, so
     * nothing calls this yet; it exists for the protocol step that adds one.
     */
    suspend fun expectHandoff(callId: String, windowMilliseconds: Int = 0) {
        requireRunning()
        onEngine {
            val engine = checkNotNull(port)
            requireHandoff(engine)
            val record = callsByApp[callId] ?: throw staleHandle()
            requireOk(awaitOperation(engine.expectHandoff(record.native, windowMilliseconds), NcOperationKind.PLAIN).status)
        }
    }

    private fun requireHandoff(engine: NexaCorePort) {
        if (!engine.capabilities.callHandoff) throw VoipException(VoipError.Native("Call handoff is not supported by this NexaCore build"))
    }

    // ===================== event drain =====================

    private fun startDrain() {
        drainJob = scope.launch {
            while (isActive) {
                var handled = 0
                try {
                    while (handled < MAX_EVENTS_PER_TICK) {
                        val event = pollOne() ?: break
                        handled++
                        handle(event)
                    }
                    if (needsResync) { needsResync = false; resync() }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (failure: Exception) {
                    // A bad event must not kill the drain: re-read the engine's own view instead.
                    needsResync = true
                    if (failure is IllegalStateException && port == null) return@launch
                }
                delay(if (handled == 0) options.pollIntervalMilliseconds else 1)
            }
        }
    }

    /** Reports connectivity changes to [engine] on the engine thread, so a report never overlaps another call into the port. */
    private fun startNetworkReports(engine: NexaCorePort) {
        val online = options.networkOnline ?: return
        if (!options.enableRecovery) return
        networkJob = scope.launch {
            val tracker = NetworkChangeTracker()
            online.collect { isOnline ->
                val report = tracker.update(isOnline) ?: return@collect
                repeat(NETWORK_SEND_ATTEMPTS) { attempt ->
                    try {
                        engine.observeNetwork(report.generation, report.sequence, report.online)
                        return@collect
                    } catch (failure: NexaCoreStatusException) {
                        when (failure.status) {
                            // Nothing was consumed: the same numbers again, after the engine drained.
                            NcStatus.QUEUE_FULL -> if (attempt + 1 < NETWORK_SEND_ATTEMPTS) delay(NETWORK_RETRY_MILLISECONDS) else return@collect
                            // Replayed, stopping, or an engine without recovery: nothing useful to do.
                            else -> return@collect
                        }
                    }
                }
            }
        }
    }

    private fun pollOne(): NcEvent? {
        val engine = port ?: return null
        val event = try {
            engine.pollEvent()
        } catch (failure: NexaCoreStatusException) {
            if (failure.status == NcStatus.RESYNC_REQUIRED) { needsResync = true; return null }
            throw failure
        } ?: return null
        if (lastRevision != 0L && event.revision != lastRevision + 1) needsResync = true
        lastRevision = event.revision
        return event
    }

    private fun handle(event: NcEvent) {
        when (event.kind) {
            NcEventKind.ACCOUNT_CHANGED -> event.account?.let { accountsByNative[it] }?.let { publishRegistration(it) }
            NcEventKind.CALL_CHANGED, NcEventKind.CALL_ENDED -> event.call?.let { onCallChanged(it, null) }
            NcEventKind.CALL_TRANSFER -> event.call?.let { publishTransfer(it) }
            NcEventKind.MESSAGE_RECEIVED -> event.account?.let { accountsByNative[it] }?.let { drainMessages(it) }
            NcEventKind.ENGINE_STATE, NcEventKind.OPERATION_COMPLETED, NcEventKind.CALL_DTMF, NcEventKind.OTHER -> Unit
        }
    }

    /** Snapshot reconcile: the engine's view is authority; only differences from what the app was told are published. */
    private fun resync() {
        val engine = port ?: return
        resyncCount++
        var snapshot = engine.snapshot()
        reconcile(snapshot, engine)
        try {
            engine.acknowledgeSnapshot(snapshot)
        } catch (stale: NexaCoreStatusException) {
            if (stale.status != NcStatus.STALE_SNAPSHOT) throw stale
            // Something newer arrived meanwhile; read again once and reconcile that.
            snapshot = engine.snapshot()
            reconcile(snapshot, engine)
            runCatching { engine.acknowledgeSnapshot(snapshot) }
        }
        // Events already queued may be older than this snapshot; the next one only re-establishes the revision baseline.
        lastRevision = 0
        needsResync = false
    }

    private fun reconcile(snapshot: NcSnapshot, engine: NexaCorePort) {
        snapshot.accounts.forEach { entry -> accountsByNative[entry.account]?.let { publishRegistration(it, known = entry) } }
        val present = snapshot.calls.map { it.first }.toSet()
        snapshot.calls.forEach { (ref, call) -> onCallChanged(ref, call) }
        // A call the app knows that the engine no longer has ended without us seeing how: report it once as unknown.
        callsByNative.values.filter { !it.terminal && it.native !in present && !pendingStart(it) }.toList().forEach {
            publishTerminal(it, CallEnd(com.yeyofone.core.model.CallEndReason.UNKNOWN, null), sip = null)
        }
        if (snapshot.resyncRequired) needsResync = true
    }

    private fun pendingStart(record: CallRecord): Boolean = pendingOutgoing > 0 && record.inv == -1

    private fun onCallChanged(native: NcCallRef, known: NcCallSnapshot?) {
        val engine = port ?: return
        val snapshot = known ?: try {
            engine.callSnapshot(native)
        } catch (failure: NexaCoreStatusException) {
            if (failure.status != NcStatus.NOT_FOUND) throw failure
            callsByNative[native]?.let { publishTerminal(it, CallEnd(com.yeyofone.core.model.CallEndReason.UNKNOWN, null), sip = null) }
            return
        }
        val record = callsByNative[native] ?: adopt(native, snapshot) ?: return
        publishCall(record, snapshot)
    }

    /** First sight of a call this process did not place: an incoming call, or one found by a resync. Null when it must wait or be ignored. */
    private fun adopt(native: NcCallRef, snapshot: NcCallSnapshot): CallRecord? {
        val engine = checkNotNull(port)
        val account = accountsByNative[snapshot.account] ?: return null
        if (snapshot.state == NcCallState.ENDED) {
            // Never seen alive, so there is nothing to report; just give the slot back.
            releaseSlot(native)
            return null
        }
        val direction = when {
            snapshot.state == NcCallState.INCOMING -> CallDirection.INCOMING
            // An event for our own outgoing call can arrive before its operation returns the native ID.
            pendingOutgoing > 0 -> { parkedCalls += native; return null }
            else -> when (runCatching { engine.callSipResult(native).direction }.getOrDefault(NcDirection.UNKNOWN)) {
                NcDirection.INCOMING -> CallDirection.INCOMING
                NcDirection.OUTGOING -> CallDirection.OUTGOING
                NcDirection.UNKNOWN -> { unclassifiedCalls++; return null }
            }
        }
        val relay = if (direction == CallDirection.INCOMING) {
            runCatching { engine.callHeader(native, RELAY_CALL_ID_HEADER) }.getOrNull()?.takeIf { RELAY_ID.matches(it) }
        } else null
        return CallRecord(UUID.randomUUID().toString(), native, account, direction, snapshot.remoteParty, relay)
            .also { callsByApp[it.appId] = it; callsByNative[native] = it }
    }

    private fun reprocessParked() {
        if (parkedCalls.isEmpty()) return
        val parked = parkedCalls.toList()
        parkedCalls.clear()
        parked.forEach { onCallChanged(it, null) }
    }

    private fun refreshCall(record: CallRecord) {
        if (record.terminal) return
        runCatching { onCallChanged(record.native, null) }
    }

    private fun publishCall(record: CallRecord, snapshot: NcCallSnapshot) {
        if (record.terminal) return
        val engine = checkNotNull(port)
        // Fail closed: an account that requires SRTP never keeps a connected call that is not secure.
        if (record.account.requireSecureMedia && snapshot.state == NcCallState.CONNECTED && !snapshot.secure) {
            if (!record.secureBreach) {
                record.secureBreach = true
                scope.launch { runCatching { awaitOperation(engine.callCommand(record.native, NcCallCommand.HANGUP), NcOperationKind.PLAIN) } }
            }
            return
        }
        val inv = NexaCoreStateTranslator.invState(snapshot.state) ?: return
        if (inv == AppInvState.DISCONNECTED) {
            val sip = runCatching { engine.callSipResult(record.native) }.getOrNull()
            val failure = if (snapshot.outcome == NcCallOutcome.FAILED) {
                runCatching { engine.callFailure(record.native) }.getOrDefault(NcCallFailure.UNKNOWN)
            } else NcCallFailure.NONE
            val end = if (record.secureBreach) CallEnd(null, VoipError.Media("Secure media was not established"))
            else NexaCoreStateTranslator.callEnd(snapshot.outcome, failure, sip?.statusCode)
            publishTerminal(record, end, sip)
            return
        }
        if (inv != record.inv) {
            record.inv = inv
            emit(mutableCalls, callEvent(record, inv, sip = null, end = null))
        }
        if (snapshot.muted != record.muted || snapshot.locallyHeld != record.held) {
            record.muted = snapshot.muted
            record.held = snapshot.locallyHeld
            emit(mutableMedia, NativeMediaEvent(record.appId, record.muted, record.held))
        }
    }

    /** Publishes the call's one terminal event, then forgets the call and gives its slot back. */
    private fun publishTerminal(record: CallRecord, end: CallEnd, sip: NcSipResult?) {
        if (record.terminal) return
        record.terminal = true
        record.inv = AppInvState.DISCONNECTED
        emit(mutableCalls, callEvent(record, AppInvState.DISCONNECTED, sip, end))
        callsByApp.remove(record.appId)
        callsByNative.remove(record.native)
        releaseSlot(record.native)
    }

    private fun callEvent(record: CallRecord, inv: Int, sip: NcSipResult?, end: CallEnd?) = NativeCallEvent(
        callId = record.appId,
        accountId = record.account.appId,
        remoteUri = record.remoteUri,
        direction = record.direction,
        invState = inv,
        // The peer's real answer, or 0 for "none seen": never a code derived from the outcome.
        lastStatusCode = sip?.statusCode ?: 0,
        lastReason = sip?.reason?.replace(CONTROL, " ")?.take(120),
        relayCallId = record.relayCallId,
        endedElsewhere = end?.elsewhere ?: false,
        endReason = end?.reason,
        endError = end?.error,
    )

    private fun releaseSlot(native: NcCallRef) {
        val engine = port ?: return
        scope.launch { runCatching { awaitOperation(engine.callCommand(native, NcCallCommand.RELEASE), NcOperationKind.PLAIN) } }
    }

    private fun publishTransfer(native: NcCallRef) {
        val engine = port ?: return
        val record = callsByNative[native] ?: return
        val transfer = engine.callTransfer(native)
        val key = "${transfer.state}|${transfer.sipStatus}|${transfer.lastProgress}"
        if (key == record.lastTransferKey) return
        record.lastTransferKey = key
        NexaCoreStateTranslator.transferEvent(record.appId, transfer)?.let { emit(mutableTransfers, it) }
    }

    private fun drainMessages(record: AccountRecord) {
        val engine = port ?: return
        var read = 0
        while (read++ < NC_MESSAGE_QUEUE_CAPACITY) {
            val message = engine.readMessage(record.native) ?: return
            try {
                val sender = SIP_USER.find(message.from)
                // Same policy as the PJSIP backend: only this account's own address, and only JSON within the size bound.
                if (message.isJson && message.body.isNotEmpty() && message.body.size <= HANDOFF_MAX_BYTES &&
                    sender != null && sender.groupValues[1].equals(record.username, true) && sender.groupValues[2].equals(record.domain, true)
                ) {
                    emit(mutableHandoff, HandoffMessage(record.appId, String(message.body, Charsets.UTF_8)))
                }
            } finally {
                message.wipe()
            }
        }
    }

    // ===================== helpers =====================

    private suspend fun <T> onEngine(block: suspend () -> T): T = withContext(dispatcher) {
        try {
            block()
        } catch (status: NexaCoreStatusException) {
            throw VoipException(statusToError(status.status))
        }
    }

    /** Waits for an operation in short slices so the drain keeps running; bounded; the operation is always released. */
    private suspend fun awaitOperation(
        operation: NcOperationRef,
        kind: NcOperationKind,
        timeoutMilliseconds: Long = options.operationTimeoutMilliseconds,
    ): NcOperationResult {
        val engine = checkNotNull(port)
        val deadline = nowMilliseconds() + timeoutMilliseconds
        try {
            while (true) {
                val remaining = deadline - nowMilliseconds()
                if (remaining <= 0) {
                    // An operation wait that ran out is not a SIP timeout and does not prove the request did not happen.
                    runCatching { engine.cancelOperation(operation) }
                    runCatching { engine.releaseOperation(operation) }
                    throw VoipException(VoipError.Native("NexaCore operation timed out"))
                }
                val result = engine.awaitOperation(operation, kind, minOf(remaining, WAIT_SLICE_MILLISECONDS).toInt())
                if (result.completed) {
                    runCatching { engine.releaseOperation(operation) }
                    return result
                }
                delay(1)
            }
        } catch (cancellation: CancellationException) {
            // Cancelling the wait cancels the request; it is not a hangup.
            withContext(NonCancellable) {
                runCatching { engine.cancelOperation(operation) }
                runCatching { engine.releaseOperation(operation) }
            }
            throw cancellation
        }
    }

    private fun requireOk(status: Int, secure: Boolean = false) {
        if (status == NcStatus.OK) return
        if (secure && (status == NcStatus.UNSUPPORTED || status == NcStatus.INVALID_ARGUMENT)) {
            // The engine refused a secure profile. There is no retry on a weaker one.
            throw VoipException(VoipError.Tls("The secure profile was refused by NexaCore"))
        }
        throw VoipException(statusToError(status))
    }

    private fun statusToError(status: Int): VoipError = when (status) {
        NcStatus.QUEUE_FULL, NcStatus.EXHAUSTED -> VoipError.Native("NexaCore is busy (queue full), try again")
        NcStatus.UNSUPPORTED -> VoipError.Native("Not supported by this NexaCore build")
        NcStatus.INVALID_ARGUMENT -> VoipError.InvalidConfiguration("NexaCore rejected the request")
        NcStatus.NOT_FOUND -> VoipError.Native("Unknown or stale handle")
        NcStatus.INVALID_STATE -> VoipError.Native("NexaCore cannot do that in the current state")
        NcStatus.TIMEOUT -> VoipError.Native("NexaCore operation timed out")
        else -> VoipError.Native("NexaCore operation failed (${NcStatus.describe(status)})")
    }

    private fun staleHandle() = VoipException(VoipError.Native("Unknown or stale handle"))

    private fun requireRunning() {
        if (state.value != EngineState.Running) throw VoipException(VoipError.Native("NexaCore engine is not running"))
    }

    private fun <T> emit(flow: MutableSharedFlow<T>, value: T) {
        if (!flow.tryEmit(value)) {
            // A subscriber is too slow: the next snapshot reconcile re-publishes what it missed.
            droppedSubscriberEvents++
            needsResync = true
            resetPublishedKeys()
        }
    }

    private fun resetPublishedKeys() {
        accountsByApp.values.forEach { it.lastKey = null }
        callsByApp.values.forEach { if (!it.terminal) { it.inv = -1; it.muted = false; it.held = false } }
    }

    private suspend fun finishAllLiveCalls() {
        callsByApp.values.filter { !it.terminal }.toList().forEach {
            publishTerminal(it, CallEnd(com.yeyofone.core.model.CallEndReason.LOCAL_HANGUP, null), sip = null)
        }
    }

    private fun fingerprint(configuration: NcAccountConfiguration): String {
        val digest = MessageDigest.getInstance("SHA-256")
        with(configuration) {
            listOf(
                domain, username, password, authUsername, registrarHost, registrarPort.toString(), userAgent, stunServer, iceMode.toString(),
                registerExpirySeconds.toString(), transport.name, turnServer, turnUsername, turnPassword, tlsTrustAnchorsPem, tlsServerName,
                srtpRequired.toString(),
            ).forEach { digest.update(it.toByteArray(Charsets.UTF_8)); digest.update(0) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun remoteUser(uri: String): String =
        SIP_USER.find(uri)?.groupValues?.get(1)?.takeIf { isHandoffParty(it) }.orEmpty()

    companion object {
        /** [VoipError.Native] message when no NexaCore library is bundled for this device's ABI. */
        private const val NETWORK_SEND_ATTEMPTS = 4
        private const val NETWORK_RETRY_MILLISECONDS = 200L
        const val NATIVE_LIBRARY_UNAVAILABLE = "NexaCore native library is unavailable for this device"

        /** Creates the engine on its own single thread. [portFactory] builds the production [NexaCorePort] over `com.nexacore.Engine`. */
        fun create(options: NexaCoreOptions = NexaCoreOptions(), portFactory: () -> NexaCorePort): NexaCoreEngine {
            val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "yeyofone-nexacore").apply { isDaemon = true } }
            val dispatcher = executor.asCoroutineDispatcher()
            return NexaCoreEngine(portFactory, dispatcher, dispatcher, options)
        }

        private const val EVENT_BUFFER = 64
        private const val MAX_EVENTS_PER_TICK = 64
        private const val WAIT_SLICE_MILLISECONDS = 20L
        private const val HANDOFF_MAX_BYTES = 1024
        private const val NC_MESSAGE_QUEUE_CAPACITY = 16
        private const val DTMF_DIGITS = "0123456789*#"
        private const val RELAY_CALL_ID_HEADER = "X-Yeyo-Call-ID"
        private val RELAY_ID = Regex("^[A-Za-z0-9_.@+-]{1,128}$")
        private val SIP_USER = Regex("sips?:([^@;>\\s]+)@([^;>:\\s]+)", RegexOption.IGNORE_CASE)
        private val CONTROL = Regex("[\\r\\n]")

        internal fun isSipToken(value: String, max: Int, callId: Boolean = false): Boolean =
            value.isNotEmpty() && value.length <= max && value.all {
                it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it in "-.!%*_+`'~" || (callId && it in "@:/")
            }

        internal fun isHandoffParty(value: String): Boolean =
            value.isNotEmpty() && value.length <= 64 && value.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it in "+*#._-" }
    }
}
