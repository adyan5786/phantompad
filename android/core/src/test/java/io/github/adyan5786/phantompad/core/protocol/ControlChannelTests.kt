package io.github.adyan5786.phantompad.core.protocol

import io.github.adyan5786.phantompad.core.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlChannelTests {

    private data class AttemptRecord(val timeMs: Long, val msgId: Int, val attempt: Int)
    private data class FailureRecord(val timeMs: Long, val msgId: Int, val error: ProtocolErrorCode)

    @Test
    fun send_retransmitsAt50_100_200_400Ms_thenFailsWithTimeout_underFaultSimFullLoss() {
        val clock = FakeClock()
        val sender = ControlChannel(clock)
        val receiver = ControlChannel(clock)
        val forwardSim = FaultSim(FaultSimOptions(seed = 10, lossRate = 1.0))

        val attempts = ArrayList<AttemptRecord>()
        val failures = ArrayList<FailureRecord>()
        val delivered = ArrayList<ControlMessage>()

        sender.onTransmit = { tx ->
            val elapsedMs = clock.nowNs() / 1_000_000L
            attempts.add(AttemptRecord(elapsedMs, tx.prefix.msgId, tx.prefix.attempt))
            forwardSim.simulate(listOf(elapsedMs.toInt() to tx))
        }
        sender.onFailed = { msgId, err ->
            failures.add(FailureRecord(clock.nowNs() / 1_000_000L, msgId, err))
        }
        receiver.onDelivered = { delivered.add(it) }

        val sentId = sender.trySend(MessageType.CONFIG, byteArrayOf(1, 2, 3, 4))
        assertEquals(1, sentId)

        for (ms in 1..1200) {
            clock.advanceMs(1)
            sender.tick()
        }

        assertEquals(
            listOf(
                AttemptRecord(0L, 1, 0),
                AttemptRecord(50L, 1, 1),
                AttemptRecord(150L, 1, 2),
                AttemptRecord(350L, 1, 3),
                AttemptRecord(750L, 1, 4),
            ),
            attempts,
        )
        assertEquals(listOf(FailureRecord(1150L, 1, ProtocolErrorCode.TIMEOUT)), failures)
        assertTrue(delivered.isEmpty())
        assertEquals(0, sender.pendingSendCount)
    }

    @Test
    fun send_enforcesMaxInFlightWindowExhaustionAndRecoversOnAckOrTimeout() {
        val clock = FakeClock()
        val sender = ControlChannel(clock, ControlChannelOptions(maxInFlight = 4))
        val failedIds = ArrayList<Int>()
        sender.onFailed = { msgId, err ->
            assertEquals(ProtocolErrorCode.TIMEOUT, err)
            failedIds.add(msgId)
        }

        val body = byteArrayOf(1, 2)
        assertEquals(1, sender.trySend(MessageType.CONFIG, body))
        assertEquals(2, sender.trySend(MessageType.CONFIG, body))
        assertEquals(3, sender.trySend(MessageType.CONFIG, body))
        assertEquals(4, sender.trySend(MessageType.CONFIG, body))
        assertEquals(0, sender.trySend(MessageType.CONFIG, body))
        assertEquals(4, sender.pendingSendCount)

        assertTrue(sender.receiveAck(2))
        assertFalse(sender.receiveAck(2))
        assertEquals(3, sender.pendingSendCount)
        assertEquals(5, sender.trySend(MessageType.CONFIG, body))
        assertEquals(0, sender.trySend(MessageType.CONFIG, body))

        // Exhaust retries for all 4 remaining in-flight messages.
        for (ms in 1..1200) {
            clock.advanceMs(1)
            sender.tick()
        }
        assertEquals(listOf(1, 3, 4, 5), failedIds)
        assertEquals(0, sender.pendingSendCount)
        assertEquals(6, sender.trySend(MessageType.CONFIG, body))
    }

    @Test
    fun faultSim_packetLoss_recoversViaRetransmitAndDeliversOnceInOrder() {
        ControlChannelScenarioRunner.runFaultSimTransfer(
            messageCount = 24,
            initialMsgId = 1,
            forwardOptions = FaultSimOptions(
                seed = 101,
                lossRate = 0.45,
                baseDelayMs = 4,
                jitterMs = 6,
            ),
            ackOptions = FaultSimOptions(
                seed = 202,
                lossRate = 0.0,
                baseDelayMs = 2,
            ),
        )
    }

    @Test
    fun faultSim_duplicates_deliversEachMessageOnceAndReAcks() {
        var acksSent = 0
        ControlChannelScenarioRunner.runFaultSimTransfer(
            messageCount = 20,
            initialMsgId = 1,
            forwardOptions = FaultSimOptions(
                seed = 303,
                duplicateRate = 0.9,
                duplicateMaxDelayMs = 15,
                baseDelayMs = 2,
                jitterMs = 4,
            ),
            ackOptions = FaultSimOptions(
                seed = 404,
                duplicateRate = 0.5,
                baseDelayMs = 2,
            ),
            onReceiverAckSent = { acksSent++ },
        )

        assertTrue("Expected duplicate packets to trigger re-ACKs (>20), got $acksSent.", acksSent > 20)
    }

    @Test
    fun faultSim_reordering_buffersOutOfOrderAndDeliversInStrictOrder() {
        var bufferedCount = 0
        ControlChannelScenarioRunner.runFaultSimTransfer(
            messageCount = 30,
            initialMsgId = 1,
            forwardOptions = FaultSimOptions(
                seed = 505,
                reorderRate = 0.85,
                reorderMaxDelayMs = 60,
                baseDelayMs = 5,
                jitterMs = 10,
            ),
            ackOptions = FaultSimOptions(
                seed = 606,
                reorderRate = 0.5,
                reorderMaxDelayMs = 20,
                baseDelayMs = 2,
            ),
            burstSize = 10,
            onReceiveStatus = { status ->
                if (status == ControlReceiveStatus.BUFFERED) bufferedCount++
            },
        )

        assertTrue("Expected out-of-order packets to exercise receiver reorder buffer.", bufferedCount > 0)
    }

    @Test
    fun faultSim_ackLoss_retransmitsDedupesAndCompletesWithoutRedelivery() {
        var duplicateCount = 0
        ControlChannelScenarioRunner.runFaultSimTransfer(
            messageCount = 20,
            initialMsgId = 1,
            forwardOptions = FaultSimOptions(
                seed = 707,
                lossRate = 0.0,
                baseDelayMs = 3,
            ),
            ackOptions = FaultSimOptions(
                seed = 808,
                lossRate = 0.35,
                baseDelayMs = 3,
                jitterMs = 5,
            ),
            onReceiveStatus = { status ->
                if (status == ControlReceiveStatus.DUPLICATE) duplicateCount++
            },
        )

        assertTrue(
            "Expected ACK loss to trigger sender retransmits and receiver duplicate detection.",
            duplicateCount > 0,
        )
    }

    @Test
    fun faultSim_msgIdWrap_skipsZeroAndMaintainsOrderAndDedupAcross65535() {
        val deliveredIds = ControlChannelScenarioRunner.runFaultSimTransfer(
            messageCount = 80,
            initialMsgId = 65500,
            forwardOptions = FaultSimOptions(
                seed = 909,
                lossRate = 0.08,
                duplicateRate = 0.4,
                reorderRate = 0.5,
                reorderMaxDelayMs = 30,
                baseDelayMs = 3,
                jitterMs = 5,
            ),
            ackOptions = FaultSimOptions(
                seed = 1010,
                lossRate = 0.08,
                duplicateRate = 0.25,
                baseDelayMs = 2,
            ),
            burstSize = 8,
        )

        assertFalse(deliveredIds.contains(0))
        val wrapIndex = deliveredIds.indexOf(0xFFFF)
        assertTrue(wrapIndex >= 0 && wrapIndex + 1 < deliveredIds.size)
        assertEquals(1, deliveredIds[wrapIndex + 1])
    }

    @Test
    fun receive_rejectsZeroIdReservedBitsAndStaleWindowEntries() {
        val clock = FakeClock()
        val receiver = ControlChannel(clock)
        val acked = ArrayList<Int>()
        val delivered = ArrayList<Int>()
        receiver.onSendAck = { acked.add(it) }
        receiver.onDelivered = { delivered.add(it.msgId) }

        assertEquals(ControlReceiveStatus.DROPPED, receiver.receive(MessageType.CONFIG, ReliablePrefix(0, 0, 0), byteArrayOf(1)))
        assertEquals(ControlReceiveStatus.DROPPED, receiver.receive(MessageType.CONFIG, ReliablePrefix(1, 0, 1), byteArrayOf(1)))
        assertEquals(ControlReceiveStatus.DROPPED, receiver.receive(MessageType.STATE, ReliablePrefix(1, 0, 0), byteArrayOf(1)))
        assertEquals(
            ControlReceiveStatus.DROPPED,
            receiver.receive(MessageType.CONFIG, ReliablePrefix(1, 0, 0), ByteArray(ControlChannel.MAX_RELIABLE_BODY_SIZE + 1)),
        )

        for (id in 1..70) {
            assertEquals(
                ControlReceiveStatus.DELIVERED,
                receiver.receive(MessageType.CONFIG, ReliablePrefix(id, 0, 0), byteArrayOf(id.toByte())),
            )
        }

        // id 7 is at diff -63 from highWaterMark 70 (inside 64-entry window -> DUPLICATE + re-ACK)
        val ackCountBefore = acked.size
        assertEquals(ControlReceiveStatus.DUPLICATE, receiver.receive(MessageType.CONFIG, ReliablePrefix(7, 1, 0), byteArrayOf(7)))
        assertEquals(ackCountBefore + 1, acked.size)
        assertEquals(7, acked.last())

        // id 6 is at diff -64 from highWaterMark 70 (older than 64-entry window -> DROPPED, no ACK)
        assertEquals(ControlReceiveStatus.DROPPED, receiver.receive(MessageType.CONFIG, ReliablePrefix(6, 1, 0), byteArrayOf(6)))
        assertEquals(ackCountBefore + 1, acked.size)
        assertEquals(70, delivered.size)
    }

    @Test
    fun receivePayload_integratesWithFrameWriterAndFrameReader() {
        val clock = FakeClock()
        val sender = ControlChannel(clock)
        val receiver = ControlChannel(clock)

        val config = ConfigPayload(125, 30, ConfigFeatures.RUMBLE or ConfigFeatures.MOTION)
        val deliveredConfigs = ArrayList<ConfigPayload>()
        val headerResult = MutableHeaderResult()

        sender.onTransmit = { tx ->
            val frame = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val header = FrameHeader(ProtocolConstants.VERSION_1, tx.type, FrameFlags.RELIABLE, 0x11223344L, 1L)
            val hdrLen = FrameWriter.tryWriteHeader(frame, 0, header)
            assertTrue(hdrLen > 0)
            val pfxLen = FrameWriter.tryWriteReliablePrefix(frame, hdrLen, tx.prefix)
            assertTrue(pfxLen > 0)
            System.arraycopy(tx.body, 0, frame, hdrLen + pfxLen, tx.body.size)
            val total = hdrLen + pfxLen + tx.body.size

            assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(frame, 0, total, headerResult))
            assertEquals(ControlReceiveStatus.DELIVERED, receiver.receivePayload(frame, headerResult))
            assertEquals(
                ControlReceiveStatus.DUPLICATE,
                receiver.receivePayload(headerResult.header.toImmutable(), frame, headerResult.payloadOffset, headerResult.payloadLength),
            )
        }

        receiver.onSendAck = { ackId -> sender.receiveAck(ackId) }
        receiver.onDelivered = { msg ->
            val parsed = FrameReaderPayloads.tryReadConfig(msg.body, 0, msg.body.size)
            assertTrue(parsed.isOk)
            deliveredConfigs.add(parsed.value!!)
        }

        val scratch = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val dummyHeader = FrameHeader(ProtocolConstants.VERSION_1, MessageType.CONFIG, FrameFlags.RELIABLE, 1L, 1L)
        val written = FrameWriter.tryWriteConfig(scratch, 0, dummyHeader, ReliablePrefix(1, 0, 0), config)
        assertTrue(written > 0)
        val bodyOffset = ProtocolConstants.HEADER_SIZE + ProtocolConstants.RELIABLE_PREFIX_SIZE

        val msgId = sender.trySend(MessageType.CONFIG, scratch, bodyOffset, ProtocolConstants.CONFIG_BODY_SIZE)
        assertEquals(1, msgId)
        assertEquals(0, sender.pendingSendCount)
        assertEquals(listOf(config), deliveredConfigs)
    }

    @Test
    fun trySend_acceptsKeyboardFrames() {
        val clock = FakeClock()
        val sender = ControlChannel(clock)
        val sentTypes = ArrayList<MessageType>()
        sender.onTransmit = { tx -> sentTypes.add(tx.type) }

        val body = ByteArray(ProtocolConstants.KEYBOARD_BODY_SIZE)
        body[0] = KeyboardAction.DOWN.toByte()
        body[1] = (PcKeyCode.SPACE.code and 0xFF).toByte()
        val msgId = sender.trySend(MessageType.KEYBOARD, body, 0, body.size)
        assertEquals(1, msgId)
        assertEquals(listOf(MessageType.KEYBOARD), sentTypes)
        assertEquals(1, sender.pendingSendCount)
        assertTrue(sender.receiveAck(msgId))
        assertEquals(0, sender.pendingSendCount)
    }

    @Test
    fun cancelPendingByType_removesOnlyMatchingType() {
        val clock = FakeClock()
        val channel = ControlChannel(clock)
        val kbBody = ByteArray(ProtocolConstants.KEYBOARD_BODY_SIZE)
        val cfgBody = ByteArray(ProtocolConstants.CONFIG_BODY_SIZE)
        val byeBody = ByteArray(ProtocolConstants.BYE_BODY_SIZE)
        val hsBody = ByteArray(4)

        val kbId1 = channel.trySend(MessageType.KEYBOARD, kbBody, 0, kbBody.size)
        val cfgId = channel.trySend(MessageType.CONFIG, cfgBody, 0, cfgBody.size)
        val kbId2 = channel.trySend(MessageType.KEYBOARD, kbBody, 0, kbBody.size)
        val byeId = channel.trySend(MessageType.BYE, byeBody, 0, byeBody.size)
        val hsId = channel.trySend(MessageType.HS_MSG, hsBody, 0, hsBody.size)
        assertEquals(5, channel.pendingSendCount)

        val removed = channel.cancelPendingByType(MessageType.KEYBOARD)
        assertEquals(2, removed)
        assertEquals(3, channel.pendingSendCount)

        assertFalse(channel.receiveAck(kbId1))
        assertFalse(channel.receiveAck(kbId2))
        assertTrue(channel.receiveAck(cfgId))
        assertTrue(channel.receiveAck(byeId))
        assertTrue(channel.receiveAck(hsId))
        assertEquals(0, channel.pendingSendCount)
    }
}
