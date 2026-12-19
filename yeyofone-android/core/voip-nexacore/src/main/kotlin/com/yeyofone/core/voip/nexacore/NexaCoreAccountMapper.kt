package com.yeyofone.core.voip.nexacore

import com.yeyofone.core.model.SignalingPolicyException
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.TransportProtocol
import com.yeyofone.core.model.VoipError
import com.yeyofone.core.model.signalingPolicyViolation
import com.yeyofone.core.model.srtpPolicyViolation
import com.yeyofone.core.voip.VoipException

/** What the adapter needs from the app beyond the account itself. */
class NexaCoreAccountInputs(
    val userAgent: String = "YeyoFone Android",
    /** PEM trust anchors for TLS; empty means the engine's own system store. Never a downgrade: TLS always verifies. */
    val trustAnchorsPem: () -> String = { "" },
    /** The TURN password of an account, if the app holds one. The account model carries only the TURN user name. */
    val turnPassword: (com.yeyofone.core.model.SipAccountId) -> String? = { null },
)

/**
 * Maps a YeyoFone account to NexaCore account settings. It fails closed: anything the engine cannot honour
 * is rejected with a [VoipException] or [SignalingPolicyException]; nothing is dropped or downgraded
 * (no UDP when TLS was asked for, no plain media when SRTP was asked for, no ignored proxy or URI parameter).
 */
internal object NexaCoreAccountMapper {
    fun map(account: SipAccount, password: CharArray, capabilities: NcCapabilities, inputs: NexaCoreAccountInputs): NcAccountConfiguration {
        val server = account.server
        server.signalingPolicyViolation()?.let { throw SignalingPolicyException(it) }
        srtpPolicyViolation(server.transport, account.nat)?.let { throw SignalingPolicyException(it) }

        if (!server.outboundProxyUri.isNullOrBlank()) {
            throw VoipException(VoipError.InvalidConfiguration("An outbound proxy is not supported by NexaCore"))
        }
        val registrar = parseRegistrar(server.registrarUri, server.transport)
        if (registrar.port != null && registrar.port != server.port) {
            throw VoipException(VoipError.InvalidConfiguration("Registrar port conflicts with the account port"))
        }

        val transport = when (server.transport) {
            TransportProtocol.UDP -> NcTransport.UDP
            TransportProtocol.TCP -> NcTransport.TCP
            TransportProtocol.TLS -> NcTransport.TLS
        }
        if (transport == NcTransport.TLS && !capabilities.tls) {
            throw VoipException(VoipError.Tls("TLS is unavailable in this NexaCore build"))
        }
        val srtp = account.nat.srtpEnabled
        if (srtp && !capabilities.srtp) {
            throw VoipException(VoipError.Tls("TLS with SRTP is unavailable in this NexaCore build"))
        }

        val turn = account.nat.turnServer?.trim().orEmpty()
        var turnUser = ""
        var turnPassword = ""
        if (turn.isNotEmpty()) {
            if (!capabilities.turn) throw VoipException(VoipError.InvalidConfiguration("TURN is not supported by this NexaCore build"))
            turnUser = account.nat.turnUsername.orEmpty()
            turnPassword = inputs.turnPassword(account.id).orEmpty()
            if (turnUser.isEmpty() || turnPassword.isEmpty()) {
                throw VoipException(VoipError.InvalidConfiguration("TURN credentials are unavailable"))
            }
        }

        return NcAccountConfiguration(
            domain = server.domain,
            username = account.username,
            password = String(password),
            authUsername = account.authenticationUsername,
            registrarHost = registrar.host,
            registrarPort = server.port,
            userAgent = inputs.userAgent,
            stunServer = account.nat.stunServer?.trim().orEmpty(),
            // True must offer ICE on outgoing calls, not only answer it; false turns it off.
            iceMode = if (account.nat.iceEnabled) ICE_OFFER else ICE_OFF,
            registerExpirySeconds = account.registrationExpirySeconds,
            transport = transport,
            turnServer = turn,
            turnUsername = turnUser,
            turnPassword = turnPassword,
            tlsTrustAnchorsPem = if (transport == NcTransport.TLS) inputs.trustAnchorsPem() else "",
            tlsServerName = "",
            srtpRequired = srtp,
        )
    }

    internal data class Registrar(val host: String, val port: Int?)

    /** Strict: `sip:host[:port]` or `sips:host[:port]`, optionally with `;transport=<the account's transport>`. Anything else is refused. */
    internal fun parseRegistrar(uri: String, transport: TransportProtocol): Registrar {
        val match = REGISTRAR.matchEntire(uri.trim())
            ?: throw VoipException(VoipError.InvalidConfiguration("Registrar address is not a plain SIP host"))
        val (scheme, host, port, params) = match.destructured
        if (scheme.equals("sips", ignoreCase = true) && transport != TransportProtocol.TLS) {
            throw VoipException(VoipError.InvalidConfiguration("A sips registrar needs TLS"))
        }
        params.split(';').filter { it.isNotEmpty() }.forEach { parameter ->
            val name = parameter.substringBefore('=').lowercase()
            val value = parameter.substringAfter('=', "").lowercase()
            if (name != "transport" || value != transport.name.lowercase()) {
                throw VoipException(VoipError.InvalidConfiguration("Unsupported registrar parameter"))
            }
        }
        val parsedPort = port.takeIf { it.isNotEmpty() }?.toIntOrNull()
        if (port.isNotEmpty() && (parsedPort == null || parsedPort !in 1..65535)) {
            throw VoipException(VoipError.InvalidConfiguration("Registrar port is invalid"))
        }
        return Registrar(host, parsedPort)
    }

    private val REGISTRAR = Regex("^(sips?):([A-Za-z0-9._-]{1,253})(?::(\\d{1,5}))?((?:;[A-Za-z0-9=._-]+)*)$", RegexOption.IGNORE_CASE)
    private const val ICE_OFF = 1
    private const val ICE_OFFER = 2
}
