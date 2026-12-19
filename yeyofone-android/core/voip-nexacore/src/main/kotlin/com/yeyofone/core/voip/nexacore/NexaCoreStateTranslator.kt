package com.yeyofone.core.voip.nexacore

import com.yeyofone.core.model.CallEndReason
import com.yeyofone.core.model.VoipError
import com.yeyofone.core.voip.NativeTransferEvent

/**
 * The app's neutral call-state numbering (`NativeCallEvent.invState`). It matches the PJSIP numbering the
 * app's coordinators already interpret; these are the app's constants, not NexaCore's enum codes, which are
 * never forwarded.
 */
object AppInvState {
    const val NULL = 0
    const val CALLING = 1
    const val INCOMING = 2
    const val EARLY = 3
    const val CONNECTING = 4
    const val CONFIRMED = 5
    const val DISCONNECTED = 6
}

/** How a call ended, in the app's terms. At most one of [error] and [reason] is meaningful; [elsewhere] is "taken over by another device". */
data class CallEnd(val reason: CallEndReason?, val error: VoipError?, val elsewhere: Boolean = false)

/**
 * Named, exhaustive translation of NexaCore states and outcomes to the app contract. Every `when` lists
 * every constant (no `else`), so a new engine value is a compile error here rather than a silent default.
 * Nothing in this file produces a SIP status code or an expiry: those come from the engine or stay absent.
 */
object NexaCoreStateTranslator {
    /** The app state for an engine call state, or null when the app has no such state (no event is published). */
    fun invState(state: NcCallState): Int? = when (state) {
        NcCallState.INCOMING -> AppInvState.INCOMING
        NcCallState.OUTGOING -> AppInvState.CALLING
        NcCallState.EARLY -> AppInvState.EARLY
        NcCallState.CONNECTING -> AppInvState.CONNECTING
        NcCallState.CONNECTED -> AppInvState.CONFIRMED
        // The app shows its own "disconnecting" state from the local hangup; the engine's terminating step adds nothing.
        NcCallState.TERMINATING -> null
        NcCallState.ENDED -> AppInvState.DISCONNECTED
        NcCallState.UNKNOWN -> null
    }

    /** How an ended call is classified. [sipStatus] is the peer's real answer when the engine saw one. */
    fun callEnd(outcome: NcCallOutcome, failure: NcCallFailure, sipStatus: Int?): CallEnd = when (outcome) {
        NcCallOutcome.COMPLETED, NcCallOutcome.TRANSFERRED -> CallEnd(CallEndReason.REMOTE_HANGUP, null)
        NcCallOutcome.REJECTED -> CallEnd(CallEndReason.DECLINED, null)
        NcCallOutcome.CANCELED -> CallEnd(CallEndReason.CANCELLED, null)
        NcCallOutcome.BUSY -> CallEnd(CallEndReason.BUSY, null)
        NcCallOutcome.TIMEOUT -> CallEnd(CallEndReason.TIMEOUT, null)
        NcCallOutcome.ENDED_ELSEWHERE, NcCallOutcome.REPLACED -> CallEnd(CallEndReason.ELSEWHERE, null, elsewhere = true)
        NcCallOutcome.FAILED -> failureEnd(failure, sipStatus)
        NcCallOutcome.NONE, NcCallOutcome.UNKNOWN -> CallEnd(CallEndReason.UNKNOWN, null)
    }

