package com.yeyofone.core.voip.nexacore

import com.yeyofone.core.voip.contract.GatewayContract
import com.yeyofone.core.voip.contract.GatewayHarness
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** The shared gateway scenarios, run against NexaCore through the fake engine port. The PJSIP module runs the same list. */
class NexaCoreContractTest {
    private fun run(name: String) = runTest {
        val h = NexaCoreHarness(this)
        try {
            GatewayContract.all.single { it.first == name }.second(h)
        } finally {
            h.nexa.close()
        }
    }

    @Test fun `scenario list is complete`() = assertEquals(10, GatewayContract.all.size)
    @Test fun `engine starts and stops`() = run("engine starts and stops")
    @Test fun `registration reports a 2xx status and the granted expiry`() = run("registration reports a 2xx status and the granted expiry")
    @Test fun `outgoing call progresses and a local hangup ends it`() = run("outgoing call progresses and a local hangup ends it")
    @Test fun `incoming call can be answered`() = run("incoming call can be answered")
    @Test fun `remote hangup ends the call normally`() = run("remote hangup ends the call normally")
    @Test fun `busy is reported as busy`() = run("busy is reported as busy")
    @Test fun `mute and hold report the effective state`() = run("mute and hold report the effective state")
    @Test fun `dtmf is sent`() = run("dtmf is sent")
    @Test fun `unknown call ids are rejected`() = run("unknown call ids are rejected")
    @Test fun `transfer reports a final result and a failure is never a success`() =
        run("transfer reports a final result and a failure is never a success")
}
