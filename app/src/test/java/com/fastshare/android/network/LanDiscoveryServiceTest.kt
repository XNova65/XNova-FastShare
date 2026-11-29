package com.fastshare.android.network

import com.fastshare.android.protocol.ProtocolMessageCodec
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LanDiscoveryServiceTest {
    @Test
    fun discoversAnAnnouncedReceiverAndUsesItsAdvertisedLanAddress() {
        val scanner = LanDiscoveryService()
        // A free port of its own, so a FastShare app running on this computer can't take the test's packet.
        val port = DatagramSocket(0).use { it.localPort }
        val found = CompletableFuture.supplyAsync { scanner.discover("f".repeat(32), durationMillis = 1_500, port = port) }
        Thread.sleep(150)
        val payload = ProtocolMessageCodec.encode(
            """{"type":"advertise","protocolVersion":1,"deviceId":"${"a".repeat(32)}","displayName":"Office PC","address":"192.168.0.105","sessionId":"${"b".repeat(32)}","port":39771,"certificateFingerprint":"${"c".repeat(64)}"}""",
        )
        DatagramSocket().use { socket ->
            socket.send(DatagramPacket(payload, payload.size, InetSocketAddress(InetAddress.getLoopbackAddress(), port)))
        }

        // Real devices on the developer's network may answer too, so only the announced receiver is checked.
        val peers = found.get(3, TimeUnit.SECONDS).filter { it.sessionId == "b".repeat(32) }
        assertEquals(1, peers.size)
        assertEquals("Office PC", peers.single().displayName)
        assertEquals("192.168.0.105", peers.single().address)
        assertEquals("b".repeat(32), peers.single().sessionId)
        assertTrue(peers.single().certificateFingerprint.all { it == 'c' })
    }
}
