package com.yeyofone.core.voip.nexacore

/**
 * The seam between the YeyoFone adapter and the NexaCore Kotlin SDK (`com.nexacore.Engine`).
 *
 * Every type here is a plain copy of what the SDK reports, by name, so the adapter never sees an
 * SDK enum integer. The production implementation is a thin forwarder over `Engine`; it maps SDK
 * enums to these by name (not by code) and rethrows `NexaCoreException(status)` as
 * [NexaCoreStatusException]. All methods may block briefly and are called only from the adapter's
 * single engine thread; none is ever called from an audio callback.
 */
interface NexaCorePort {
    val capabilities: NcCapabilities

    /** Turns the bounded network-recovery policy on; only before [start]. */
    fun configureRecovery(enabled: Boolean)
    fun start()
    fun stop()

    /** Destroys the engine. Throws [NexaCoreStatusException] with [NcStatus.TIMEOUT] when it has not finished; the port then keeps ownership and close may be retried. */
    fun close(timeoutMilliseconds: Int)

    fun addAccount(): NcOperationRef
    fun configureAccount(account: NcAccountRef, configuration: NcAccountConfiguration): NcOperationRef
    fun registerAccount(account: NcAccountRef): NcOperationRef
    fun unregisterAccount(account: NcAccountRef): NcOperationRef
    fun removeAccount(account: NcAccountRef): NcOperationRef
    /** One account's state and last failure; the production port reads it from the engine snapshot. */
    fun accountSnapshot(account: NcAccountRef): NcAccountSnapshot
    fun registrationInfo(account: NcAccountRef): NcRegistrationInfo

    /** Waits at most [timeoutMilliseconds] (callers pass small slices so the event drain is never starved). */
    fun awaitOperation(operation: NcOperationRef, kind: NcOperationKind, timeoutMilliseconds: Int): NcOperationResult
    fun releaseOperation(operation: NcOperationRef)
    fun cancelOperation(operation: NcOperationRef)

    fun startCall(account: NcAccountRef, target: String, replaces: String = ""): NcOperationRef
    fun callCommand(call: NcCallRef, command: NcCallCommand, payload: String = ""): NcOperationRef
    fun transferBlind(call: NcCallRef, target: String): NcOperationRef
    fun transferAttended(call: NcCallRef, replacing: NcCallRef): NcOperationRef
    fun expectHandoff(call: NcCallRef, windowMilliseconds: Int): NcOperationRef
    fun callSnapshot(call: NcCallRef): NcCallSnapshot
    fun callHeader(call: NcCallRef, name: String): String
    fun callSipResult(call: NcCallRef): NcSipResult
    fun callFailure(call: NcCallRef): NcCallFailure
    fun callTransfer(call: NcCallRef): NcTransfer

    /** A bearer secret: read it only when about to hand the call off, never log it. */
    fun callDialog(call: NcCallRef): NcDialog
    fun sendJsonMessage(account: NcAccountRef, target: String, body: ByteArray): NcOperationRef
    fun readMessage(account: NcAccountRef): NcIncomingMessage?

    /**
     * Reports a network change to the engine's recovery policy (`nc_engine_observe_network`). [generation] rises when the path changes and
     * never falls, [sequence] rises on every report, both positive. Throws [NexaCoreStatusException] with [NcStatus.STALE_SNAPSHOT] for a
     * replayed report, [NcStatus.QUEUE_FULL] when nothing was consumed. No address crosses this call.
     */
    fun observeNetwork(generation: Long, sequence: Long, online: Boolean)

    fun pollEvent(): NcEvent?
    fun snapshot(): NcSnapshot
    fun acknowledgeSnapshot(snapshot: NcSnapshot)
}

/** Status codes of the NexaCore C ABI (`NC_ERROR_*`), the ones the adapter acts on. */
object NcStatus {
    const val OK = 0
    const val INVALID_ARGUMENT = 1
    const val INVALID_STATE = 3
    const val UNSUPPORTED = 6
    const val QUEUE_FULL = 7
    const val TIMEOUT = 8
    const val NOT_FOUND = 9
    const val RESYNC_REQUIRED = 11
    const val EXHAUSTED = 13
    const val STALE_SNAPSHOT = 16

    fun describe(status: Int): String = when (status) {
        OK -> "ok"
        INVALID_ARGUMENT -> "invalid argument"
        INVALID_STATE -> "invalid state"
        UNSUPPORTED -> "unsupported"
        QUEUE_FULL -> "queue full"
        TIMEOUT -> "timeout"
        NOT_FOUND -> "not found"
        RESYNC_REQUIRED -> "resync required"
        EXHAUSTED -> "exhausted"
        STALE_SNAPSHOT -> "stale snapshot"
        else -> "status $status"
    }
}

class NexaCoreStatusException(val status: Int) : RuntimeException("NexaCore operation failed: ${NcStatus.describe(status)}")

data class NcAccountRef(val scope: Long, val generation: Long, val slot: Int)
data class NcCallRef(val scope: Long, val generation: Long, val slot: Int)
data class NcOperationRef(val scope: Long, val sequence: Long)

enum class NcOperationKind { PLAIN, ACCOUNT, CALL }
data class NcOperationResult(val completed: Boolean, val status: Int, val account: NcAccountRef? = null, val call: NcCallRef? = null)

enum class NcCallCommand { ANSWER, HANGUP, HOLD, RESUME, MUTE, UNMUTE, RELEASE, DTMF }

