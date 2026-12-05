package com.yeyofone.app

import com.yeyofone.core.model.TransportProtocol
import org.json.JSONObject

/** A draft for review. The QR never supplies the account password. */
data class ScannedSipAccount(
    val displayName: String, val username: String, val domain: String,
    val registrar: String, val port: Int, val transport: TransportProtocol, val requiredSRTP: Boolean,
) {
    companion object {
        private val user = Regex("[A-Za-z0-9_.+~-]{1,128}")
        private val label = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
        private val address = Regex("(sips?):([^@;:]+)@([^:;]+)(?::([0-9]{1,5}))?(?:;transport=(udp|tcp|tls))?", RegexOption.IGNORE_CASE)
        private val route = Regex("(sips?):([^:;]+)(?::([0-9]{1,5}))?(?:;transport=(udp|tcp|tls))?", RegexOption.IGNORE_CASE)
        private fun validHost(value: String) = value.length in 1..253 && value.split('.').all(label::matches)

        fun parse(raw: String): ScannedSipAccount? = runCatching {
            require(raw.length <= 4096)
            val text = raw.trim()
            val fields = if (text.startsWith("{")) JSONObject(text) else {
                val (scheme, username, host, port, transport) = address.matchEntire(text)!!.destructured
                val tls = scheme.equals("sips", true)
                require(!tls || transport.isEmpty() || transport.equals("tls", true))
                JSONObject().put("version", 1).put("username", username).put("domain", host)
                    .put("transport", transport.ifEmpty { if (tls) "TLS" else "UDP" }.uppercase())
                    .apply { if (port.isNotEmpty()) put("port", port.toInt()) }
            }
            require(fields.get("version") == 1)
            fun string(key: String, fallback: String) = if (fields.has(key)) fields.get(key) as String else fallback
            val username = fields.getString("username")
            val domain = fields.getString("domain")
            require(fields.get("username") is String && fields.get("domain") is String &&
                user.matches(username) && validHost(domain))
            val name = string("displayName", username)
            require(name.isNotBlank() && name.length <= 128 && name.none(Char::isISOControl))
            val transport = TransportProtocol.valueOf(string("transport", "UDP").uppercase())
            val port = if (fields.has("port")) fields.get("port") as Int else if (transport == TransportProtocol.TLS) 5061 else 5060
            require(port in 1..65535)
            val registrar = string("registrar", "")
            if (registrar.isNotEmpty()) {
                val (scheme, host, rp, rt) = route.matchEntire(registrar)!!.destructured
                require(validHost(host) && (rp.isEmpty() || rp.toInt() in 1..65535) &&
                    (!scheme.equals("sips", true) || transport == TransportProtocol.TLS) &&
                    (rt.isEmpty() || rt.equals(transport.name, true)))
            }
            val srtp = string("srtp", if (transport == TransportProtocol.TLS) "REQUIRED" else "DISABLED")
            require(srtp == "DISABLED" || (srtp == "REQUIRED" && transport == TransportProtocol.TLS))
            ScannedSipAccount(name, username, domain, registrar, port, transport, srtp == "REQUIRED")
        }.getOrNull()
    }
}
