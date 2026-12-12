package com.yeyofone.app.diagnostics

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiagnosticsReportTest {
    private val account = ReportAccount(
        identity = "1001@sysinfos.co.uk", transport = "UDP", port = 5060, encryption = "optional",
        srtp = false, ice = false, enabled = true, diagnosis = Diagnosis(Cause.WORKING),
    )

    private fun report(accounts: List<ReportAccount>, codecs: List<String> = listOf("G722/16000", "PCMU/8000")) = buildDiagnosticsReport(
        Instant.parse("2026-12-06T18:30:00Z"), "0.1.0 (release)", "Android 17 (API 37)", "samsung SM-S911B",
        "Wi-Fi", "allowed", "speaker (available: earpiece, speaker)", accounts, codecs,
    )

    @Test
    fun `lists the facts support needs`() {
        assertEquals(
            """
            YeyoFone diagnostics
            Contains your extension and server address, no passwords.
            Generated: 2026-12-06T18:30:00Z
            App: 0.1.0 (release)
            System: Android 17 (API 37)
            Device: samsung SM-S911B
            Network: Wi-Fi
            Microphone: allowed
            Audio output: speaker (available: earpiece, speaker)
            Accounts: 1
            - 1001@sysinfos.co.uk | UDP port 5060 | encryption optional | srtp off | ice off | enabled | registration: working
            Audio codecs: G722/16000, PCMU/8000
            """.trimIndent(),
            report(listOf(account)),
        )
    }

    @Test
    fun `a failing account carries its cause and SIP code in fixed English words`() {
        val failing = account.copy(diagnosis = Diagnosis(Cause.WRONG_CREDENTIALS, 403), enabled = false)
        val text = report(listOf(failing))
        assertTrue("registration: wrong_credentials (SIP 403)" in text)
        assertTrue("| disabled |" in text)
    }

    @Test
    fun `no accounts or codecs still reads cleanly`() {
        val text = report(emptyList(), emptyList())
        assertTrue(text.contains("Accounts: 0"))
        assertTrue(text.endsWith("Audio codecs: not available"))
        assertFalse(text.contains("password:", ignoreCase = true))
    }
}
