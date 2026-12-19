package com.yeyofone.core.voip.nexacore.android

import com.nexacore.AccountConfiguration
import com.nexacore.AccountId
import com.nexacore.AccountSnapshot
import com.nexacore.AccountTransport
import com.nexacore.CallId
import com.nexacore.CallSnapshot
import com.nexacore.EngineEvent
import com.nexacore.OperationId
import com.nexacore.SrtpMode
import com.nexacore.TlsFailure
import com.yeyofone.core.voip.nexacore.NcAccountConfiguration
import com.yeyofone.core.voip.nexacore.NcAccountRef
import com.yeyofone.core.voip.nexacore.NcAccountSnapshot
import com.yeyofone.core.voip.nexacore.NcCallOutcome
import com.yeyofone.core.voip.nexacore.NcCallRef
import com.yeyofone.core.voip.nexacore.NcCallSnapshot
import com.yeyofone.core.voip.nexacore.NcCallState
import com.yeyofone.core.voip.nexacore.NcCapabilities
import com.yeyofone.core.voip.nexacore.NcEvent
import com.yeyofone.core.voip.nexacore.NcEventKind
import com.yeyofone.core.voip.nexacore.NcOperationRef
import com.yeyofone.core.voip.nexacore.NcRegistrationFailure
import com.yeyofone.core.voip.nexacore.NcRegistrationState
import com.yeyofone.core.voip.nexacore.NcTlsFailure
import com.yeyofone.core.voip.nexacore.NcTransport

/**
 * Pure translations between the SDK's types and the adapter's. SDK enums are matched by name, never by integer code, so a
 * renumbered or extended SDK enum cannot silently turn into a different adapter value: an unknown name becomes the adapter's
 * explicit UNKNOWN (OTHER for a TLS failure, UNRECOGNISED for a transfer), which the adapter treats as "do not act".
 */
internal inline fun <reified T : Enum<T>> Enum<*>.mapByName(fallback: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: fallback

// NC_CAPABILITY_* bits of include/nexacore/nc_engine.h.
private const val CAPABILITY_TURN = 8192L
private const val CAPABILITY_RECOVERY_POLICY = 32768L
private const val CAPABILITY_CONCURRENT_CALLS = 1L shl 24
private const val CAPABILITY_CALL_TRANSFER = 1L shl 25
private const val CAPABILITY_SIP_TLS = 1L shl 26
private const val CAPABILITY_SRTP = 1L shl 27
private const val CAPABILITY_TLS_PINNING = 1L shl 28
private const val CAPABILITY_CALL_HANDOFF = 1L shl 29

internal fun capabilitiesOf(bits: Long) = NcCapabilities(
    tls = bits and CAPABILITY_SIP_TLS != 0L,
    srtp = bits and CAPABILITY_SRTP != 0L,
    tlsPinning = bits and CAPABILITY_TLS_PINNING != 0L,
    callTransfer = bits and CAPABILITY_CALL_TRANSFER != 0L,
    concurrentCalls = bits and CAPABILITY_CONCURRENT_CALLS != 0L,
    callHandoff = bits and CAPABILITY_CALL_HANDOFF != 0L,
    turn = bits and CAPABILITY_TURN != 0L,
)

internal fun supportsRecovery(bits: Long) = bits and CAPABILITY_RECOVERY_POLICY != 0L

internal fun AccountId.toNc() = NcAccountRef(engineScope, generation, slot)
internal fun NcAccountRef.toSdk() = AccountId(scope, generation, slot)
internal fun CallId.toNc() = NcCallRef(engineScope, generation, slot)
internal fun NcCallRef.toSdk() = CallId(scope, generation, slot)
internal fun OperationId.toNc() = NcOperationRef(engineScope, sequence)
internal fun NcOperationRef.toSdk() = OperationId(scope, sequence)

internal fun AccountSnapshot.toNc() = NcAccountSnapshot(
    account.toNc(),
    registrationState.mapByName(NcRegistrationState.UNKNOWN),
    failureReason.mapByName(NcRegistrationFailure.UNKNOWN),
)

internal fun CallSnapshot.toNc() = NcCallSnapshot(
    state = callState.mapByName(NcCallState.UNKNOWN),
    outcome = callOutcome.mapByName(NcCallOutcome.UNKNOWN),
    account = account.toNc(),
    remoteParty = remoteParty,
    locallyHeld = locallyHeld,
    muted = muted,
    secure = secure,
)

internal fun TlsFailure.toNc(): NcTlsFailure = mapByName(NcTlsFailure.OTHER)

/** NC_EVENT_* of nc_control.h (the SDK exposes them only as integers); an unlisted kind is [NcEventKind.OTHER], which the adapter ignores. */
internal fun eventKindOf(code: Int): NcEventKind = when (code) {
    1 -> NcEventKind.ENGINE_STATE
    2 -> NcEventKind.OPERATION_COMPLETED
    3 -> NcEventKind.ACCOUNT_CHANGED
    4 -> NcEventKind.CALL_CHANGED
    5 -> NcEventKind.CALL_ENDED
    6 -> NcEventKind.CALL_DTMF
    7 -> NcEventKind.CALL_TRANSFER
    8 -> NcEventKind.MESSAGE_RECEIVED
    else -> NcEventKind.OTHER
}

internal fun EngineEvent.toNc() = NcEvent(revision, eventKindOf(kind), account?.toNc(), call?.toNc())

internal fun NcTransport.toSdk(): AccountTransport = mapByName(AccountTransport.UDP).also {
    check(it.name == name) { "transport has no SDK counterpart" }   // Never a silent downgrade to UDP.
}

/** The SDK's account settings. Keepalive stays at the SDK default; nothing here logs or keeps the secrets. */
internal fun NcAccountConfiguration.toSdk() = AccountConfiguration(
    domain = domain,
    username = username,
    password = password,
    authUsername = authUsername,
    registrarHost = registrarHost,
    userAgent = userAgent,
    stunServer = stunServer,
    registrarPort = registrarPort,
    ice = iceMode,
    registerExpirySeconds = registerExpirySeconds,
    transport = transport.toSdk(),
    turnServer = turnServer,
    turnUsername = turnUsername,
    turnPassword = turnPassword,
    tlsTrustAnchors = tlsTrustAnchorsPem,
    tlsServerName = tlsServerName,
    srtp = if (srtpRequired) SrtpMode.REQUIRED else SrtpMode.OFF,
)
