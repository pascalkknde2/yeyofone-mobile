package com.yeyofone.core.voip.nexacore.android

import android.content.Context
import com.nexacore.AndroidAudioSession
import com.nexacore.AndroidNetworkObserver
import com.nexacore.Engine
import com.nexacore.EngineSnapshot
import com.nexacore.MessageContentType
import com.nexacore.NexaCoreException
import com.yeyofone.core.voip.nexacore.NcAccountConfiguration
import com.yeyofone.core.voip.nexacore.NcAccountRef
import com.yeyofone.core.voip.nexacore.NcAccountSnapshot
import com.yeyofone.core.voip.nexacore.NcCallCommand
import com.yeyofone.core.voip.nexacore.NcCallFailure
import com.yeyofone.core.voip.nexacore.NcCallRef
import com.yeyofone.core.voip.nexacore.NcCallSnapshot
import com.yeyofone.core.voip.nexacore.NcCallState
import com.yeyofone.core.voip.nexacore.NcCapabilities
import com.yeyofone.core.voip.nexacore.NcDialog
import com.yeyofone.core.voip.nexacore.NcDirection
import com.yeyofone.core.voip.nexacore.NcEvent
import com.yeyofone.core.voip.nexacore.NcIncomingMessage
import com.yeyofone.core.voip.nexacore.NcOperationKind
import com.yeyofone.core.voip.nexacore.NcOperationRef
import com.yeyofone.core.voip.nexacore.NcOperationResult
import com.yeyofone.core.voip.nexacore.NcRegistrationInfo
import com.yeyofone.core.voip.nexacore.NcSipResult
import com.yeyofone.core.voip.nexacore.NcSnapshot
import com.yeyofone.core.voip.nexacore.NcStatus
import com.yeyofone.core.voip.nexacore.NcTransfer
import com.yeyofone.core.voip.nexacore.NcTransferState
import com.yeyofone.core.voip.nexacore.NexaCorePort
import com.yeyofone.core.voip.nexacore.NexaCoreStatusException

/**
 * The production [NexaCorePort]: a thin forwarder over one `com.nexacore.Engine`. It maps SDK types by name (SdkMapping.kt),
 * rethrows [NexaCoreException] as [NexaCoreStatusException], reads account state from `snapshot()`, and owns call audio: the SDK
 * needs the host to pump microphone and speaker for each connected call, so a call that a snapshot shows CONNECTED gets an
 * [AndroidAudioSession], and loses it when it is terminating, ended, gone, hung up, released, or the engine stops.
 *
 * Constructing it creates the Engine, which loads the JNI library; when that fails the constructor throws a [LinkageError], which
 * `NexaCoreEngine.start` reports as the engine being unavailable on this device. Called only from the adapter's engine thread. Logs nothing.
 */
