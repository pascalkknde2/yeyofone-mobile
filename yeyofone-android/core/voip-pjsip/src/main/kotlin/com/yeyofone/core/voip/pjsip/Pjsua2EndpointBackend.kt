package com.yeyofone.core.voip.pjsip

import android.util.Log
import org.pjsip.pjsua2.IpChangeParam
import org.pjsip.pjsua2.Endpoint
import org.pjsip.pjsua2.EpConfig
import org.pjsip.pjsua2.TransportConfig
import org.pjsip.pjsua2.pj_ssl_sock_proto
import org.pjsip.pjsua2.pjsip_transport_type_e
import com.yeyofone.core.model.CallDirection
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.model.SignalingPolicyException
import com.yeyofone.core.model.TransportProtocol
import com.yeyofone.core.model.signalingPolicyViolation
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
import org.pjsip.pjsua2.AccountConfig
import org.pjsip.pjsua2.AudioMediaRecorder
import org.pjsip.pjsua2.AuthCredInfo
import org.pjsip.pjsua2.AuthCredInfoVector
import org.pjsip.pjsua2.CallOpParam
import org.pjsip.pjsua2.CallSendDtmfParam
import org.pjsip.pjsua2.OnCallMediaStateParam
import org.pjsip.pjsua2.OnCallStateParam
import org.pjsip.pjsua2.OnInstantMessageParam
import org.pjsip.pjsua2.OnInstantMessageStatusParam
import org.pjsip.pjsua2.Buddy
import org.pjsip.pjsua2.BuddyConfig
import org.pjsip.pjsua2.SendInstantMessageParam
import org.pjsip.pjsua2.SipEvent
import org.pjsip.pjsua2.SipHeader
import org.pjsip.pjsua2.OnCallTsxStateParam
import org.pjsip.pjsua2.OnIncomingCallParam
import org.pjsip.pjsua2.OnCallTransferStatusParam
import org.pjsip.pjsua2.OnRegStateParam
import org.pjsip.pjsua2.OnTransportStateParam
import org.pjsip.pjsua2.pjsip_transport_state
import org.pjsip.pjsua2.StringVector
import org.pjsip.pjsua2.IntVector
import org.pjsip.pjsua2.pjmedia_srtp_keying_method
import org.pjsip.pjsua2.pjmedia_srtp_use
import org.pjsip.pjsua2.pjmedia_tp_proto
import org.pjsip.pjsua2.pjsua_call_flag
import org.pjsip.pjsua2.pjsua_call_media_status
import org.pjsip.pjsua2.pjsua_dtmf_method
import org.pjsip.pjsua2.pjsua_stun_use
import org.pjsip.pjsua2.pjmedia_type
import org.pjsip.pjsua2.pjsip_inv_state
import org.pjsip.pjsua2.pjsip_event_id_e
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID

/** Owns all generated PJSUA2 objects. Calls are serialized by [PjsipEngine]. */
internal class Pjsua2EndpointBackend : EndpointBackend {
    private companion object {
        // Preserve decoded sample levels: boosting loud remote speech clips PCM audio.
        // Listening volume belongs to Android's voice-call volume control.
        const val CALL_RECEIVE_GAIN = 1f
    }
    private var endpoint: Endpoint? = null
    private var verboseDiagnostics = false
    // Endpoint owns the native writer; keep its Java director alive until libDestroy().
    private var sipLogWriter: org.pjsip.pjsua2.LogWriter? = null
    private val transportIds = mutableMapOf<SipTransport, Int>()
    private val accounts = mutableMapOf<SipAccountId, NativeAccount>()
    private val calls = mutableMapOf<String, NativeCall>()
    private val locallyHeldCallIds = ConcurrentHashMap.newKeySet<String>()
    /** Calls joined into the one conference; every member hears every other member. */
    private val conferenceMembers = ConcurrentHashMap.newKeySet<String>()
    /** Active call recorders; each mixes the remote voice and (while unmuted) the local microphone. */
    private val recorders = ConcurrentHashMap<String, AudioMediaRecorder>()
    private var callEventCallback: ((NativeCallEvent) -> Unit)? = null
    private var mediaEventCallback: ((NativeMediaEvent) -> Unit)? = null
    private var transferEventCallback: ((NativeTransferEvent) -> Unit)? = null
    private var handoffCallback: ((HandoffMessage) -> Unit)? = null
    private var peerMessageCallback: ((PeerMessage) -> Unit)? = null
    // Dialog identifiers of live calls, kept here because a NativeCall is deleted when it ends.
    private val callDialogs = ConcurrentHashMap<String, CallDialog>()

    override fun setHandoffListener(callback: (HandoffMessage) -> Unit) {
        handoffCallback = callback
    }

    override fun setPeerMessageListener(callback: (PeerMessage) -> Unit) {
        peerMessageCallback = callback
    }

    private var textCallback: ((IncomingText) -> Unit)? = null
    private var textDeliveryCallback: ((TextDelivery) -> Unit)? = null
    private var textReceiptCallback: ((TextReceipt) -> Unit)? = null

    override fun setTextReceiptListener(callback: (TextReceipt) -> Unit) {
        textReceiptCallback = callback
    }

    override fun sendTextReceipt(accountId: SipAccountId, toUser: String, body: String) {
        require(body.isNotEmpty() && body.toByteArray().size <= TEXT_MAX_BYTES) { "Text message too large" }
        require(Regex("[A-Za-z0-9._+-]{1,32}").matches(toUser)) { "Invalid recipient" }
        checkNotNull(accounts[accountId]) { "Native account does not exist" }.sendTo(toUser, RECEIPT_CONTENT_TYPE, body)
    }

    override fun setTextListener(callback: (IncomingText) -> Unit) {
        textCallback = callback
    }

    override fun setTextDeliveryListener(callback: (TextDelivery) -> Unit) {
        textDeliveryCallback = callback
    }

    override fun sendText(accountId: SipAccountId, toUser: String, body: String) {
        require(body.isNotEmpty() && body.toByteArray().size <= TEXT_MAX_BYTES) { "Text message too large" }
        require(Regex("[A-Za-z0-9._+-]{1,32}").matches(toUser)) { "Invalid recipient" }
        checkNotNull(accounts[accountId]) { "Native account does not exist" }.sendText(toUser, body)
    }

    override fun sendPeerMessage(accountId: SipAccountId, toUser: String, body: String) {
        require(body.isNotEmpty() && body.toByteArray().size <= HANDOFF_MAX_BYTES) { "Peer message too large" }
        require(Regex("[A-Za-z0-9._+-]{1,32}").matches(toUser)) { "Invalid recipient" }
        checkNotNull(accounts[accountId]) { "Native account does not exist" }.sendPeerMessage(toUser, body)
    }

