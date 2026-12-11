package com.yeyofone.core.voip.nexacore.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yeyofone.core.voip.nexacore.NcAccountRef
import com.yeyofone.core.voip.nexacore.NcOperationKind
import com.yeyofone.core.voip.nexacore.NcRegistrationState
import com.yeyofone.core.voip.nexacore.NcStatus
import com.yeyofone.core.voip.nexacore.NexaCoreStatusException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The real SDK and JNI library on a device or emulator, with no SIP server: lifecycle, an account, network reports, snapshots. */
@RunWith(AndroidJUnit4::class)
class AndroidNexaCorePortSmokeTest {
    @Test fun portDrivesTheRealEngineWithoutAServer() {
        val port = AndroidNexaCorePort(InstrumentationRegistry.getInstrumentation().targetContext)
        port.configureRecovery(true)
        port.start()
        try {
            val add = port.addAccount()
            var result = port.awaitOperation(add, NcOperationKind.ACCOUNT, 2_000)
            port.releaseOperation(add)
            assertTrue(result.completed)
            assertEquals(NcStatus.OK, result.status)
            val account = assertNotNull(result.account)
            assertEquals(NcRegistrationState.IDLE, port.accountSnapshot(account).state)
            assertFailsWith<NexaCoreStatusException> { port.accountSnapshot(NcAccountRef(account.scope, account.generation + 99, account.slot)) }
                .also { assertEquals(NcStatus.NOT_FOUND, it.status) }

            port.observeNetwork(1, 1, true)
            port.observeNetwork(1, 2, false)
            port.observeNetwork(2, 3, true)
            assertEquals(NcStatus.STALE_SNAPSHOT, assertFailsWith<NexaCoreStatusException> { port.observeNetwork(2, 3, true) }.status)

            val snapshot = port.snapshot()
            assertTrue(snapshot.accounts.any { it.account == account })
            assertTrue(snapshot.calls.isEmpty())
            port.acknowledgeSnapshot(snapshot)
            while (port.pollEvent() != null) Unit
            if (port.capabilities.callHandoff) assertNull(port.readMessage(account))

            val remove = port.removeAccount(account)
            result = port.awaitOperation(remove, NcOperationKind.ACCOUNT, 2_000)
            port.releaseOperation(remove)
            assertEquals(NcStatus.OK, result.status)
        } finally {
            port.stop()
            port.close(5_000)
        }
    }
}
