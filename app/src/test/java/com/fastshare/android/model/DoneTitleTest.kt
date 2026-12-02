package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Test

class DoneTitleTest {
    @Test
    fun dropsWhereTheFilesWentFromTheHeadline() {
        assertEquals("Received 3 files", DoneTitle.from("Received 3 verified file(s) in your FastShare folders"))
        assertEquals("Received 1 file", DoneTitle.from("Received 1 verified file(s) in your FastShare folders"))
    }

    @Test
    fun stillUnderstandsTheOlderDownloadsWording() {
        assertEquals("Received 2 files", DoneTitle.from("Received 2 verified file(s) in Downloads/FastShare"))
    }

    @Test
    fun leavesOtherHeadlinesAlone() {
        assertEquals("Sent 2 files", DoneTitle.from("Sent 2 file(s)"))
    }
}