    override fun sendHandoff(accountId: SipAccountId, body: String) {
        require(body.isNotEmpty() && body.toByteArray().size <= HANDOFF_MAX_BYTES) { "Handoff message too large" }
        checkNotNull(accounts[accountId]) { "Native account does not exist" }.sendHandoff(body)
    }

    override fun callDialog(callId: String): CallDialog? = callDialogs[callId]

    override fun callQuality(callId: String): CallQuality? {
        val call = calls[callId] ?: return null
        return runCatching {
            val stat = call.getStreamStat(0)
            val stream = call.getStreamInfo(0)
            try {
                val received = stat.rtcp.rxStat.pkt.toDouble()
                val lost = stat.rtcp.rxStat.loss.toDouble()
                val rtt = stat.rtcp.rttUsec.last
                CallQuality(
                    // RTCP reports arrive every few seconds; until the first one the round trip is 0, which means unknown.
                    roundTripMs = (rtt / 1_000).toInt().takeIf { rtt > 0 },
                    jitterMs = (stat.rtcp.rxStat.jitterUsec.last / 1_000).toInt().takeIf { received > 0 },
                    lossPercent = (lost * 100 / (received + lost)).takeIf { received + lost > 0 },
                    codec = stream.codecName.takeIf { it.isNotEmpty() },
                    srtpActive = stream.proto and pjmedia_tp_proto.PJMEDIA_TP_PROFILE_SRTP != 0,
                )
            } finally {
                stream.delete()
                stat.delete()
            }
        }.getOrNull()
    }

    override fun makeReplacingCall(
        accountId: SipAccountId,
        destination: String,
        replaces: CallDialog,
        callback: (NativeCallEvent) -> Unit,
    ): String {
        require(
            isSipToken(replaces.callId, 128, callId = true) &&
                isSipToken(replaces.localTag, 64) &&
                isSipToken(replaces.remoteTag, 64),
        ) { "Invalid dialog to replace" }
        // to-tag is the PBX's tag in the other device's dialog, from-tag that device's own tag.
        return placeCall(
            accountId,
            destination,
            callback,
            "${replaces.callId};to-tag=${replaces.remoteTag};from-tag=${replaces.localTag}",
        )
    }

    override fun setCallEventListener(callback: (NativeCallEvent) -> Unit) {
        callEventCallback = callback
    }

    override fun setMediaEventListener(callback: (NativeMediaEvent) -> Unit) {
        mediaEventCallback = callback
    }

    override fun setTransferEventListener(callback: (NativeTransferEvent) -> Unit) {
        transferEventCallback = callback
    }

    override fun create() {
        check(endpoint == null) { "PJSIP endpoint already exists" }
        NativeLibrary.load()
        endpoint = TransportLoggingEndpoint().also { it.libCreate() }
    }

    override fun initialize(configuration: PjsipEngineConfiguration) {
        verboseDiagnostics = configuration.verboseDiagnostics
        val config = EpConfig()
        try {
            config.uaConfig.userAgent = configuration.userAgent
            config.logConfig.apply {
                if (verboseDiagnostics) {
                    level = maxOf(configuration.logLevel, 4).toLong()
                    // PJSUA gates the custom writer with consoleLevel as well as level.
                    // The writer emits only the sanitized summary, never the raw packet.
                    consoleLevel = level
                    msgLogging = 1
                    sipLogWriter = object : org.pjsip.pjsua2.LogWriter() {
                        override fun write(entry: org.pjsip.pjsua2.LogEntry) {
                            sipWireSummary(entry.msg)?.let { Log.i(SIP_LOG_TAG, it) }
                            // Opt-in only (adb shell setprop log.tag.YeyoFoneSipTrace DEBUG): the
                            // full packet, minus digest credentials, for PBX interop debugging.
                            if (Log.isLoggable(SIP_TRACE_LOG_TAG, Log.DEBUG)) {
                                sipWireTrace(entry.msg)?.let { Log.d(SIP_TRACE_LOG_TAG, it) }
                            }
                        }
                    }
                    writer = sipLogWriter
                } else {
                    level = configuration.logLevel.toLong()
                    consoleLevel = configuration.logLevel.toLong()
                    msgLogging = 0
                }
            }
            requireEndpoint().libInit(config)
            configureVoiceCodecs()
        } finally {
            config.delete()
        }
    }

    /** Prefer wideband codecs while retaining narrowband fallbacks for older SIP peers. */
    private fun configureVoiceCodecs() {
        val ep = requireEndpoint()
        val codecs = ep.codecEnum2()
        try {
            codecs.forEach { codec ->
                val priority = when {
                    codec.codecId.startsWith("opus/", ignoreCase = true) -> 255
                    codec.codecId.startsWith("G722/", ignoreCase = true) -> 220
                    codec.codecId.startsWith("PCMU/", ignoreCase = true) -> 100
                    codec.codecId.startsWith("PCMA/", ignoreCase = true) -> 90
                    else -> null
                }
                priority?.let {
                    ep.codecSetPriority(codec.codecId, it.toShort())
                    Log.i(MEDIA_LOG_TAG, "codec=${codec.codecId} priority=$it")
                }
            }
        } finally {
            codecs.delete()
        }
    }

    override fun audioCodecs(): List<AudioCodecInfo> {
        val codecs = requireEndpoint().codecEnum2()
        try {
            // Priority 0 means disabled.
            return codecs.map { AudioCodecInfo(it.codecId, it.priority.toInt()) }
                .filter { it.priority > 0 }
                .sortedByDescending { it.priority }
        } finally {
            codecs.delete()
        }
    }

    override fun createTransports(transports: Set<SipTransport>, localPorts: Map<SipTransport, Int>) {
        transports.forEach { transport ->
            val config = TransportConfig()
            val preferred = localPorts[transport]?.takeIf { it in 1024..65535 }
            try {
                if (transport == SipTransport.TLS) {
                    config.tlsConfig.apply {
                        proto = (pj_ssl_sock_proto.PJ_SSL_SOCK_PROTO_TLS1_2 or
                            pj_ssl_sock_proto.PJ_SSL_SOCK_PROTO_TLS1_3).toLong()
                        caBuf = SystemTrustStore.pemBundle()
                        // Rejects untrusted chains and certificates not naming the SIP host.
                        verifyServer = true
                        verifyClient = false
                        requireClientCert = false
                    }
                }
                transportIds[transport] = if (preferred != null) {
                    config.port = preferred.toLong()
                    try {
                        requireEndpoint().transportCreate(transport.toPjsipTransportType(), config)
                    } catch (e: Exception) {
                        // Taken (or refused): any free port for this run rather than no transport.
                        Log.w(SIP_LOG_TAG, "Preferred ${transport.name} port unavailable; using any free port")
                        config.port = 0
                        requireEndpoint().transportCreate(transport.toPjsipTransportType(), config)
                    }
                } else {
                    requireEndpoint().transportCreate(transport.toPjsipTransportType(), config)
                }
            } catch (e: Exception) {
                // A native build without TLS must not take UDP/TCP accounts down with it; TLS
                // accounts fail explicitly in createOrUpdateAccount instead of downgrading.
                if (transport != SipTransport.TLS) throw e
                Log.e(TLS_LOG_TAG, "TLS transport unavailable", e)
            } finally {
                config.delete()
            }
        }
    }

