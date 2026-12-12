package com.yeyofone.core.voip.nexacore.android

import com.nexacore.NexaCoreException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class FailureDescriptionTest {
    @Test fun `an SDK failure is described by its status only`() {
        assertEquals("NexaCoreException status=7", describeFailure(NexaCoreException(7)))
    }

    @Test fun `other failures give the class name and never the message`() {
        val text = describeFailure(IllegalStateException("sip:alice@10.0.0.5 secret"))
        assertEquals("IllegalStateException", text)
        assertFalse("alice" in text || "10.0.0.5" in text)
    }

    @Test fun `an anonymous class still gives a non-empty line`() {
        assertEquals("Throwable", describeFailure(object : Throwable("x") {}))
    }
}
