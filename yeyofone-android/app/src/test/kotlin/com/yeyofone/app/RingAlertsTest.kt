package com.yeyofone.app

import com.yeyofone.app.RingAlerts.RingerMode
import com.yeyofone.core.model.AccountPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RingAlertsTest {
    private val all = AccountPreferences(vibrate = true, announceCaller = true, flipToMute = true)

    @Test
    fun `normal ringer plays every enabled alert`() {
        assertEquals(RingAlerts(vibrate = true, announce = true, flipToMute = true), RingAlerts.from(all, RingerMode.NORMAL))
    }

    @Test
    fun `vibrate mode vibrates but does not announce`() {
        val alerts = RingAlerts.from(all, RingerMode.VIBRATE)
        assertTrue(alerts.vibrate)
        assertFalse(alerts.announce)
    }

    @Test
    fun `silent mode neither vibrates nor announces`() {
        val alerts = RingAlerts.from(all, RingerMode.SILENT)
        assertFalse(alerts.vibrate)
        assertFalse(alerts.announce)
    }

    @Test
    fun `switched-off preferences stay off`() {
        val none = AccountPreferences(vibrate = false, announceCaller = false, flipToMute = false)
        assertEquals(RingAlerts(vibrate = false, announce = false, flipToMute = false), RingAlerts.from(none, RingerMode.NORMAL))
    }

    @Test
    fun `turning the phone face down mutes`() {
        val detector = FlipDetector()
        assertFalse(detector.onAcceleration(9.8f))
        assertFalse(detector.onAcceleration(0f))
        assertTrue(detector.onAcceleration(-9.7f))
    }

    @Test
    fun `a phone already lying face down keeps ringing`() {
        val detector = FlipDetector()
        assertFalse(detector.onAcceleration(-9.8f))
        assertFalse(detector.onAcceleration(-9.6f))
        assertFalse(detector.onAcceleration(9.8f))
        assertTrue(detector.onAcceleration(-9.8f))
    }
}
