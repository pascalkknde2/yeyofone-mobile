package com.yeyofone.core.voip.nexacore

/**
 * Turns connectivity into the reports of `nc_engine_observe_network`: `generation` rises on every move to a usable network and never falls,
 * `sequence` rises on every report, both start at 1. Going offline keeps the generation; coming back online starts a new one, because the
 * addresses may differ. The app only reports online or offline, so a handover with no offline gap is not seen here.
 */
internal class NetworkChangeTracker {
    data class Report(val generation: Long, val sequence: Long, val online: Boolean)

    private var generation = 0L
    private var sequence = 0L
    private var last: Boolean? = null

    /** The report for [online], or null when it equals the last one. */
    fun update(online: Boolean): Report? {
        if (last == online) return null
        last = online
        if (online || generation == 0L) generation++   // The generation must be positive, also for an offline start.
        sequence++
        return Report(generation, sequence, online)
    }
}
