package com.yeyofone.app.diagnostics

import java.time.Instant

/** One account as support needs to see it: no password, authentication name or display name. */
data class ReportAccount(
    val identity: String,
    val transport: String,
    val port: Int,
    val encryption: String,
    val srtp: Boolean,
    val ice: Boolean,
    val enabled: Boolean,
    val diagnosis: Diagnosis,
)

/**
 * A plain-text summary a person can send to whoever supports them. It is always in English with fixed
 * words, so it reads the same whatever language the app is shown in. It names the extension and server
 * (support needs both) but never a password, and the note at the top says so.
 */
fun buildDiagnosticsReport(
    generatedAt: Instant,
    app: String,
    system: String,
    device: String,
    network: String,
    microphone: String,
    audioOutput: String,
    accounts: List<ReportAccount>,
    codecs: List<String>,
): String = buildString {
    appendLine("YeyoFone diagnostics")
    appendLine("Contains your extension and server address, no passwords.")
    appendLine("Generated: $generatedAt")
    appendLine("App: $app")
    appendLine("System: $system")
    appendLine("Device: $device")
    appendLine("Network: $network")
    appendLine("Microphone: $microphone")
    appendLine("Audio output: $audioOutput")
    appendLine("Accounts: ${accounts.size}")
    accounts.forEach { account ->
        val status = account.diagnosis.cause.code + (account.diagnosis.code?.let { " (SIP $it)" } ?: "")
        appendLine(
            "- ${account.identity} | ${account.transport} port ${account.port} | encryption ${account.encryption}" +
                " | srtp ${if (account.srtp) "on" else "off"} | ice ${if (account.ice) "on" else "off"}" +
                " | ${if (account.enabled) "enabled" else "disabled"} | registration: $status",
        )
    }
    append("Audio codecs: ${codecs.ifEmpty { listOf("not available") }.joinToString(", ")}")
}
