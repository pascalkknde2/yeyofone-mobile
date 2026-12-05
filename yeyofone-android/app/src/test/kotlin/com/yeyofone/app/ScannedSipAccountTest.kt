package com.yeyofone.app

import com.yeyofone.core.model.TransportProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScannedSipAccountTest {
    private val json = """{"version":1,"username":"1001","domain":"pbx.example","displayName":"Office","registrar":"sips:reg.example:5071","transport":"TLS","port":5071,"srtp":"REQUIRED"}"""

    @Test fun importsEditableSettings() {
        val office = ScannedSipAccount.parse(json)
        assertEquals("Office", office?.displayName)
        assertEquals(5071, office?.port)
        assertEquals(true, office?.requiredSRTP)
        assertEquals(5061, ScannedSipAccount.parse("sips:1001@pbx.example")?.port)
        assertEquals(TransportProtocol.TCP, ScannedSipAccount.parse("sip:1001@pbx.example:5070;transport=tcp")?.transport)
    }

    @Test fun rejectsInvalidCodes() {
        listOf("https://pbx.example", "sip:1001:password@pbx.example", "sips:1001@pbx.example;transport=udp",
            "sip:1001@pbx.example:65536", "sip:1001@bad..host", json.replace("TLS", "UDP"),
            json.replace("version\":1", "version\":2")).forEach { assertNull(ScannedSipAccount.parse(it)) }
    }
}