    override fun start() = requireEndpoint().libStart()

    override fun destroy() {
        val current = endpoint ?: return
        endpoint = null
        transportIds.clear()
        recorders.keys.toList().forEach { stopRecording(it) }
        calls.values.forEach { runCatching { it.hangup(voiceCallOpParam()) }; it.delete() }
        calls.clear()
        locallyHeldCallIds.clear()
        conferenceMembers.clear()
        accounts.values.forEach { it.shutdown(); it.delete() }
        accounts.clear()
        try {
            current.libDestroy()
        } finally {
            current.delete()
            sipLogWriter = null
        }
    }

    override fun createOrUpdateAccount(
        account: SipAccount,
        password: CharArray,
        callback: (NativeRegistrationEvent) -> Unit,
    ) {
        // Stored accounts predate validation changes; refuse anything that would bypass TLS.
        account.server.signalingPolicyViolation()?.let { throw SignalingPolicyException(it) }
        val tlsTransportId = if (account.server.transport == TransportProtocol.TLS) {
            checkNotNull(transportIds[SipTransport.TLS]) { "TLS transport is unavailable" }
        } else {
            null
        }
        removeAccount(account.id)
        val config = AccountConfig()
        val credential = AuthCredInfo("digest", "*", account.authenticationUsername, 0, String(password))
        val credentials = AuthCredInfoVector().apply { add(credential) }
        val proxies = StringVector()
        val srtpKeyings = IntVector().apply { add(pjmedia_srtp_keying_method.PJMEDIA_SRTP_KEYING_SDES) }
        try {
            config.idUri = "sip:${account.username}@${account.server.domain}"
            config.regConfig.apply {
                registrarUri = account.server.registrarUri.withTransport(account.server.transport)
                registerOnAdd = false
                timeoutSec = account.registrationExpirySeconds.toLong()
                retryIntervalSec = 0
                firstRetryIntervalSec = 0
                randomRetryIntervalSec = 0
                delayBeforeRefreshSec = 5
            }
            config.sipConfig.authCreds = credentials
            // Pin TLS accounts to the verified TLS transport so signaling cannot fall back.
            tlsTransportId?.let { config.sipConfig.transportId = it }
            account.server.outboundProxyUri?.let {
                proxies.add(it.withTransport(account.server.transport))
                config.sipConfig.proxies = proxies
            }
            val stunServer = account.nat.stunServer?.takeIf { it.isNotBlank() }
            if (stunServer != null) {
                val stunServers = StringVector().apply { add(stunServer) }
                try {
                    requireEndpoint().natUpdateStunServers(stunServers, false)
                } catch (_: Exception) {
                    // Best-effort: fall through with STUN disabled below if resolution fails.
                } finally {
                    stunServers.delete()
                }
            }
            config.natConfig.apply {
                iceEnabled = account.nat.iceEnabled
                // Without a resolved STUN server, ICE can only offer host candidates, which are
                // unreachable from outside the device's own NAT. Disabling STUN explicitly here
                // (rather than leaving PJSUA_STUN_USE_DEFAULT) avoids silently depending on
                // whatever another account most recently registered with natUpdateStunServers.
                sipStunUse = if (stunServer != null) pjsua_stun_use.PJSUA_STUN_USE_DEFAULT else pjsua_stun_use.PJSUA_STUN_USE_DISABLED
                mediaStunUse = if (stunServer != null) pjsua_stun_use.PJSUA_STUN_USE_DEFAULT else pjsua_stun_use.PJSUA_STUN_USE_DISABLED
                // Without STUN/ICE, advertise the address learned from REGISTER's Via
                // instead of a private device address that an external PBX cannot reach.
                // STUN/ICE keep control of their own media address selection.
                sdpNatRewriteUse = if (stunServer == null && !account.nat.iceEnabled) 1 else 0
                // RFC 5626 "SIP outbound" is PJSIP's default (and documented as a no-op
                // over UDP transports), but it still tags every Contact header with ";ob".
                // Live-verified against sysinfos.co.uk/FreeSWITCH: with ";ob" present,
                // FreeSWITCH answers every inbound call (clean INVITE/200/ACK) but never
                // transmits a single inbound RTP packet in either direction, confirmed via
                // its own RTCP (Receiver Reports only, never a Sender Report) - most likely
                // mod_sofia applying RFC 5626 flow-based NAT/routing logic to a UDP
                // registration that never asked for it. Disabling it (plain Contact, no
                // ";ob") immediately produced clean bidirectional RTP on two consecutive
                // inbound calls. This was never a problem on outgoing calls, which don't
                // carry the Contact from REGISTER.
                sipOutboundUse = 0
                // When the PBX reports the public address, replace the private-address binding in
                // the same REGISTER (expires=0) rather than leaving it until it times out
                // (PJSUA_CONTACT_REWRITE_NO_UNREG | PJSUA_CONTACT_REWRITE_ALWAYS_UPDATE).
                contactRewriteMethod = CONTACT_REWRITE_REPLACE_IN_PLACE
                turnEnabled = !account.nat.turnServer.isNullOrBlank()
                account.nat.turnServer?.let { turnServer = it }
                account.nat.turnUsername?.let { turnUserName = it }
            }
            config.mediaConfig.apply {
                // Mandatory, never optional: a "require SRTP" account must not fall back to RTP.
                srtpUse = if (account.nat.srtpEnabled) {
                    pjmedia_srtp_use.PJMEDIA_SRTP_MANDATORY
                } else {
                    pjmedia_srtp_use.PJMEDIA_SRTP_DISABLED
                }
                // SDES only (the supported mode), and only when the first signaling hop is TLS,
                // because SDES keys travel in the SDP.
                srtpSecureSignaling = SRTP_SECURE_SIGNALING_TLS_HOP
                srtpOpt.keyings = srtpKeyings
            }
            NativeAccount(account.id, account.username, account.server.domain, callback).also { native ->
                native.create(config)
                accounts[account.id] = native
            }
        } finally {
            proxies.delete()
            srtpKeyings.delete()
            credentials.delete()
            credential.delete()
            config.delete()
        }
    }

    override fun setRegistration(accountId: SipAccountId, renew: Boolean) {
        checkNotNull(accounts[accountId]) { "Native account does not exist" }.setRegistration(renew)
    }

    /**
     * PJSIP's IP-change handling: restarts the listening transports, then for each account (with
     * the default AccountIpChangeConfig) shuts the old transport, re-registers, and re-INVITEs
     * calls with PJSUA_CALL_REINIT_MEDIA | UPDATE_CONTACT | UPDATE_VIA instead of hanging up.
     */
    override fun handleIpChange() {
        checkNotNull(endpoint) { "PJSIP endpoint does not exist" }.handleIpChange(IpChangeParam())
    }