class AndroidNexaCorePort private constructor(
    private val context: Context,
    private val engine: Engine,
    private val audioFailure: (Throwable) -> Unit,
    private val networkFailure: (Throwable) -> Unit,
) : NexaCorePort {
    constructor(context: Context, audioFailure: (Throwable) -> Unit = {}, networkFailure: (Throwable) -> Unit = {}) :
        this(context.applicationContext, Engine(), audioFailure, networkFailure)

    private val capabilityBits = engine.capabilities()
    override val capabilities: NcCapabilities = capabilitiesOf(capabilityBits)

    private val audio = HashMap<NcCallRef, AndroidAudioSession>()
    private val audioFailed = HashSet<NcCallRef>()
    private var engineScope = 0L
    private var closed = false
    private var recoveryOn = false
    private var networkObserver: AndroidNetworkObserver? = null

    private inline fun <T> sdk(block: () -> T): T = try {
        block()
    } catch (failure: NexaCoreException) {
        throw NexaCoreStatusException(failure.status)
    }

    override fun configureRecovery(enabled: Boolean) {
        if (enabled && !supportsRecovery(capabilityBits)) throw NexaCoreStatusException(NcStatus.UNSUPPORTED)
        sdk { engine.configureRecovery(enabled) }
        recoveryOn = enabled
    }

    override fun start() {
        sdk { engine.start() }
        // The SDK's own observer follows the default network and its addresses, so a Wi-Fi to cellular handover reaches the engine's
        // recovery policy (observeNetwork), not only going offline. It runs only with recovery on and reports on its own thread.
        if (recoveryOn && networkObserver == null) {
            networkObserver = AndroidNetworkObserver(context, engine, networkFailure).also { it.start() }
        }
    }

    override fun stop() {
        stopNetworkObserver()
        closeAllAudio()
        sdk { engine.stop() }
    }

    override fun close(timeoutMilliseconds: Int) {
        if (closed) return
        stopNetworkObserver()
        closeAllAudio()
        sdk { engine.close(timeoutMilliseconds) }   // TIMEOUT keeps ownership here, so a later close retries.
        closed = true
    }

    override fun addAccount(): NcOperationRef = sdk { engine.addAccount().toNc() }
    override fun configureAccount(account: NcAccountRef, configuration: NcAccountConfiguration): NcOperationRef =
        sdk { engine.configureAccount(account.toSdk(), configuration.toSdk()).toNc() }
    override fun registerAccount(account: NcAccountRef) = sdk { engine.registerAccount(account.toSdk()).toNc() }
    override fun unregisterAccount(account: NcAccountRef) = sdk { engine.unregisterAccount(account.toSdk()).toNc() }
    override fun removeAccount(account: NcAccountRef) = sdk { engine.removeAccount(account.toSdk()).toNc() }

    override fun accountSnapshot(account: NcAccountRef): NcAccountSnapshot =
        sdk { engine.snapshot() }.accounts.firstOrNull { it.account.toNc() == account }?.toNc()
            ?: throw NexaCoreStatusException(NcStatus.NOT_FOUND)

    override fun registrationInfo(account: NcAccountRef): NcRegistrationInfo = sdk {
        val info = engine.registrationInfo(account.toSdk())
        NcRegistrationInfo(info.statusCode, info.grantedExpirySeconds, info.tlsFailure.toNc())
    }

    override fun awaitOperation(operation: NcOperationRef, kind: NcOperationKind, timeoutMilliseconds: Int): NcOperationResult = try {
        if (kind == NcOperationKind.CALL) {
            val done = engine.awaitCallOperation(operation.toSdk(), timeoutMilliseconds)
            NcOperationResult(done.state == OPERATION_COMPLETED, done.result, call = done.call?.toNc())
        } else {
            val done = engine.awaitOperation(operation.toSdk(), timeoutMilliseconds)
            NcOperationResult(done.state == OPERATION_COMPLETED, done.result, account = done.account?.toNc())
        }
    } catch (failure: NexaCoreException) {
        // A wait that ran out of time is "not completed yet": the adapter waits in short slices.
        if (failure.status == NcStatus.TIMEOUT) NcOperationResult(completed = false, status = NcStatus.OK)
        else throw NexaCoreStatusException(failure.status)
    }

    override fun releaseOperation(operation: NcOperationRef) = sdk { engine.releaseOperation(operation.toSdk()) }
    override fun cancelOperation(operation: NcOperationRef) = sdk { engine.cancelOperation(operation.toSdk()) }

    override fun startCall(account: NcAccountRef, target: String, replaces: String): NcOperationRef =
        sdk { engine.startCall(account.toSdk(), target, 0, replaces).toNc() }

    override fun callCommand(call: NcCallRef, command: NcCallCommand, payload: String): NcOperationRef {
        // Audio stops before the engine hears the hangup, so no frame is pushed into a call that is going away.
        if (command == NcCallCommand.HANGUP || command == NcCallCommand.RELEASE) closeAudio(call)
        val id = call.toSdk()
        return sdk {
            when (command) {
                NcCallCommand.ANSWER -> engine.answerCall(id)
                NcCallCommand.HANGUP -> engine.hangUp(id)
                NcCallCommand.HOLD -> engine.hold(id)
                NcCallCommand.RESUME -> engine.resume(id)
                NcCallCommand.MUTE -> engine.mute(id)
                NcCallCommand.UNMUTE -> engine.unmute(id)
                NcCallCommand.RELEASE -> engine.releaseCall(id)
                NcCallCommand.DTMF -> engine.sendDtmf(id, payload)
            }.toNc()
        }
    }

    override fun transferBlind(call: NcCallRef, target: String) = sdk { engine.transferBlind(call.toSdk(), target).toNc() }
    override fun transferAttended(call: NcCallRef, replacing: NcCallRef) =
        sdk { engine.transferAttended(call.toSdk(), replacing.toSdk()).toNc() }
    override fun expectHandoff(call: NcCallRef, windowMilliseconds: Int) =
        sdk { engine.expectHandoff(call.toSdk(), windowMilliseconds).toNc() }

    override fun callSnapshot(call: NcCallRef): NcCallSnapshot {
        val snapshot = sdk { engine.callSnapshot(call.toSdk()) }.toNc()
        syncAudio(call, snapshot.state)
        return snapshot
    }

    override fun callHeader(call: NcCallRef, name: String): String = sdk { engine.callHeader(call.toSdk(), name) }

    override fun callSipResult(call: NcCallRef): NcSipResult = sdk {
        val result = engine.callSipResult(call.toSdk())
        NcSipResult(result.direction.mapByName(NcDirection.UNKNOWN), result.statusCode, result.reason)
    }

    override fun callFailure(call: NcCallRef): NcCallFailure =
        sdk { engine.callDiagnostics(call.toSdk()) }.callFailure.mapByName(NcCallFailure.UNKNOWN)

    override fun callTransfer(call: NcCallRef): NcTransfer = sdk {
        val transfer = engine.callTransfer(call.toSdk())
        NcTransfer(transfer.state.mapByName(NcTransferState.UNRECOGNISED), transfer.sipStatus, transfer.lastProgress)
    }

    override fun callDialog(call: NcCallRef): NcDialog = sdk {
        val dialog = engine.callDialog(call.toSdk())
        NcDialog(dialog.callId, dialog.localTag, dialog.remoteTag)
    }

    override fun sendJsonMessage(account: NcAccountRef, target: String, body: ByteArray) =
        sdk { engine.sendMessage(account.toSdk(), target, MessageContentType.JSON, body).toNc() }

    override fun readMessage(account: NcAccountRef): NcIncomingMessage? = sdk {
        val message = engine.readMessage(account.toSdk()) ?: return@sdk null
        try {
            NcIncomingMessage(message.contentType == MessageContentType.JSON, message.from, message.body.copyOf())
        } finally {
            message.wipe()
        }
    }

    override fun pollEvent(): NcEvent? = sdk { engine.pollEvent() }?.toNc()

    override fun snapshot(): NcSnapshot {
        val sdkSnapshot = sdk { engine.snapshot() }
        engineScope = sdkSnapshot.engineScope
        val calls = sdkSnapshot.calls.map { (id, call) -> id.toNc() to call.toNc() }
        calls.forEach { (id, call) -> syncAudio(id, call.state) }
        // A call the engine no longer lists has nothing left to pump.
        ((audio.keys + audioFailed) - calls.map { it.first }.toSet()).forEach { closeAudio(it) }
        return NcSnapshot(sdkSnapshot.revision, sdkSnapshot.resyncRequired, sdkSnapshot.accounts.map { it.toNc() }, calls)
    }

    override fun acknowledgeSnapshot(snapshot: NcSnapshot) = sdk {
        // nc_engine_acknowledge_snapshot reads only the engine scope and the revision.
        engine.acknowledgeSnapshot(EngineSnapshot(engineScope, snapshot.revision, 0, false, emptyList(), emptyList(), emptyList()))
    }

    private fun stopNetworkObserver() {
        networkObserver?.let { runCatching { it.close() } }
        networkObserver = null
    }

    // ---- call audio ----

    private fun syncAudio(call: NcCallRef, state: NcCallState) {
        when (state) {
            NcCallState.CONNECTED -> if (call !in audio && call !in audioFailed) startAudio(call)
            NcCallState.TERMINATING, NcCallState.ENDED -> closeAudio(call)
            else -> Unit
        }
    }

    private fun startAudio(call: NcCallRef) {
        val session = AndroidAudioSession(context, engine, call.toSdk(), onFailure = audioFailure)
        try {
            session.start()
            audio[call] = session
        } catch (failure: Throwable) {
            // No microphone permission or no audio device: the call stays signalled but silent. Not retried until the call ends.
            runCatching { session.close() }
            audioFailed += call
            audioFailure(failure)
        }
    }

    private fun closeAudio(call: NcCallRef) {
        audioFailed.remove(call)
        audio.remove(call)?.let { runCatching { it.close() }.onFailure(audioFailure) }
    }

    private fun closeAllAudio() = (audio.keys + audioFailed).toList().forEach { closeAudio(it) }

    private companion object {
        const val OPERATION_COMPLETED = 1   // NC_OPERATION_COMPLETED
    }
}
