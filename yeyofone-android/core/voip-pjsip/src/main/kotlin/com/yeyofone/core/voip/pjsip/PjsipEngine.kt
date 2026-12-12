package com.yeyofone.core.voip.pjsip

import com.yeyofone.core.model.VoipError
import com.yeyofone.core.voip.EngineState
import com.yeyofone.core.voip.CallDialog
import com.yeyofone.core.voip.HandoffMessage
import com.yeyofone.core.voip.CallQuality
import com.yeyofone.core.voip.IncomingText
import com.yeyofone.core.voip.PeerMessage
import com.yeyofone.core.voip.SipTextGateway
import com.yeyofone.core.voip.TextDelivery
import com.yeyofone.core.voip.TextReceipt
import com.yeyofone.core.voip.SipPeerMessageGateway
import com.yeyofone.core.voip.SipEngine
import com.yeyofone.core.voip.SipHandoffGateway
import com.yeyofone.core.voip.SipCallGateway
import com.yeyofone.core.voip.SipRegistrationGateway
import com.yeyofone.core.voip.NativeCallEvent
import com.yeyofone.core.voip.NativeMediaEvent
import com.yeyofone.core.voip.NativeRegistrationEvent
import com.yeyofone.core.voip.NativeTransferEvent
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipAccountId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.concurrent.Executors