    override fun removeAccount(accountId: SipAccountId) {
        accounts.remove(accountId)?.let { it.releaseBuddy(); it.shutdown(); it.delete() }
    }

    /** PJSIP 2.17 defaults include RTT; this app implements voice calls only. */
    private fun voiceCallOpParam(): CallOpParam = CallOpParam(true).apply {
        opt.audioCount = 1
        opt.videoCount = 0
        opt.textCount = 0
    }

    override fun makeCall(
        accountId: SipAccountId,
        destination: String,
        callback: (NativeCallEvent) -> Unit,
    ): String = placeCall(accountId, destination, callback, replaces = null)

    private fun placeCall(
        accountId: SipAccountId,
        destination: String,
        callback: (NativeCallEvent) -> Unit,
        replaces: String?,
    ): String {
        val account = checkNotNull(accounts[accountId]) { "Native account does not exist" }
        val id = UUID.randomUUID().toString()
        val call = NativeCall(id, accountId, destination, CallDirection.OUTGOING, account, -1, callback)
        calls[id] = call
        val prm = voiceCallOpParam()
        val header = replaces?.let { SipHeader().apply { hName = "Replaces"; hValue = it } }
        try {
            if (header != null) {
                val option = prm.txOption
                val headers = option.headers
                headers.add(header)
                option.headers = headers
                prm.txOption = option
            }
            call.makeCall(destination, prm)
        } catch (e: Exception) {
            // The call ends at once with no INVITE; without this line nothing says why.
            Log.w("YeyoFoneCall", "call=$id makeCall rejected before signaling: ${e.message}")
            calls.remove(id)
            call.delete()
            callback(
                NativeCallEvent(
                    id,
                    accountId,
                    destination,
                    CallDirection.OUTGOING,
                    pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED,
                    0,
                    e.message?.take(120),
                ),
            )
        } finally {
            header?.delete()
            prm.delete()
        }
        return id
    }

    override fun hangupCall(callId: String) {
        val call = calls[callId] ?: return
        Log.i("YeyoFoneCall", "call=$callId localHangupRequested=true")
        if (verboseDiagnostics) call.logFinalMediaStats()
        val prm = voiceCallOpParam()
        try {
            call.hangup(prm)
        } catch (_: Exception) {
            // Best-effort: the call may already be disconnecting.
        } finally {
            prm.delete()
        }
    }

    override fun answerCall(callId: String) {
        val call = calls[callId] ?: return
        val prm = voiceCallOpParam().apply { statusCode = 200 }
        try {
            call.answer(prm)
        } catch (_: Exception) {
            // Best-effort: the call may already have been cancelled by the caller.
        } finally {
            prm.delete()
        }
    }

    override fun sendDtmf(callId: String, digit: Char) {
        val call = checkNotNull(calls[callId]) { "Native call does not exist" }
        val prm = CallSendDtmfParam().apply {
            method = pjsua_dtmf_method.PJSUA_DTMF_METHOD_RFC2833
            digits = digit.toString()
        }
        try {
            call.sendDtmf(prm)
            Log.i("YeyoFoneCall", "call=$callId dtmf=$digit method=RFC2833 sent")
        } catch (error: Exception) {
            Log.w("YeyoFoneCall", "call=$callId dtmf=$digit method=RFC2833 failed: ${error.message}")
            throw error
        } finally {
            prm.delete()
        }
    }

    override fun transferCall(callId: String, destination: String) {
        val call = checkNotNull(calls[callId]) { "Native call does not exist" }
        val prm = voiceCallOpParam()
        try {
            call.xfer(destination, prm)
        } finally {
            prm.delete()
        }
    }

    override fun attendedTransferCall(callId: String, destinationCallId: String) {
        require(callId != destinationCallId) { "Attended transfer requires two different calls" }
        val call = checkNotNull(calls[callId]) { "Native source call does not exist" }
        val destinationCall = checkNotNull(calls[destinationCallId]) { "Native destination call does not exist" }
        val prm = voiceCallOpParam()
        try {
            call.xferReplaces(destinationCall, prm)
        } finally {
            prm.delete()
        }
    }

    override fun setMuted(callId: String, muted: Boolean) {
        val call = calls[callId] ?: return
        val ep = endpoint ?: return
        val audio = runCatching { call.getAudioMedia(-1) }.getOrNull() ?: return
        if (muted) {
            ep.audDevManager().captureDevMedia.stopTransmit(audio)
        } else if (locallyHeldCallIds.contains(callId)) {
            // Held calls are deliberately detached from the sound device (see setHeld/
            // onCallMediaState) so they can't steal a consultation call's conference port.
            // Unmuting a held call must not undo that detachment.
            call.muted = muted
            call.reportMediaState()
            return
        } else {
            val devices = ep.audDevManager()
            if (!devices.sndIsActive()) {
                devices.setSndDevMode(0)
                Log.i(MEDIA_LOG_TAG, "call=$callId reopened sound device")
            }
            val playback = devices.playbackDevMedia
            val capture = devices.captureDevMedia
            // A conference port can be reused after a SIP hold. Restore neutral
            // per-port gains so a previous held/muted route cannot silence the new leg.
            audio.adjustTxLevel(1f)
            audio.adjustRxLevel(CALL_RECEIVE_GAIN)
            capture.adjustTxLevel(1f)
            playback.adjustRxLevel(1f)
            audio.startTransmit(playback)
            capture.startTransmit(audio)
            logBridge(callId, audio, capture, devices.sndIsActive())
            runCatching {
                val stat = call.getStreamStat(0)
                try {
                    Log.i(
                        MEDIA_LOG_TAG,
                        "call=$callId reattached port=${audio.portId} rtpTx=${stat.rtcp.txStat.pkt} rtpRx=${stat.rtcp.rxStat.pkt}" +
                            " rxLost=${stat.rtcp.rxStat.loss} rxDiscard=${stat.rtcp.rxStat.discard}" +
                            " jitterBufferLost=${stat.jbuf.lost} jitterBufferEmpty=${stat.jbuf.empty}",
                    )
                } finally {
                    stat.delete()
                }
            }.onFailure { Log.w(MEDIA_LOG_TAG, "call=$callId stream stats unavailable", it) }
            call.logAudioTransport()
        }
        call.muted = muted
        call.reportMediaState()
    }