    private fun failureEnd(failure: NcCallFailure, sipStatus: Int?): CallEnd = when (failure) {
        NcCallFailure.BUSY -> CallEnd(CallEndReason.BUSY, null)
        NcCallFailure.DECLINED -> CallEnd(CallEndReason.DECLINED, null)
        NcCallFailure.TIMEOUT, NcCallFailure.RING_TIMEOUT -> CallEnd(CallEndReason.TIMEOUT, null)
        NcCallFailure.TRANSPORT, NcCallFailure.SESSION_EXPIRED, NcCallFailure.RECOVERY_DEADLINE, NcCallFailure.RECOVERY_BUDGET,
        NcCallFailure.REBIND_FAILED, NcCallFailure.REFRESH_REJECTED -> CallEnd(CallEndReason.NETWORK_FAILURE, null)
        NcCallFailure.CREDENTIALS, NcCallFailure.CHALLENGE -> CallEnd(null, VoipError.Authentication("Call authentication failed"))
        NcCallFailure.NEGOTIATION, NcCallFailure.MEDIA_UNAVAILABLE, NcCallFailure.UNSUPPORTED_PATH ->
            CallEnd(null, VoipError.Media("Media offer not accepted"))
        NcCallFailure.NOT_FOUND, NcCallFailure.SERVER, NcCallFailure.PROTOCOL ->
            CallEnd(null, sipStatus?.let { VoipError.SipResponse(it, "Call failed") } ?: VoipError.Native("Call failed"))
        NcCallFailure.REPLACES_UNSUPPORTED -> CallEnd(null, VoipError.Native("The other party cannot replace a call"))
        NcCallFailure.NONE, NcCallFailure.UNKNOWN -> CallEnd(null, VoipError.Native("Call failed"))
    }

    /**
     * A fixed, peer-text-free reason for a registration that is not registered. Words that the registration
     * coordinator keys on are used only where they are true: "TLS" and "certificate" only for a verification
     * failure, "authentication" only for credentials the registrar refused.
     */
    fun registrationFailureReason(failure: NcRegistrationFailure, tls: NcTlsFailure): String = when (tls) {
        NcTlsFailure.CERTIFICATE_UNTRUSTED -> "TLS certificate not trusted"
        NcTlsFailure.NAME_MISMATCH -> "TLS certificate name mismatch"
        NcTlsFailure.CERTIFICATE_REVOKED -> "TLS certificate revoked"
        NcTlsFailure.PIN_MISMATCH -> "TLS certificate pin mismatch"
        NcTlsFailure.HANDSHAKE -> "TLS handshake failed"
        NcTlsFailure.NONE, NcTlsFailure.CONNECT, NcTlsFailure.TIMEOUT, NcTlsFailure.OTHER -> when (failure) {
            NcRegistrationFailure.REJECTED_CREDENTIALS, NcRegistrationFailure.FORBIDDEN -> "registration authentication rejected"
            NcRegistrationFailure.UNSUPPORTED_CHALLENGE -> "registration authentication challenge unsupported"
            NcRegistrationFailure.SERVER_ERROR -> "registration server error"
            NcRegistrationFailure.TIMEOUT -> "registration timed out"
            NcRegistrationFailure.TRANSPORT_ERROR -> "registration transport error"
            NcRegistrationFailure.PROTOCOL_ERROR -> "registration protocol error"
            NcRegistrationFailure.UNREACHABLE -> "registrar unreachable"
            NcRegistrationFailure.NONE, NcRegistrationFailure.UNKNOWN -> "registration failed"
        }
    }

    /**
     * The app's transfer event for the engine's transfer level, or null when there is nothing to tell. A status of
     * 0 means "no SIP status", the same convention as call events. A failure never carries a 2xx status, so it can
     * not be mistaken for success (a REFER accepted with 202 that then fails reports 0).
     */
    fun transferEvent(callId: String, transfer: NcTransfer): NativeTransferEvent? {
        val progress = transfer.lastProgress ?: transfer.sipStatus
        return when (transfer.state) {
            NcTransferState.NONE, NcTransferState.UNRECOGNISED -> null
            NcTransferState.PENDING, NcTransferState.ACCEPTED -> NativeTransferEvent(callId, progress ?: 0, null, final = false)
            NcTransferState.SUCCEEDED ->
                if (progress != null && progress in 200..299) NativeTransferEvent(callId, progress, null, final = true)
                else NativeTransferEvent(callId, 0, "Transfer result unconfirmed", final = true)
            NcTransferState.FAILED ->
                NativeTransferEvent(callId, progress?.takeUnless { it in 200..299 } ?: 0, "Transfer failed", final = true)
            NcTransferState.UNKNOWN_RESULT -> NativeTransferEvent(callId, 0, "Transfer result unknown", final = true)
            NcTransferState.CANCELLED -> NativeTransferEvent(callId, 0, "Transfer cancelled", final = true)
        }
    }
}
