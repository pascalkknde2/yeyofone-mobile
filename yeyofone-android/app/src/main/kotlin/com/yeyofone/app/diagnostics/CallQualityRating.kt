package com.yeyofone.app.diagnostics

import com.yeyofone.core.voip.CallQuality

enum class QualityRating { GOOD, FAIR, POOR }

/**
 * A plain verdict from the numbers. Thresholds follow the usual voice guidance: under about 150 ms
 * one way is comfortable, jitter above 30 ms and loss above 1% start to be heard, and loss above 5%
 * or a round trip above 400 ms makes conversation hard. Unknown numbers don't count against the call.
 */
fun CallQuality.rating(): QualityRating? {
    if (roundTripMs == null && jitterMs == null && lossPercent == null) return null
    val rtt = roundTripMs ?: 0
    val jitter = jitterMs ?: 0
    val loss = lossPercent ?: 0.0
    return when {
        loss > 5.0 || rtt > 400 || jitter > 80 -> QualityRating.POOR
        loss > 1.0 || rtt > 250 || jitter > 30 -> QualityRating.FAIR
        else -> QualityRating.GOOD
    }
}
