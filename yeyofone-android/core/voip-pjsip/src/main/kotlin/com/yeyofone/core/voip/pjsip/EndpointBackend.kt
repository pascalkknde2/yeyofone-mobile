package com.yeyofone.core.voip.pjsip

import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.voip.CallDialog
import com.yeyofone.core.voip.HandoffMessage
import com.yeyofone.core.voip.CallQuality
import com.yeyofone.core.voip.IncomingText
import com.yeyofone.core.voip.PeerMessage
import com.yeyofone.core.voip.TextDelivery
import com.yeyofone.core.voip.TextReceipt
import com.yeyofone.core.voip.NativeCallEvent
import com.yeyofone.core.voip.NativeMediaEvent
import com.yeyofone.core.voip.NativeRegistrationEvent
import com.yeyofone.core.voip.NativeTransferEvent

/** Internal seam around generated PJSUA2 bindings; native objects never cross this boundary. */
internal interface EndpointBackend {
    fun create()
    fun initialize(configuration: PjsipEngineConfiguration)
    /** [localPorts]: preferred local port per transport; a port that is taken falls back to any free one. */
    fun createTransports(transports: Set<SipTransport>, localPorts: Map<SipTransport, Int> = emptyMap())
    fun start()
    fun destroy()
    fun createOrUpdateAccount(account: SipAccount, password: CharArray, callback: (NativeRegistrationEvent) -> Unit): Unit =
        error("Registration is not supported by this backend")
    fun setRegistration(accountId: SipAccountId, renew: Boolean): Unit =
        error("Registration is not supported by this backend")
    fun removeAccount(accountId: SipAccountId) = Unit
    fun handleIpChange() = Unit
    fun makeCall(accountId: SipAccountId, destination: String, callback: (NativeCallEvent) -> Unit): String =
        error("Calling is not supported by this backend")
    fun answerCall(callId: String): Unit =
        error("Calling is not supported by this backend")
    fun hangupCall(callId: String): Unit =
        error("Calling is not supported by this backend")
    fun sendDtmf(callId: String, digit: Char): Unit =
        error("DTMF is not supported by this backend")
    fun transferCall(callId: String, destination: String): Unit =
        error("Transfer is not supported by this backend")
    fun attendedTransferCall(callId: String, destinationCallId: String): Unit =
        error("Attended transfer is not supported by this backend")
    fun setMuted(callId: String, muted: Boolean): Unit =
        error("Mute is not supported by this backend")
    fun setHeld(callId: String, held: Boolean): Unit =
        error("Hold is not supported by this backend")
    fun startRecording(callId: String, path: String): Unit =
        error("Recording is not supported by this backend")
    fun stopRecording(callId: String) = Unit
    fun mergeCalls(callId: String, otherCallId: String): Unit =
        error("Conference is not supported by this backend")
    fun inputLevel(callId: String?): Float = 0f
    fun setCallEventListener(callback: (NativeCallEvent) -> Unit) = Unit
    fun setMediaEventListener(callback: (NativeMediaEvent) -> Unit) = Unit
    fun setTransferEventListener(callback: (NativeTransferEvent) -> Unit) = Unit
    fun audioCodecs(): List<AudioCodecInfo> = emptyList()
    fun setHandoffListener(callback: (HandoffMessage) -> Unit) = Unit
    fun sendHandoff(accountId: SipAccountId, body: String): Unit = error("Call handoff is not supported")
    fun setPeerMessageListener(callback: (PeerMessage) -> Unit) = Unit
    fun sendPeerMessage(accountId: SipAccountId, toUser: String, body: String): Unit = error("Peer messages are not supported")
    fun setTextListener(callback: (IncomingText) -> Unit) = Unit
    fun setTextDeliveryListener(callback: (TextDelivery) -> Unit) = Unit
    fun sendText(accountId: SipAccountId, toUser: String, body: String): Unit = error("Text messages are not supported")
    fun setTextReceiptListener(callback: (TextReceipt) -> Unit) = Unit
    fun sendTextReceipt(accountId: SipAccountId, toUser: String, body: String): Unit = error("Text messages are not supported")
    fun callQuality(callId: String): CallQuality? = null
    fun callDialog(callId: String): CallDialog? = null
    fun makeReplacingCall(
        accountId: SipAccountId,
        destination: String,
        replaces: CallDialog,
        callback: (NativeCallEvent) -> Unit,
    ): String = error("Call handoff is not supported")
}

/** An audio codec the engine offers, such as `G722/16000/1`; higher priority is offered first. */
data class AudioCodecInfo(val id: String, val priority: Int)

enum class SipTransport { UDP, TCP, TLS }

data class PjsipEngineConfiguration(
    val userAgent: String = "YeyoFone Android",
    /** PJSIP's own log level. Level 3+ includes account and registrar URIs; keep 1 in release. */
    val logLevel: Int = 1,
    val transports: Set<SipTransport> = setOf(SipTransport.UDP),
    /**
     * Debug builds only: adds network identifiers (local/remote RTP addresses) to media logs.
     * Release logs carry call IDs, codec and SRTP state, never addresses or caller identities.
     */
    val verboseDiagnostics: Boolean = false,
    /**
     * Local port per transport, kept the same on every launch so accounts re-register the same
     * Contact and the PBX replaces the previous launch's binding instead of ringing it until it
     * expires. Empty means any free port (the old behaviour).
     */
    val localPorts: Map<SipTransport, Int> = emptyMap(),
) {
    init {
        require(userAgent.isNotBlank()) { "User agent must not be blank" }
        require(logLevel in 0..6) { "PJSIP log level must be between 0 and 6" }
        require(transports.isNotEmpty()) { "At least one SIP transport is required" }
    }
}