    override fun setHeld(callId: String, held: Boolean) {
        val call = calls[callId] ?: return
        if (held) locallyHeldCallIds.add(callId)
        if (held) {
            // Detach while getAudioMedia() still refers to the active conference port.
            // After the hold re-INVITE PJSIP may replace it with a new inactive port,
            // making it too late to disconnect the original sound-device routes.
            endpoint?.let { ep ->
                runCatching {
                    val audio = call.getAudioMedia(-1)
                    audio.stopTransmit(ep.audDevManager().playbackDevMedia)
                    ep.audDevManager().captureDevMedia.stopTransmit(audio)
                    Log.i(MEDIA_LOG_TAG, "call=$callId pre-hold detached port=${audio.portId}")
                }.onFailure { Log.w(MEDIA_LOG_TAG, "call=$callId pre-hold detach skipped", it) }
            }
        }
        val prm = voiceCallOpParam()
        try {
            if (held) {
                call.setHold(prm)
            } else {
                prm.opt.flag = pjsua_call_flag.PJSUA_CALL_UNHOLD.toLong()
                call.reinvite(prm)
                locallyHeldCallIds.remove(callId)
            }
        } finally {
            prm.delete()
        }
    }

    override fun mergeCalls(callId: String, otherCallId: String) {
        require(callId != otherCallId) { "A conference needs two different calls" }
        checkNotNull(calls[callId]) { "Native call does not exist" }
        checkNotNull(calls[otherCallId]) { "Native call does not exist" }
        conferenceMembers.add(callId)
        conferenceMembers.add(otherCallId)
        // Resume whichever leg is held. Its media callback reattaches it to the sound device and
        // then bridges it to the others; bridge now too for legs that are already live.
        listOf(callId, otherCallId).filter { locallyHeldCallIds.contains(it) }.forEach { setHeld(it, false) }
        bridgeConference(callId)
        bridgeConference(otherCallId)
        // A recording running during the conference should also capture the people just added.
        recorders.keys.toList().forEach { refreshRecorder(it) }
    }

    override fun inputLevel(callId: String?): Float = runCatching {
        val ep = endpoint ?: return 0f
        val media = if (callId == null) ep.audDevManager().captureDevMedia else calls[callId]?.getAudioMedia(-1) ?: return 0f
        // PJSUA reports the signal level of what the port feeds the bridge on a 0..255 scale.
        (media.rxLevel.toFloat() / 255f).coerceIn(0f, 1f)
    }.getOrDefault(0f)

    override fun startRecording(callId: String, path: String) {
        checkNotNull(calls[callId]) { "Native call does not exist" }
        check(!recorders.containsKey(callId)) { "Call is already being recorded" }
        java.io.File(path).parentFile?.mkdirs()
        val recorder = AudioMediaRecorder()
        try {
            recorder.createRecorder(path)
        } catch (error: Exception) {
            recorder.delete()
            throw error
        }
        recorders[callId] = recorder
        refreshRecorder(callId)
    }

    override fun stopRecording(callId: String) {
        val recorder = recorders.remove(callId) ?: return
        val call = calls[callId]
        val ep = endpoint
        // Detach every source first; deleting the recorder is what finalizes the file.
        if (call != null) runCatching { call.getAudioMedia(-1).stopTransmit(recorder) }
        if (ep != null) runCatching { ep.audDevManager().captureDevMedia.stopTransmit(recorder) }
        recorder.delete()
    }

    /**
     * Reconnects a recording's sources to match the call's current state: the remote voice whenever
     * the call has audio, and the microphone only while the call is neither muted nor held, so
     * muted speech never ends up in the file. Safe to call repeatedly (media can change after a
     * re-INVITE, hold or resume).
     */
    private fun refreshRecorder(callId: String) {
        val recorder = recorders[callId] ?: return
        val call = calls[callId] ?: return
        val ep = endpoint ?: return
        val capture = ep.audDevManager().captureDevMedia
        runCatching { capture.stopTransmit(recorder) }
        val held = locallyHeldCallIds.contains(callId)
        runCatching { call.getAudioMedia(-1).startTransmit(recorder) }
            .onFailure { Log.w(MEDIA_LOG_TAG, "call=$callId recorder remote audio not attached", it) }
        // In a conference the recording is the whole room, not just this one caller.
        if (conferenceMembers.contains(callId)) {
            conferenceMembers.filter { it != callId }.forEach { other ->
                runCatching { calls[other]?.getAudioMedia(-1)?.startTransmit(recorder) }
            }
        }
        if (!call.muted && !held) {
            runCatching { capture.startTransmit(recorder) }
                .onFailure { Log.w(MEDIA_LOG_TAG, "call=$callId recorder microphone not attached", it) }
        }
    }

    /** Connects a call's audio both ways to every other conference member, for legs that are not held. */
    private fun bridgeConference(callId: String) {
        if (!conferenceMembers.contains(callId) || locallyHeldCallIds.contains(callId)) return
        val call = calls[callId] ?: return
        conferenceMembers.filter { it != callId && !locallyHeldCallIds.contains(it) }.forEach { otherId ->
            val other = calls[otherId] ?: return@forEach
            runCatching {
                val audio = call.getAudioMedia(-1)
                val otherAudio = other.getAudioMedia(-1)
                audio.startTransmit(otherAudio)
                otherAudio.startTransmit(audio)
                Log.i(MEDIA_LOG_TAG, "conference bridged call=$callId with=$otherId")
            }.onFailure { Log.w(MEDIA_LOG_TAG, "conference bridge skipped call=$callId with=$otherId", it) }
        }
    }