class PjsipEngine internal constructor(
    private val backend: EndpointBackend,
    private val configuration: PjsipEngineConfiguration,
    private val dispatcher: CoroutineDispatcher,
    private val dispatcherOwner: Closeable? = null,
) : SipEngine, SipRegistrationGateway, SipCallGateway, SipHandoffGateway, SipPeerMessageGateway, SipTextGateway, Closeable {
    private val lifecycleMutex = Mutex()
    private val mutableState = MutableStateFlow<EngineState>(EngineState.Uninitialized)

    override val state: StateFlow<EngineState> = mutableState.asStateFlow()
    private val mutableEvents = MutableSharedFlow<NativeRegistrationEvent>(extraBufferCapacity = 32)
    override val events: SharedFlow<NativeRegistrationEvent> = mutableEvents.asSharedFlow()
    private val mutableCallEvents = MutableSharedFlow<NativeCallEvent>(extraBufferCapacity = 32)
    override val callEvents: SharedFlow<NativeCallEvent> = mutableCallEvents.asSharedFlow()
    private val mutableMediaEvents = MutableSharedFlow<NativeMediaEvent>(extraBufferCapacity = 32)
    override val mediaEvents: SharedFlow<NativeMediaEvent> = mutableMediaEvents.asSharedFlow()
    private val mutableTransferEvents = MutableSharedFlow<NativeTransferEvent>(extraBufferCapacity = 32)
    override val transferEvents: SharedFlow<NativeTransferEvent> = mutableTransferEvents.asSharedFlow()
    private val mutableHandoffMessages = MutableSharedFlow<HandoffMessage>(extraBufferCapacity = 32)
    override val handoffMessages: SharedFlow<HandoffMessage> = mutableHandoffMessages.asSharedFlow()

    private val mutablePeerMessages = MutableSharedFlow<PeerMessage>(extraBufferCapacity = 32)
    override val peerMessages: SharedFlow<PeerMessage> = mutablePeerMessages.asSharedFlow()

    private val mutableIncomingTexts = MutableSharedFlow<IncomingText>(extraBufferCapacity = 64)
    override val incomingTexts: SharedFlow<IncomingText> = mutableIncomingTexts.asSharedFlow()
    private val mutableTextDeliveries = MutableSharedFlow<TextDelivery>(extraBufferCapacity = 64)
    override val textDeliveries: SharedFlow<TextDelivery> = mutableTextDeliveries.asSharedFlow()

    private val mutableTextReceipts = MutableSharedFlow<TextReceipt>(extraBufferCapacity = 64)
    override val textReceipts: SharedFlow<TextReceipt> = mutableTextReceipts.asSharedFlow()

    override suspend fun sendTextReceipt(accountId: SipAccountId, toUser: String, body: String) {
        withContext(dispatcher) { backend.sendTextReceipt(accountId, toUser, body) }
    }

    override suspend fun callQuality(callId: String): CallQuality? = withContext(dispatcher) { backend.callQuality(callId) }

    override suspend fun sendText(accountId: SipAccountId, toUser: String, body: String) {
        withContext(dispatcher) { backend.sendText(accountId, toUser, body) }
    }

    override suspend fun sendPeerMessage(accountId: SipAccountId, toUser: String, body: String) {
        withContext(dispatcher) { backend.sendPeerMessage(accountId, toUser, body) }
    }

    override suspend fun sendHandoff(accountId: SipAccountId, body: String) {
        check(state.value == EngineState.Running) { "PJSIP engine is not running" }
        withContext(dispatcher) { backend.sendHandoff(accountId, body) }
    }

    override suspend fun callDialog(callId: String): CallDialog? = withContext(dispatcher) { backend.callDialog(callId) }

    override suspend fun makeReplacingCall(accountId: SipAccountId, destination: String, replaces: CallDialog): String {
        check(state.value == EngineState.Running) { "PJSIP engine is not running" }
        return withContext(dispatcher) {
            backend.makeReplacingCall(accountId, destination, replaces) { mutableCallEvents.tryEmit(it) }
        }
    }

    override suspend fun createOrUpdate(account: SipAccount, password: CharArray) {
        check(state.value == EngineState.Running) { "PJSIP engine is not running" }
        withContext(dispatcher) {
            backend.createOrUpdateAccount(account, password) { mutableEvents.tryEmit(it) }
        }
    }

    override suspend fun setRegistration(accountId: SipAccountId, renew: Boolean) {
        withContext(dispatcher) { backend.setRegistration(accountId, renew) }
    }

    override suspend fun remove(accountId: SipAccountId) {
        withContext(dispatcher) { backend.removeAccount(accountId) }
    }

    override suspend fun handleNetworkChange() {
        if (state.value != EngineState.Running) return
        withContext(dispatcher) { backend.handleIpChange() }
    }

    override suspend fun makeCall(accountId: SipAccountId, destination: String): String {
        check(state.value == EngineState.Running) { "PJSIP engine is not running" }
        return withContext(dispatcher) {
            backend.makeCall(accountId, destination) { mutableCallEvents.tryEmit(it) }
        }
    }

    override suspend fun answer(callId: String) {
        withContext(dispatcher) { backend.answerCall(callId) }
    }

    override suspend fun hangup(callId: String) {
        withContext(dispatcher) { backend.hangupCall(callId) }
    }

    override suspend fun sendDtmf(callId: String, digit: Char) {
        withContext(dispatcher) { backend.sendDtmf(callId, digit) }
    }

    override suspend fun transfer(callId: String, destination: String) {
        withContext(dispatcher) { backend.transferCall(callId, destination) }
    }

    override suspend fun attendedTransfer(callId: String, destinationCallId: String) {
        withContext(dispatcher) { backend.attendedTransferCall(callId, destinationCallId) }
    }

    override suspend fun setMuted(callId: String, muted: Boolean) {
        withContext(dispatcher) { backend.setMuted(callId, muted) }
    }

    override suspend fun setHeld(callId: String, held: Boolean) {
        withContext(dispatcher) { backend.setHeld(callId, held) }
    }

    override suspend fun startRecording(callId: String, path: String) {
        withContext(dispatcher) { backend.startRecording(callId, path) }
    }

    override suspend fun stopRecording(callId: String) {
        withContext(dispatcher) { backend.stopRecording(callId) }
    }

    override suspend fun inputLevel(callId: String?): Float = withContext(dispatcher) { backend.inputLevel(callId) }

    override suspend fun mergeCalls(callId: String, otherCallId: String) {
        withContext(dispatcher) { backend.mergeCalls(callId, otherCallId) }
    }

    /** Enabled audio codecs in the order they are offered, for diagnostics. Empty until the engine runs. */
    suspend fun audioCodecs(): List<AudioCodecInfo> {
        if (state.value != EngineState.Running) return emptyList()
        return withContext(dispatcher) { backend.audioCodecs() }
    }

    override suspend fun start() = lifecycleMutex.withLock {
        if (state.value == EngineState.Running || state.value == EngineState.Initializing) return

        mutableState.value = EngineState.Initializing
        try {
            withContext(dispatcher) {
                backend.create()
                backend.initialize(configuration)
                backend.createTransports(configuration.transports, configuration.localPorts)
                backend.start()
                backend.setCallEventListener { mutableCallEvents.tryEmit(it) }
                backend.setMediaEventListener { mutableMediaEvents.tryEmit(it) }
                backend.setTransferEventListener { mutableTransferEvents.tryEmit(it) }
                backend.setHandoffListener { mutableHandoffMessages.tryEmit(it) }
                backend.setPeerMessageListener { mutablePeerMessages.tryEmit(it) }
                backend.setTextListener { mutableIncomingTexts.tryEmit(it) }
                backend.setTextDeliveryListener { mutableTextDeliveries.tryEmit(it) }
                backend.setTextReceiptListener { mutableTextReceipts.tryEmit(it) }
            }
            mutableState.value = EngineState.Running
        } catch (cancellation: CancellationException) {
            tryDestroy()
            throw cancellation
        } catch (_: UnsatisfiedLinkError) {
            // A sideloaded universal APK may reach an ABI without a bundled PJSIP library.
            // Keep the application process alive and expose the failure through engine.state.
            mutableState.value = EngineState.Failed(
                VoipError.Native(NATIVE_LIBRARY_UNAVAILABLE),
            )
        } catch (_: Exception) {
            tryDestroy()
            mutableState.value = EngineState.Failed(
                VoipError.Native("PJSIP initialization failed"),
            )
        }
    }

    override suspend fun stop() = lifecycleMutex.withLock {
        when (state.value) {
            EngineState.Uninitialized, EngineState.Stopped -> return
            else -> Unit
        }

        mutableState.value = EngineState.Stopping
        try {
            withContext(dispatcher) { backend.destroy() }
            mutableState.value = EngineState.Stopped
        } catch (_: Exception) {
            mutableState.value = EngineState.Failed(
                VoipError.Native("PJSIP shutdown failed"),
            )
        }
    }

    private suspend fun tryDestroy() {
        try {
            withContext(dispatcher) { backend.destroy() }
        } catch (_: Exception) {
            // Preserve the original initialization failure; cleanup is best-effort here.
        }
    }

    override fun close() {
        dispatcherOwner?.close()
    }

    companion object {
        /** [VoipError.Native] message when no PJSIP library is bundled for this device's ABI. */
        const val NATIVE_LIBRARY_UNAVAILABLE = "PJSIP native library is unavailable for this device"

        /** Creates the production engine backed by the bundled PJSUA2 native library. */
        fun create(
            configuration: PjsipEngineConfiguration = PjsipEngineConfiguration(),
        ): PjsipEngine = createForBackend(Pjsua2EndpointBackend(), configuration)

        internal fun createForBackend(
            backend: EndpointBackend,
            configuration: PjsipEngineConfiguration = PjsipEngineConfiguration(),
        ): PjsipEngine {
            val executor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "yeyofone-pjsip").apply { isDaemon = true }
            }
            val dispatcher = executor.asCoroutineDispatcher()
            return PjsipEngine(backend, configuration, dispatcher, dispatcher)
        }
    }
}
