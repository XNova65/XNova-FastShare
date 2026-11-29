package com.fastshare.android.turbo

/** One way to ask Android for the channel of a hosted Wi-Fi Direct group. */
sealed interface LinkChannel {
    data class Frequency(val mhz: Int) : LinkChannel
    data object Band5GHz : LinkChannel
    data object Auto : LinkChannel
}

/** Which channels a phone hosting a direct link should try, best first. */
object LinkChannels {
    private fun is5GHz(mhz: Int) = mhz in 4900..5900
    private fun is2GHz(mhz: Int) = mhz in 2400..2500

    /**
     * Whether to host the link instead of joining the other phone's. A phone on 2.4 GHz failed to join a 5 GHz group
     * every time it was tried (5 of 5 on a Redmi 9 Power, each costing 11 s), and hosting on that channel worked at once.
     */
    fun hostRatherThanJoin(ownMhz: Int?, theirLinkMhz: Int?): Boolean =
        ownMhz != null && is2GHz(ownMhz) && theirLinkMhz != null && is5GHz(theirLinkMhz)

    /** Worth warning about: on 2.4 GHz although this phone could use 5 GHz, where transfers are several times faster. */
    fun slowWifi(routerMhz: Int?, phoneHas5GHz: Boolean): Boolean = phoneHas5GHz && routerMhz != null && is2GHz(routerMhz)

    /**
     * [routerMhz]: this phone's router channel. [peerMhz]: the other phone's, when it is known. On 5 GHz the router's own
     * channel stays first. On 2.4 GHz that channel would hold the whole transfer to a few MB/s, so 5 GHz is tried first:
     * the other phone's own channel if it is known, then any, and only then the 2.4 GHz one.
     */
    fun toTry(routerMhz: Int?, peerMhz: Int?): List<LinkChannel> {
        val router = routerMhz?.takeIf { is5GHz(it) || is2GHz(it) }
        return when {
            router == null -> listOf(LinkChannel.Band5GHz, LinkChannel.Auto)
            is5GHz(router) -> listOf(LinkChannel.Frequency(router), LinkChannel.Band5GHz, LinkChannel.Auto)
            else -> listOfNotNull(peerMhz?.takeIf(::is5GHz)?.let(LinkChannel::Frequency), LinkChannel.Band5GHz,
                LinkChannel.Frequency(router), LinkChannel.Auto)
        }
    }
}