    private inner class NativeAccount(
        private val id: SipAccountId,
        private val username: String,
        private val domain: String,
        private val callback: (NativeRegistrationEvent) -> Unit,
    ) : org.pjsip.pjsua2.Account() {
        // The account's own address; the PBX delivers MESSAGEs to it to every registered device.
        private var self: Buddy? = null

        fun sendHandoff(body: String) {
            val buddy = self ?: Buddy().also { buddy ->
                val config = BuddyConfig().apply { uri = "sip:$username@$domain"; subscribe = false }
                try {
                    buddy.create(this, config)
                } finally {
                    config.delete()
                }
                self = buddy
            }
            val prm = SendInstantMessageParam().apply {
                contentType = HANDOFF_CONTENT_TYPE
                content = body
            }
            try {
                buddy.sendInstantMessage(prm)
            } finally {
                prm.delete()
            }
        }

        // One buddy per recipient extension, reused for later messages.
        private val peerBuddies = HashMap<String, Buddy>()

        fun sendPeerMessage(toUser: String, body: String) = sendTo(toUser, CONFERENCE_CONTENT_TYPE, body)

        /** Texts waiting for the PBX's answer, counted per recipient and body. */
        private val pendingTexts = HashMap<String, Int>()

        private fun takePending(key: String): Boolean = synchronized(pendingTexts) {
            val count = pendingTexts[key] ?: return false
            if (count <= 1) pendingTexts.remove(key) else pendingTexts[key] = count - 1
            true
        }

        fun sendText(toUser: String, body: String) {
            val key = "$toUser\n$body"
            synchronized(pendingTexts) { pendingTexts[key] = (pendingTexts[key] ?: 0) + 1 }
            try {
                sendTo(toUser, TEXT_CONTENT_TYPE, body)
            } catch (error: Throwable) {
                takePending(key)
                throw error
            }
        }

        fun sendTo(toUser: String, contentType: String, body: String) {
            val buddy = peerBuddies.getOrPut(toUser) {
                Buddy().also { buddy ->
                    val config = BuddyConfig().apply { uri = "sip:$toUser@$domain"; subscribe = false }
                    try {
                        buddy.create(this, config)
                    } finally {
                        config.delete()
                    }
                }
            }
            val prm = SendInstantMessageParam().apply {
                this.contentType = contentType
                content = body
            }
            try {
                buddy.sendInstantMessage(prm)
            } finally {
                prm.delete()
            }
        }

        override fun onInstantMessageStatus(prm: OnInstantMessageStatusParam) {
            val to = Regex("sips?:([^@;>\\s]+)@", RegexOption.IGNORE_CASE).find(prm.toUri.orEmpty())?.groupValues?.get(1) ?: return
            val body = prm.msgBody ?: return
            val key = "$to\n$body"
            // Only texts this app sent; roster and handoff messages share this callback.
            if (!takePending(key)) return
            Log.i(SIP_LOG_TAG, "text answered: ${prm.code} ${prm.reason}")
            textDeliveryCallback?.invoke(TextDelivery(id, to, body, prm.code in 200..299, prm.code))
        }

        fun releaseBuddy() {
            self?.delete()
            self = null
            peerBuddies.values.forEach { runCatching { it.delete() } }
            peerBuddies.clear()
        }

        // Keeps call-handoff messages from this account's own address; other messages are ignored.
        override fun onInstantMessage(prm: OnInstantMessageParam) {
            if (prm.contentType.equals(RECEIPT_CONTENT_TYPE, ignoreCase = true)) {
                val body = prm.msgBody ?: return
                if (body.isEmpty() || body.toByteArray().size > TEXT_MAX_BYTES) return
                val from = Regex("sips?:([^@;>\\s]+)@([^;>:\\s]+)", RegexOption.IGNORE_CASE).find(prm.fromUri.orEmpty()) ?: return
                if (!from.groupValues[2].equals(domain, ignoreCase = true)) return
                textReceiptCallback?.invoke(TextReceipt(id, from.groupValues[1], body))
                return
            }
            if (prm.contentType.orEmpty().startsWith(TEXT_CONTENT_TYPE, ignoreCase = true)) {
                val body = prm.msgBody ?: return
                if (body.isEmpty() || body.toByteArray().size > TEXT_MAX_BYTES) return
                val from = Regex("sips?:([^@;>\\s]+)@([^;>:\\s]+)", RegexOption.IGNORE_CASE).find(prm.fromUri.orEmpty()) ?: return
                // Only people on this account's own domain can message it.
                if (!from.groupValues[2].equals(domain, ignoreCase = true)) return
                textCallback?.invoke(IncomingText(id, from.groupValues[1], body))
                return
            }
            if (prm.contentType.equals(CONFERENCE_CONTENT_TYPE, ignoreCase = true)) {
                val body = prm.msgBody ?: return
                if (body.isEmpty() || body.toByteArray().size > HANDOFF_MAX_BYTES) return
                val from = Regex("sips?:([^@;>\\s]+)@([^;>:\\s]+)", RegexOption.IGNORE_CASE).find(prm.fromUri.orEmpty()) ?: return
                // Only people on this account's own domain can send conference messages.
                if (!from.groupValues[2].equals(domain, ignoreCase = true)) return
                peerMessageCallback?.invoke(PeerMessage(id, from.groupValues[1], body))
                return
            }
            val listener = handoffCallback ?: return
            if (!prm.contentType.equals(HANDOFF_CONTENT_TYPE, ignoreCase = true)) return
            val body = prm.msgBody ?: return
            if (body.isEmpty() || body.toByteArray().size > HANDOFF_MAX_BYTES) return
            val sender = Regex("sips?:([^@;>\\s]+)@([^;>:\\s]+)", RegexOption.IGNORE_CASE).find(prm.fromUri.orEmpty())
            if (sender == null ||
                !sender.groupValues[1].equals(username, ignoreCase = true) ||
                !sender.groupValues[2].equals(domain, ignoreCase = true)
            ) return
            listener(HandoffMessage(id, body))
        }
        override fun onRegState(prm: OnRegStateParam) {
            // Status code and reason only: no URIs, usernames or credentials (SEC-08).
            Log.i(REGISTRATION_LOG_TAG, "account=${id.value} code=${prm.code} reason=${prm.reason?.take(60)}")
            callback(
                NativeRegistrationEvent(
                    id,
                    prm.code.takeIf { it > 0 },
                    prm.reason?.replace(Regex("[\\r\\n]"), " ")?.take(120),
                    prm.expiration,
                ),
            )
        }

        override fun onIncomingCall(prm: OnIncomingCallParam) {
            val listener = callEventCallback
            if (listener == null) {
                val call = org.pjsip.pjsua2.Call(this, prm.callId)
                val op = voiceCallOpParam().apply { statusCode = 486 }
                try {
                    call.hangup(op)
                } catch (_: Exception) {
                    // Best-effort rejection when no one is listening for incoming calls.
                } finally {
                    op.delete()
                    call.delete()
                }
                return
            }
            val callId = UUID.randomUUID().toString()
            val call = NativeCall(callId, id, "", CallDirection.INCOMING, this, prm.callId, listener)
            call.relayCallId = runCatching { relayCallIdFromInvite(prm.rdata.wholeMsg) }.getOrNull()
            calls[callId] = call
            runCatching { call.getInfo().remoteUri }.getOrNull()?.let { call.remoteUri = it }
            val ringing = voiceCallOpParam().apply { statusCode = 180 }
            try {
                call.answer(ringing)
            } catch (_: Exception) {
                // Best-effort: proceed even if the provisional response could not be sent.
            } finally {
                ringing.delete()
            }
            call.reportState()
        }
    }

