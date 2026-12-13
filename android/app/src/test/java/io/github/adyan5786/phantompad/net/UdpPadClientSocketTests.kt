package io.github.adyan5786.phantompad.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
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

    @Test
    fun rebindableUdpSocket_defaultsToTrafficClassEfOnCreateAndRebind() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val rebindable = RebindableUdpSocket(
            address = loopback,
            port = 45821,
            socketFactory = { DatagramSocket(0, loopback) },
            onPacketReceived = { _, _ -> },
        )

        try {
            rebindable.bindAndStartRx()
            assertEquals(0xB8, rebindable.socket!!.trafficClass)

            rebindable.bindAndStartRx()
            assertEquals(0xB8, rebindable.socket!!.trafficClass)
        } finally {
            rebindable.close()
        }
    }

    @Test
    fun rebindableUdpSocket_setTrafficClass_updatesActiveSocketWithoutDroppingSession() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val peerSocket = DatagramSocket(0, loopback)
        val received = CopyOnWriteArrayList<ByteArray>()
        var rxLatch = CountDownLatch(1)

        val rebindable = RebindableUdpSocket(
            address = loopback,
            port = peerSocket.localPort,
            socketFactory = { DatagramSocket(0, loopback) },
            onPacketReceived = { bytes, len ->
                received.add(bytes.copyOf(len))
                rxLatch.countDown()
            },
        )

        try {
            rebindable.bindAndStartRx()
            val activeSocket = rebindable.socket!!
            val activeRx = rebindable.rxThread!!
            assertEquals(UdpPadClient.TRAFFIC_CLASS_EF, activeSocket.trafficClass)

            // Toggle Traffic class Off mid-session without rebinding or closing
            assertTrue(rebindable.setTrafficClass(0))
            assertSame(activeSocket, rebindable.socket)
            assertSame(activeRx, rebindable.rxThread)
            assertFalse(activeSocket.isClosed)
            assertTrue(activeRx.isAlive)
            assertEquals(0, activeSocket.trafficClass)

            // Traffic still flows both ways on the same socket
            val out = byteArrayOf(10, 20, 30)
            rebindable.send(out, out.size)
            val peerRx = DatagramPacket(ByteArray(16), 16)
            peerSocket.soTimeout = 2000
            peerSocket.receive(peerRx)
            assertEquals(activeSocket.localPort, peerRx.port)

            val reply = byteArrayOf(40, 50)
            peerSocket.send(DatagramPacket(reply, reply.size, loopback, activeSocket.localPort))
            assertTrue(rxLatch.await(2, TimeUnit.SECONDS))
            assertTrue(received[0].contentEquals(reply))

            // Toggle Traffic class back to EF mid-session
            assertTrue(rebindable.setTrafficClass(UdpPadClient.TRAFFIC_CLASS_EF))
            assertSame(activeSocket, rebindable.socket)
            assertEquals(UdpPadClient.TRAFFIC_CLASS_EF, activeSocket.trafficClass)
            assertFalse(activeSocket.isClosed)
        } finally {
            rebindable.close()
            peerSocket.close()
        }
    }

    @Test
    fun inputCoalescer_resetOnDisconnect_allowsActiveInputAfterReconnect() {
        val coalescer = InputCoalescer()
        val out = IntArray(InputCoalescer.FIELD_COUNT)

        // Pending input before disconnect (never drained because txHandler was torn down)
        assertTrue(coalescer.offer(1, 100, -200, 300, -400, 50, 60))
        assertFalse(coalescer.offer(2, 150, -250, 350, -450, 70, 80))

        // Disconnect / reconnect resets dirty flag so new session accepts active input
        coalescer.reset()
        assertFalse(coalescer.drain(out))

        assertTrue(coalescer.offer(4, 1234, -5678, 90, -10, 255, 128))
        assertTrue(coalescer.drain(out))
        assertEquals(4, out[0])
        assertEquals(1234, out[1])
        assertEquals(-5678, out[2])
        assertEquals(90, out[3])
        assertEquals(-10, out[4])
        assertEquals(255, out[5])
        assertEquals(128, out[6])
    }
}
