package com.yeyofone.core.voip.nexacore

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest

class NexaCoreNetworkTest {
    @Test fun `the tracker raises generation on each return online and sequence on every report`() {
        val t = NetworkChangeTracker()
        assertEquals(NetworkChangeTracker.Report(1, 1, true), t.update(true))
        assertNull(t.update(true))
        assertEquals(NetworkChangeTracker.Report(1, 2, false), t.update(false))
        assertEquals(NetworkChangeTracker.Report(2, 3, true), t.update(true))
    }

    @Test fun `an offline start still has a positive generation`() {
        assertEquals(NetworkChangeTracker.Report(1, 1, false), NetworkChangeTracker().update(false))
    }

    private fun harness(scope: kotlinx.coroutines.test.TestScope, online: kotlinx.coroutines.flow.Flow<Boolean>?, enableRecovery: Boolean = true) =
        NexaCoreHarness(scope, options = NexaCoreOptions(pollIntervalMilliseconds = 5, networkOnline = online, enableRecovery = enableRecovery))

    @Test fun `connectivity changes reach the engine with rising numbers`() = runTest {
        val online = MutableSharedFlow<Boolean>(replay = 1)
        online.emit(true)
        val h = harness(this, online)
        h.nexa.start(); h.settle()
        online.emit(false); h.settle()
        online.emit(true); h.settle()
        assertEquals(listOf(Triple(1L, 1L, true), Triple(1L, 2L, false), Triple(2L, 3L, true)), h.port.networkReports)
    }

    @Test fun `a full queue is retried with the same numbers`() = runTest {
        val online = MutableSharedFlow<Boolean>(replay = 1)
        online.emit(true)
        val h = harness(this, online)
        h.port.observeFailures.addLast(NcStatus.QUEUE_FULL)
        h.nexa.start(); h.settle(); delay(300)
        assertEquals(listOf(Triple(1L, 1L, true)), h.port.networkReports)
    }

    @Test fun `a stale report or an engine without recovery is dropped and later reports still go`() = runTest {
        val online = MutableSharedFlow<Boolean>(replay = 1)
        online.emit(true)
        val h = harness(this, online)
        h.port.observeFailures.addLast(NcStatus.STALE_SNAPSHOT)
        h.nexa.start(); h.settle()
        assertTrue(h.port.networkReports.isEmpty())
        online.emit(false); h.settle()
        assertEquals(listOf(Triple(1L, 2L, false)), h.port.networkReports)
    }

    @Test fun `no reports with recovery off, none without a flow, none after stop`() = runTest {
        val online = MutableSharedFlow<Boolean>(replay = 1)
        online.emit(true)
        val off = harness(this, online, enableRecovery = false)
        off.nexa.start(); off.settle()
        assertTrue(off.port.networkReports.isEmpty())

        val none = harness(this, null)
        none.nexa.start(); none.settle()
        assertTrue(none.port.networkReports.isEmpty())

        val h = harness(this, online)
        h.nexa.start(); h.settle()
        h.nexa.stop(); h.settle()
        online.emit(false); h.settle()
        assertEquals(1, h.port.networkReports.size)
    }

    @Test fun `a restart begins a new numbering because the engine is new`() = runTest {
        val online = MutableSharedFlow<Boolean>(replay = 1)
        online.emit(true)
        val h = harness(this, online)
        h.nexa.start(); h.settle(); h.nexa.stop(); h.settle()
        h.port.networkReports.clear()
        h.nexa.start(); h.settle()
        assertEquals(listOf(Triple(1L, 1L, true)), h.port.networkReports)
    }
}