    private inner class NativeCall(
        private val id: String,
        private val accountId: SipAccountId,
        var remoteUri: String,
        private val direction: CallDirection,
        account: NativeAccount,
        nativeCallId: Int,
        private val callback: (NativeCallEvent) -> Unit,
    ) : org.pjsip.pjsua2.Call(account, nativeCallId) {
        var muted: Boolean = false
        var relayCallId: String? = null
        private var endedElsewhere = false

        /** Records dialog identifiers and "Call completed elsewhere" from a received message. */
        fun observe(event: SipEvent) {
            val message = event.receivedMessage() ?: return
            if (completedElsewhere(message)) endedElsewhere = true
            dialogFromReceived(message)?.let { callDialogs[id] = it }
        }

        fun reportState() {
            val info = runCatching { getInfo() }.getOrNull()
            val invState = info?.state ?: pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED
            // Numeric signaling details only: never log peer URIs or SIP message bodies.
            Log.i("YeyoFoneCall", "call=$id direction=$direction state=$invState code=${info?.lastStatusCode ?: 0}")
            callback(
                NativeCallEvent(
                    id,
                    accountId,
                    remoteUri,
                    direction,
                    invState,
                    info?.lastStatusCode ?: 0,
                    info?.lastReason?.replace(Regex("[\\r\\n]"), " ")?.take(120),
                    relayCallId,
                    endedElsewhere,
                ),
            )
            if (invState == pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED) {
                callDialogs.remove(id)
                calls.remove(id)
                locallyHeldCallIds.remove(id)
                conferenceMembers.remove(id)
                if (conferenceMembers.size < 2) conferenceMembers.clear()
                stopRecording(id)
                delete()
            }
        }

        override fun onCallState(prm: OnCallStateParam) {
            observe(prm.e)
            reportState()
        }

        override fun onCallTsxState(prm: OnCallTsxStateParam) {
            observe(prm.e)
            if (!verboseDiagnostics) return
            val event = prm.e.body.tsxState
            val transaction = event.tsx
            Log.i(
                "YeyoFoneCall",
                "call=$id method=${transaction.method} role=${transaction.role} " +
                    "state=${transaction.state} code=${transaction.statusCode} event=${event.type}",
            )
            if (transaction.method == "BYE" && event.type == pjsip_event_id_e.PJSIP_EVENT_RX_MSG) {
                val causes = sipReasonCauses(event.src.rdata.wholeMsg)
                Log.i("YeyoFoneCall", "call=$id remoteHangup=true causes=${causes.ifEmpty { "unspecified" }}")
                // Still inside the dialog, so the media session is alive and its counters readable.
                logFinalMediaStats()
            }
        }

        override fun onCallTransferStatus(prm: OnCallTransferStatusParam) {
            transferEventCallback?.invoke(
                NativeTransferEvent(
                    callId = id,
                    statusCode = prm.statusCode,
                    safeReason = prm.reason?.replace(Regex("[\\r\\n]"), " ")?.take(120),
                    final = prm.finalNotify,
                ),
            )
        }

        override fun onCallMediaState(prm: OnCallMediaStateParam) {
            val info = runCatching { getInfo() }.getOrNull() ?: return
            val hasActiveAudio = info.media.any {
                it.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                    it.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE
            }
            val locallyHeld = info.media.any { it.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_LOCAL_HOLD } ||
                locallyHeldCallIds.contains(id)
            val isOnHold = locallyHeld || info.media.any {
                it.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_REMOTE_HOLD
            }
            val ep = endpoint ?: return
            if (Log.isLoggable(MEDIA_LOG_TAG, Log.DEBUG)) {
                // Gated: building this string and logAudioTransport()'s extra native round-trips
                // run on every media transition on the PJSIP signaling thread, not just once, so
                // this must stay off unless someone has explicitly enabled debug logging for the
                // tag (adb shell setprop log.tag.YeyoFoneMedia DEBUG).
                Log.d(
                    MEDIA_LOG_TAG,
                    "call=$id media=${info.media.joinToString { "${it.index}:${it.type}:${it.dir}:${it.status}" }} activePorts=${ep.mediaActivePorts()} localHeld=$locallyHeld",
                )
                logAudioTransport()
            }
            // A held call can emit a delayed ACTIVE media callback while its
            // re-INVITE is settling. Never reconnect that leg to the sound
            // device, or it can steal the consultation call's conference port.
            if (hasActiveAudio && !locallyHeld) {
                runCatching {
                    val audio = getAudioMedia(-1)
                    audio.adjustTxLevel(1f)
                    audio.adjustRxLevel(CALL_RECEIVE_GAIN)
                    audio.startTransmit(ep.audDevManager().playbackDevMedia)
                    if (!muted) ep.audDevManager().captureDevMedia.startTransmit(audio)
                    Log.i(MEDIA_LOG_TAG, "call=$id attached port=${audio.portId}")
                }.onFailure { Log.e(MEDIA_LOG_TAG, "call=$id attach failed", it) }
                bridgeConference(id)
            } else if (isOnHold) {
                // PJSIP's conference connections survive a SIP hold unless explicitly detached.
                // Leaving the held call connected can consume the sound device while a consultation
                // call is active, producing silence on the new leg.
                runCatching {
                    val audio = getAudioMedia(-1)
                    audio.stopTransmit(ep.audDevManager().playbackDevMedia)
                    ep.audDevManager().captureDevMedia.stopTransmit(audio)
                    Log.i(MEDIA_LOG_TAG, "call=$id detached port=${audio.portId}")
                }.onFailure { Log.w(MEDIA_LOG_TAG, "call=$id detach skipped", it) }
            } else {
                // NONE/ERROR are ambiguous, possibly-transient statuses (e.g. mid codec/ICE
                // renegotiation) rather than a deliberate hold - leave existing routing untouched
                // rather than risk a permanent detach with no later callback to reattach it.
                Log.w(MEDIA_LOG_TAG, "call=$id media status is neither active nor on hold; routing left unchanged")
            }
            reportMediaState(locallyHeld)
        }

        fun reportMediaState(held: Boolean? = null) {
            val localHold = held ?: runCatching {
                getInfo().media.any { it.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_LOCAL_HOLD }
            }.getOrDefault(false)
            mediaEventCallback?.invoke(NativeMediaEvent(id, muted, localHold))
            refreshRecorder(id)
        }

        /**
         * One line of hard RTP evidence per call, emitted as the call tears down: whether packets
         * actually left and arrived, and which source they arrived from. Without it a silent call
         * cannot be told apart from a call whose media never reached the network.
         */
        fun logFinalMediaStats() {
            runCatching {
                val stat = getStreamStat(0)
                val transport = getMedTransportInfo(0)
                try {
                    Log.i(
                        MEDIA_LOG_TAG,
                        "call=$id direction=$direction rtpTx=${stat.rtcp.txStat.pkt} rtpRx=${stat.rtcp.rxStat.pkt} " +
                            "rxLoss=${stat.rtcp.rxStat.loss} rxDiscard=${stat.rtcp.rxStat.discard} " +
                            "jbufEmpty=${stat.jbuf.avgBurst} sourceRtp=${transport.srcRtpName}",
                    )
                } finally {
                    transport.delete()
                    stat.delete()
                }
            }.onFailure { Log.w(MEDIA_LOG_TAG, "call=$id final media stats unavailable", it) }
        }

        fun logAudioTransport() {
            runCatching {
                val stream = getStreamInfo(0)
                val transport = getMedTransportInfo(0)
                try {
                    Log.i(
                        MEDIA_LOG_TAG,
                        mediaTransportLogLine(
                            id,
                            "${stream.codecName}/${stream.codecClockRate}",
                            stream.proto and pjmedia_tp_proto.PJMEDIA_TP_PROFILE_SRTP != 0,
                            if (verboseDiagnostics) {
                                MediaAddresses(transport.localRtpName, stream.remoteRtpAddress, transport.srcRtpName)
                            } else {
                                null
                            },
                        ),
                    )
                } finally {
                    transport.delete()
                    stream.delete()
                }
            }.onFailure { Log.w(MEDIA_LOG_TAG, "call=$id transport info unavailable", it) }
        }
    }

