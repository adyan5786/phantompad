package io.github.adyan5786.phantompad.core.protocol

import io.github.adyan5786.phantompad.core.time.FakeClock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.util.PriorityQueue

internal object ControlChannelScenarioRunner {

    private data class WireEvent(
        val deliveryTimeMs: Int,
        val sequence: Long,
        val forward: ControlTransmit?,
        val ackMsgId: Int?,
    ) : Comparable<WireEvent> {
        override fun compareTo(other: WireEvent): Int {
            val timeCmp = deliveryTimeMs.compareTo(other.deliveryTimeMs)
            return if (timeCmp != 0) timeCmp else sequence.compareTo(other.sequence)
        }
    }

    fun runFaultSimTransfer(
        messageCount: Int,
        initialMsgId: Int,
        forwardOptions: FaultSimOptions,
        ackOptions: FaultSimOptions,
        burstSize: Int = 4,
        onReceiverAckSent: (() -> Unit)? = null,
        onReceiveStatus: ((ControlReceiveStatus) -> Unit)? = null,
    ): List<Int> {
        val clock = FakeClock()
        val options = ControlChannelOptions(
            initialTxMsgId = initialMsgId,
            initialRxMsgId = initialMsgId,
        )
        val sender = ControlChannel(clock, options)
        val receiver = ControlChannel(clock, options)
        val forwardSim = FaultSim(forwardOptions)
        val ackSim = FaultSim(ackOptions)

        val wire = PriorityQueue<WireEvent>()
        var seq = 0L

        fun nowMs(): Int = (clock.nowNs() / 1_000_000L).toInt()

        sender.onTransmit = { tx ->
            val scheduled = forwardSim.simulate(listOf(nowMs() to tx))
            for (pkt in scheduled) {
                wire.add(WireEvent(pkt.deliveryTimeMs, seq++, pkt.payload, null))
            }
        }

        receiver.onSendAck = { ackMsgId ->
            onReceiverAckSent?.invoke()
            val scheduled = ackSim.simulate(listOf(nowMs() to ackMsgId))
            for (pkt in scheduled) {
                wire.add(WireEvent(pkt.deliveryTimeMs, seq++, null, pkt.payload))
            }
        }

        val delivered = ArrayList<ControlMessage>(messageCount)
        val failures = ArrayList<Pair<Int, ProtocolErrorCode>>()
        sender.onFailed = { id, err -> failures.add(id to err) }
        receiver.onDelivered = { msg -> delivered.add(msg) }

        val expectedIds = ArrayList<Int>(messageCount)
        val expectedBodies = ArrayList<ByteArray>(messageCount)

        var sent = 0
        while (sent < messageCount || sender.pendingSendCount > 0 || wire.isNotEmpty()) {
            while (sent < messageCount && sender.pendingSendCount < burstSize) {
                val body = byteArrayOf(
                    (sent and 0xFF).toByte(),
                    ((sent shr 8) and 0xFF).toByte(),
                    (sent * 7).toByte(),
                )
                val msgId = sender.trySend(MessageType.LAYOUT, body)
                assertTrue("Expected trySend to succeed at index $sent", msgId > 0)
                expectedIds.add(msgId)
                expectedBodies.add(body)
                sent++
            }

            clock.advanceMs(1)
            val now = nowMs()

            while (true) {
                val head = wire.peek() ?: break
                if (head.deliveryTimeMs > now) break
                wire.poll()
                if (head.forward != null) {
                    val status = receiver.receive(head.forward.type, head.forward.prefix, head.forward.body)
                    onReceiveStatus?.invoke(status)
                } else if (head.ackMsgId != null) {
                    sender.receiveAck(head.ackMsgId)
                }
            }

            sender.tick()
        }

        assertTrue("Expected zero failures, got $failures", failures.isEmpty())
        assertEquals(0, sender.pendingSendCount)
        assertEquals(0, receiver.bufferedReceiveCount)
        assertEquals(messageCount, delivered.size)

        for (i in 0 until messageCount) {
            assertEquals(MessageType.LAYOUT, delivered[i].type)
            assertEquals(expectedIds[i], delivered[i].msgId)
            assertArrayEquals(expectedBodies[i], delivered[i].body)
        }

        return expectedIds
    }
}
