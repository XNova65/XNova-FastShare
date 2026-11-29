package com.fastshare.android.network

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkAnswerTest {
    @Test fun onlyAClearYesStartsALink() {
        assertEquals(LinkAnswer.ACCEPTED, LinkAnswer.of("linkAnswer", "accepted"))
        assertEquals(LinkAnswer.DECLINED, LinkAnswer.of("linkAnswer", "declined"))
    }

    @Test fun anythingElseMeansAskTheUsualWay() {
        // An older FastShare doesn't know the question: the files are then offered over Wi-Fi with its usual prompt.
        assertEquals(LinkAnswer.UNAVAILABLE, LinkAnswer.of("linkAnswer", "unavailable"))
        assertEquals(LinkAnswer.UNAVAILABLE, LinkAnswer.of("linkAnswer", null))
        assertEquals(LinkAnswer.UNAVAILABLE, LinkAnswer.of("turboDeclined", "accepted"))
        assertEquals(LinkAnswer.UNAVAILABLE, LinkAnswer.of(null, null))
    }
}
