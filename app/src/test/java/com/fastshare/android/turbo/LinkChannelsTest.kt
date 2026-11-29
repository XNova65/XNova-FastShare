package com.fastshare.android.turbo

import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a phone hosting a direct link should put it, in the order to try. */
class LinkChannelsTest {
    private val any5 = LinkChannel.Band5GHz
    private val auto = LinkChannel.Auto
    private fun on(mhz: Int) = LinkChannel.Frequency(mhz)

    @Test fun aPhoneOn5GhzStillSharesItsRoutersChannelAsBefore() {
        assertEquals(listOf(on(5745), any5, auto), LinkChannels.toTry(routerMhz = 5745, peerMhz = null))
        assertEquals(listOf(on(5180), any5, auto), LinkChannels.toTry(routerMhz = 5180, peerMhz = 5745))
    }

    @Test fun aPhoneOn2GhzFirstTriesTheOtherPhones5GhzChannel() {
        // Seen: the 2.4 GHz phone hosted on its own channel and 100 MB crawled at 4 MB/s, with a 5 GHz phone beside it.
        assertEquals(listOf(on(5745), any5, on(2422), auto), LinkChannels.toTry(routerMhz = 2422, peerMhz = 5745))
    }

    @Test fun aPhoneOn2GhzWithNo5GhzChannelToCopyAsksForAny5Ghz() {
        assertEquals(listOf(any5, on(2422), auto), LinkChannels.toTry(routerMhz = 2422, peerMhz = null))
        assertEquals(listOf(any5, on(2422), auto), LinkChannels.toTry(routerMhz = 2422, peerMhz = 2437))
    }

    @Test fun withoutARouterNothingChanges() {
        assertEquals(listOf(any5, auto), LinkChannels.toTry(routerMhz = null, peerMhz = 5745))
        assertEquals(listOf(any5, auto), LinkChannels.toTry(routerMhz = 5975, peerMhz = null))   // 6 GHz: leave it to Android
    }

    @Test fun theSlowWifiWarningShowsOnlyWhereItHelps() {
        assertEquals(true, LinkChannels.slowWifi(routerMhz = 2422, phoneHas5GHz = true))
        assertEquals(false, LinkChannels.slowWifi(routerMhz = 5745, phoneHas5GHz = true))
        assertEquals(false, LinkChannels.slowWifi(routerMhz = 2422, phoneHas5GHz = false))  // nothing better to switch to
        assertEquals(false, LinkChannels.slowWifi(routerMhz = -1, phoneHas5GHz = true))     // not on Wi-Fi
        assertEquals(false, LinkChannels.slowWifi(routerMhz = null, phoneHas5GHz = true))
    }

    @Test fun aPhoneOn2GhzHostsRatherThanJoiningA5GhzLink() {
        // Seen 5 times out of 5 on a Redmi on 2.4 GHz: joining the other phone's 5 GHz group stalled for 11 s and
        // failed, and hosting on that same channel then worked straight away.
        assertEquals(true, LinkChannels.hostRatherThanJoin(ownMhz = 2422, theirLinkMhz = 5745))
        assertEquals(false, LinkChannels.hostRatherThanJoin(ownMhz = 5745, theirLinkMhz = 5745))
        assertEquals(false, LinkChannels.hostRatherThanJoin(ownMhz = 2422, theirLinkMhz = 2437))
        assertEquals(false, LinkChannels.hostRatherThanJoin(ownMhz = 2422, theirLinkMhz = null))
        assertEquals(false, LinkChannels.hostRatherThanJoin(ownMhz = -1, theirLinkMhz = 5745))
        assertEquals(false, LinkChannels.hostRatherThanJoin(ownMhz = null, theirLinkMhz = 5745))
    }
}