/** What the linked engine can do (`Engine.capabilities()`); the adapter refuses what is absent instead of guessing. */
data class NcCapabilities(
    val tls: Boolean = false,
    val srtp: Boolean = false,
    val tlsPinning: Boolean = false,
    val callTransfer: Boolean = false,
    val concurrentCalls: Boolean = false,
    val callHandoff: Boolean = false,
    val turn: Boolean = false,
)

enum class NcTransport { UDP, TCP, TLS }

/**
 * Account settings in the engine's terms. Holds a password and a TURN credential, so [toString] is redacted
 * and the adapter never keeps an instance after the port call returns.
 */
class NcAccountConfiguration(
    val domain: String,
    val username: String,
    val password: String,
    val authUsername: String,
    val registrarHost: String,
    val registrarPort: Int,
    val userAgent: String,
    val stunServer: String,
    /** 0 answer ICE, 1 off, 2 offer and answer (`NC_ICE_*`). */
    val iceMode: Int,
    val registerExpirySeconds: Int,
    val transport: NcTransport,
    val turnServer: String,
    val turnUsername: String,
    val turnPassword: String,
    val tlsTrustAnchorsPem: String,
    val tlsServerName: String,
    val srtpRequired: Boolean,
) {
    override fun toString(): String = "NcAccountConfiguration(redacted)"
}

enum class NcRegistrationState { IDLE, REGISTERING, REGISTERED, REFRESHING, RETRY_WAIT, FAILED, UNREGISTERING, UNKNOWN }
enum class NcRegistrationFailure { NONE, REJECTED_CREDENTIALS, FORBIDDEN, UNSUPPORTED_CHALLENGE, SERVER_ERROR, TIMEOUT, TRANSPORT_ERROR, PROTOCOL_ERROR, UNREACHABLE, UNKNOWN }
enum class NcTlsFailure { NONE, CONNECT, TIMEOUT, HANDSHAKE, CERTIFICATE_UNTRUSTED, NAME_MISMATCH, OTHER, CERTIFICATE_REVOKED, PIN_MISMATCH }

/** What the registrar said; `null` means the engine has not observed it (never zero). */
data class NcRegistrationInfo(val statusCode: Int?, val grantedExpirySeconds: Int?, val tlsFailure: NcTlsFailure = NcTlsFailure.NONE)

data class NcAccountSnapshot(val account: NcAccountRef, val state: NcRegistrationState, val failure: NcRegistrationFailure)

enum class NcCallState { INCOMING, OUTGOING, EARLY, CONNECTING, CONNECTED, TERMINATING, ENDED, UNKNOWN }
enum class NcCallOutcome { NONE, COMPLETED, REJECTED, CANCELED, BUSY, TIMEOUT, FAILED, TRANSFERRED, ENDED_ELSEWHERE, REPLACED, UNKNOWN }
enum class NcCallFailure {
    NONE, BUSY, DECLINED, NOT_FOUND, CREDENTIALS, CHALLENGE, SERVER, TIMEOUT, TRANSPORT, PROTOCOL, NEGOTIATION, RING_TIMEOUT, SESSION_EXPIRED,
    MEDIA_UNAVAILABLE, RECOVERY_DEADLINE, RECOVERY_BUDGET, UNSUPPORTED_PATH, REPLACES_UNSUPPORTED, REBIND_FAILED, REFRESH_REJECTED, UNKNOWN,
}

data class NcCallSnapshot(
    val state: NcCallState,
    val outcome: NcCallOutcome,
    val account: NcAccountRef,
    val remoteParty: String = "",
    val locallyHeld: Boolean = false,
    val muted: Boolean = false,
    /** NC_CALL_FLAG_SECURE: this hop is TLS and the call's media is SRTP and established. */
    val secure: Boolean = false,
)

enum class NcDirection { UNKNOWN, INCOMING, OUTGOING }

/** The SIP answer to the INVITE; `statusCode` null means not received. [reason] is the peer's text: untrusted. */
data class NcSipResult(val direction: NcDirection, val statusCode: Int?, val reason: String?)

enum class NcTransferState { NONE, PENDING, ACCEPTED, SUCCEEDED, FAILED, UNKNOWN_RESULT, CANCELLED, UNRECOGNISED }
data class NcTransfer(val state: NcTransferState, val sipStatus: Int?, val lastProgress: Int?)

/** Dialog identity of an established call: a secret, so [toString] is redacted. */
class NcDialog(val callId: String, val localTag: String, val remoteTag: String) {
    override fun toString(): String = "NcDialog(redacted)"
}

/** A queued SIP MESSAGE. [body] is wiped by the adapter after use; [toString] is redacted. */
class NcIncomingMessage(val isJson: Boolean, val from: String, val body: ByteArray) {
    fun wipe() = body.fill(0)
    override fun toString(): String = "NcIncomingMessage(redacted)"
}

enum class NcEventKind { ENGINE_STATE, OPERATION_COMPLETED, ACCOUNT_CHANGED, CALL_CHANGED, CALL_ENDED, CALL_DTMF, CALL_TRANSFER, MESSAGE_RECEIVED, OTHER }
data class NcEvent(val revision: Long, val kind: NcEventKind, val account: NcAccountRef? = null, val call: NcCallRef? = null)

data class NcSnapshot(
    val revision: Long,
    val resyncRequired: Boolean,
    val accounts: List<NcAccountSnapshot>,
    val calls: List<Pair<NcCallRef, NcCallSnapshot>>,
)
