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
    private fun toggleNetwork(on: Boolean) {
        val verb = if (on) "enable" else "disable"
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("svc wifi $verb").close()
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("svc data $verb").close()
    }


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

            // The SDK's network observer is running (recovery on): a network flap while it runs must not disturb the engine.
            toggleNetwork(false); Thread.sleep(1_500); toggleNetwork(true); Thread.sleep(1_500)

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
