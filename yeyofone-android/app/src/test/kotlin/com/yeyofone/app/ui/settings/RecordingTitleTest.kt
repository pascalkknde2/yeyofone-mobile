package com.yeyofone.app.ui.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class RecordingTitleTest {
    @Test
    fun `the time stamp is dropped from the caller name`() {
        assertEquals("Noah Anderson", recordingTitle("Noah-Anderson-20261205-171600"))
        assertEquals("1005", recordingTitle("1005-20261205-171600"))
    }

    @Test
    fun `names without a stamp are kept`() {
        assertEquals("team call", recordingTitle("team_call"))
    }

    @Test
    fun `a file that is only a stamp still has a title`() {
        assertEquals("20261205 171600", recordingTitle("20261205-171600"))
    }
}
