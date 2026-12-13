package io.github.adyan5786.phantompad.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class UdpPadClientSocketTests {

    @Test
    fun rebindableUdpSocket_closesStaleSocketAndRxThread_bindsFreshSocketAndRoutesTraffic() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val peerSocket = DatagramSocket(0, loopback)
        val createdSockets = CopyOnWriteArrayList<DatagramSocket>()
        val received = CopyOnWriteArrayList<ByteArray>()
        var firstLatch = CountDownLatch(1)
        var secondLatch = CountDownLatch(1)

        val rebindable = RebindableUdpSocket(
            address = loopback,
            port = peerSocket.localPort,
            socketFactory = {
                DatagramSocket(0, loopback).also { createdSockets.add(it) }
            },
            onPacketReceived = { bytes, len ->
                received.add(bytes.copyOf(len))
                if (received.size == 1) firstLatch.countDown()
                if (received.size == 2) secondLatch.countDown()
            },
        )

        try {
            rebindable.bindAndStartRx()
            val firstSocket = rebindable.socket
            val firstRx = rebindable.rxThread
            assertNotNull(firstSocket)
            assertNotNull(firstRx)
            assertEquals(1, createdSockets.size)

            // Send from peer -> firstSocket rxThread
            val msg1 = byteArrayOf(1, 2, 3)
            peerSocket.send(DatagramPacket(msg1, msg1.size, loopback, firstSocket!!.localPort))
            assertTrue(firstLatch.await(2, TimeUnit.SECONDS))
            assertEquals(1, received.size)

            // Rebind: must close firstSocket, stop firstRx, bind fresh socket, start new rxThread
            rebindable.bindAndStartRx()
            val secondSocket = rebindable.socket
            val secondRx = rebindable.rxThread
            assertNotNull(secondSocket)
            assertNotNull(secondRx)
            assertTrue(firstSocket.isClosed)
            assertNotSame(firstSocket, secondSocket)
            assertNotSame(firstRx, secondRx)
            assertEquals(2, createdSockets.size)
            firstRx!!.join(2000)
            assertTrue(!firstRx.isAlive)

            // Outbound send uses secondSocket
            val out = byteArrayOf(9, 8, 7)
            rebindable.send(out, out.size)
            val peerRxBuf = ByteArray(16)
            val peerRxPkt = DatagramPacket(peerRxBuf, peerRxBuf.size)
            peerSocket.soTimeout = 2000
            peerSocket.receive(peerRxPkt)
            assertEquals(secondSocket!!.localPort, peerRxPkt.port)
            assertEquals(3, peerRxPkt.length)

            // Inbound to secondSocket -> new rxThread
            val msg2 = byteArrayOf(4, 5, 6)
            peerSocket.send(DatagramPacket(msg2, msg2.size, loopback, secondSocket.localPort))
            assertTrue(secondLatch.await(2, TimeUnit.SECONDS))
            assertEquals(2, received.size)
            assertTrue(received[1].contentEquals(msg2))
        } finally {
            rebindable.close()
            peerSocket.close()
        }
    }

    @Test
    fun rebindableUdpSocket_appliesTrafficClassOnCreateAndRebind() {
        val loopback = InetAddress.getByName("127.0.0.1")
        var desiredTc = 0xB8
        val rebindable = RebindableUdpSocket(
            address = loopback,
            port = 45821,
            socketFactory = { DatagramSocket(0, loopback) },
            onPacketReceived = { _, _ -> },
            trafficClassProvider = { desiredTc },
        )

        try {
            rebindable.bindAndStartRx()
            assertEquals(0xB8, rebindable.socket!!.trafficClass)

            rebindable.bindAndStartRx()
            assertEquals(0xB8, rebindable.socket!!.trafficClass)

            desiredTc = 0
            rebindable.bindAndStartRx()
            assertEquals(0, rebindable.socket!!.trafficClass)
        } finally {
            rebindable.close()
        }
    }
}