    private fun requireEndpoint(): Endpoint = checkNotNull(endpoint) { "PJSIP endpoint is not created" }

    private fun logBridge(callId: String, audio: org.pjsip.pjsua2.AudioMedia, capture: org.pjsip.pjsua2.AudioMedia, active: Boolean) {
        runCatching {
            val callPort = audio.portInfo
            val capturePort = capture.portInfo
            try {
                Log.i(
                    MEDIA_LOG_TAG,
                    "call=$callId sndActive=$active callPort=${callPort.portId}->${callPort.listeners.joinToString()} " +
                        "capturePort=${capturePort.portId}->${capturePort.listeners.joinToString()} " +
                        "callRxLevel=${audio.rxLevel} callTxLevel=${audio.txLevel} " +
                        "captureRxLevel=${capture.rxLevel} captureTxLevel=${capture.txLevel}",
                )
            } finally {
                callPort.delete()
                capturePort.delete()
            }
        }.onFailure { Log.w(MEDIA_LOG_TAG, "call=$callId bridge info unavailable", it) }
    }

    /** Surfaces TLS handshake and certificate-verification outcomes without peer identities. */
    private class TransportLoggingEndpoint : Endpoint() {
        override fun onTransportState(prm: OnTransportStateParam) {
            if (!prm.type.startsWith("TLS", ignoreCase = true)) return
            val tls = prm.tlsInfo
            val state = when (prm.state) {
                pjsip_transport_state.PJSIP_TP_STATE_CONNECTED -> "connected"
                pjsip_transport_state.PJSIP_TP_STATE_DISCONNECTED -> "disconnected"
                else -> return
            }
            Log.i(
                TLS_LOG_TAG,
                "state=$state established=${tls.established} cipher=${tls.cipherName} " +
                    "verifyStatus=0x${tls.verifyStatus.toString(16)} lastError=${prm.lastError}",
            )
        }
    }

    private object NativeLibrary {
        init {
            System.loadLibrary("pjsua2")
        }

        fun load() = Unit
    }
}

/**
 * Reads the PBX adapter's `X-Yeyo-Call-ID` header from a raw INVITE. Only the header section is
 * searched; a missing, repeated or malformed header yields null. The value only correlates relay
 * pushes with this call and is never treated as authentication.
 */
/** The SIP message a call event received, if any. */
private fun SipEvent.receivedMessage(): String? = runCatching {
    when (type) {
        pjsip_event_id_e.PJSIP_EVENT_TSX_STATE ->
            body.tsxState.takeIf { it.type == pjsip_event_id_e.PJSIP_EVENT_RX_MSG }?.src?.rdata?.wholeMsg
        pjsip_event_id_e.PJSIP_EVENT_RX_MSG -> body.rxMsg.rdata.wholeMsg
        else -> null
    }
}.getOrNull()?.takeIf { it.isNotEmpty() }

internal fun relayCallIdFromInvite(message: String): String? {
    val headerSection = message.replace("\r\n", "\n").substringBefore("\n\n")
    val values = headerSection.lineSequence().drop(1).mapNotNull { line ->
        val name = line.substringBefore(':', "").trim()
        if (name.equals(RELAY_CALL_ID_HEADER, ignoreCase = true)) line.substringAfter(':').trim() else null
    }.toList()
    return values.singleOrNull()?.takeIf { RELAY_ID_PATTERN.matches(it) }
}

private const val RELAY_CALL_ID_HEADER = "X-Yeyo-Call-ID"
private val RELAY_ID_PATTERN = Regex("^[A-Za-z0-9_.@+-]{1,128}$")

/** Only standardized numeric causes are safe to log; reason text can contain peer identities. */
internal fun sipReasonCauses(message: String): String =
    message.replace("\r\n", "\n").substringBefore("\n\n")
        .lineSequence().drop(1)
        .filter { it.substringBefore(':').trim().equals("Reason", ignoreCase = true) }
        .flatMap { it.substringAfter(':').split(',').asSequence() }
        .mapNotNull { reason ->
            Regex("^\\s*(SIP|Q\\.850)\\s*;\\s*cause\\s*=\\s*(\\d{1,3})(?=\\s*(?:;|$))", RegexOption.IGNORE_CASE)
                .find(reason)?.let { "${it.groupValues[1].uppercase()}:${it.groupValues[2].toInt()}" }
        }.joinToString(",")

internal fun SipTransport.toPjsipTransportType(): Int = when (this) {
    SipTransport.UDP -> pjsip_transport_type_e.PJSIP_TRANSPORT_UDP
    SipTransport.TCP -> pjsip_transport_type_e.PJSIP_TRANSPORT_TCP
    SipTransport.TLS -> pjsip_transport_type_e.PJSIP_TRANSPORT_TLS
}

private fun String.withTransport(transport: TransportProtocol): String {
    if (contains(";transport=", ignoreCase = true)) return this
    return "$this;transport=${transport.name.lowercase()}"
}

private const val MEDIA_LOG_TAG = "YeyoFoneMedia"

/** RTP endpoints of a call; network identifiers, logged only with verbose diagnostics. */
internal data class MediaAddresses(val localRtp: String, val remoteRtp: String, val sourceRtp: String)

/** Media summary for logs (SEC-08): addresses are included only when explicitly provided. */
internal fun mediaTransportLogLine(callId: String, codec: String, srtp: Boolean, addresses: MediaAddresses?): String =
    buildString {
        append("call=").append(callId).append(" codec=").append(codec).append(" srtp=").append(srtp)
        if (addresses != null) {
            append(" localRtp=").append(addresses.localRtp)
            append(" remoteRtp=").append(addresses.remoteRtp)
            append(" sourceRtp=").append(addresses.sourceRtp)
        }
    }
private const val TLS_LOG_TAG = "YeyoFoneTls"
// pjsua_acc_config.srtp_secure_signaling: 1 = require TLS on the first hop (2 would demand sips:).
private const val SRTP_SECURE_SIGNALING_TLS_HOP = 1
private const val REGISTRATION_LOG_TAG = "YeyoFoneRegistration"
private const val SIP_LOG_TAG = "YeyoFoneSip"
private const val SIP_TRACE_LOG_TAG = "YeyoFoneSipTrace"

/** PJSUA_CONTACT_REWRITE_NO_UNREG (2) | PJSUA_CONTACT_REWRITE_ALWAYS_UPDATE (4). */
private const val CONTACT_REWRITE_REPLACE_IN_PLACE = 6
