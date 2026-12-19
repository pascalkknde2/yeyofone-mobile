package com.yeyofone.core.voip

import kotlin.test.Test
import kotlin.test.assertEquals

class VoipBackendSelectionTest {
    @Test
    fun `pjsip is the default for every missing or unknown value`() {
        for (value in listOf(null, "", "  ", "pjsip", "PJSIP", "nexa", "nexacore2", "true", "1")) {
            assertEquals(VoipBackend.PJSIP, VoipBackendSelection.resolve(value, null, nexaCoreIncluded = true), "build=$value")
            assertEquals(VoipBackend.PJSIP, VoipBackendSelection.resolve(null, value, nexaCoreIncluded = true), "remote=$value")
        }
    }

    @Test
    fun `nexacore needs an explicit request and a build that contains it`() {
        assertEquals(VoipBackend.NEXACORE, VoipBackendSelection.resolve("nexacore", null, true))
        assertEquals(VoipBackend.NEXACORE, VoipBackendSelection.resolve(null, " NexaCore ", true))
        assertEquals(VoipBackend.PJSIP, VoipBackendSelection.resolve("nexacore", null, nexaCoreIncluded = false))
    }

    @Test
    fun `a remote value rolls back a build default to pjsip`() {
        assertEquals(VoipBackend.PJSIP, VoipBackendSelection.resolve("nexacore", "pjsip", true))
        assertEquals(VoipBackend.PJSIP, VoipBackendSelection.resolve("nexacore", "garbage", true))
        // A blank remote value means "no override", not "off".
        assertEquals(VoipBackend.NEXACORE, VoipBackendSelection.resolve("nexacore", "", true))
    }
}
