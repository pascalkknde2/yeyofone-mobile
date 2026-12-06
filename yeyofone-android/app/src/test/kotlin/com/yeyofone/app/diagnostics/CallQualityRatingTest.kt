package com.yeyofone.app.diagnostics

import com.yeyofone.core.voip.CallQuality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CallQualityRatingTest {
    @Test
    fun `a clean call is good`() =
        assertEquals(QualityRating.GOOD, CallQuality(roundTripMs = 31, jitterMs = 4, lossPercent = 0.1).rating())

    @Test
    fun `each number can pull the verdict down`() {
        assertEquals(QualityRating.FAIR, CallQuality(roundTripMs = 300, jitterMs = 4, lossPercent = 0.0).rating())
        assertEquals(QualityRating.FAIR, CallQuality(roundTripMs = 30, jitterMs = 45, lossPercent = 0.0).rating())
        assertEquals(QualityRating.FAIR, CallQuality(roundTripMs = 30, jitterMs = 4, lossPercent = 2.0).rating())
        assertEquals(QualityRating.POOR, CallQuality(roundTripMs = 500, jitterMs = 4, lossPercent = 0.0).rating())
        assertEquals(QualityRating.POOR, CallQuality(roundTripMs = 30, jitterMs = 100, lossPercent = 0.0).rating())
        assertEquals(QualityRating.POOR, CallQuality(roundTripMs = 30, jitterMs = 4, lossPercent = 8.0).rating())
    }

    @Test
    fun `unknown numbers are not held against the call`() {
        assertEquals(QualityRating.GOOD, CallQuality(jitterMs = 5, lossPercent = 0.0).rating())
        assertNull(CallQuality(codec = "G722/16000").rating())
    }
}
