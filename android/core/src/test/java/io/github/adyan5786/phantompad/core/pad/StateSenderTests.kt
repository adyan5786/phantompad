package io.github.adyan5786.phantompad.core.pad

import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MutableFrameHeader
import io.github.adyan5786.phantompad.core.protocol.MutableStatePayload
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory

class StateSenderTests {

    private data class SentFrame(
        val timeMs: Long,
        val counter: Long,
        val buttons: Int,
        val latch: Int,
        val leftX: Short,
        val timestampUs: Long,
    )

    private fun captureSink(clock: FakeClock, out: MutableList<SentFrame>): StateFrameSink {
        val h = MutableFrameHeader()
        val p = MutableStatePayload()
        return StateFrameSink { buf, len ->
            assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadStateFrame(buf, 0, len, h, p))
            assertEquals(ProtocolConstants.VERSION_1, h.version)
            assertEquals(MessageType.STATE.code, h.typeCode)
            assertEquals(FrameFlags.ACK_REQ, h.flags)
            out.add(SentFrame(clock.nowNs() / 1_000_000L, h.counter, p.buttons, p.latch, p.leftX, p.phoneTimestampUs))
        }
    }

    @Test
    fun sendsImmediatelyOnChange_andCoalescesWithin8MsWithSingleSlotOverwrite() {
        val clock = FakeClock()
        val sent = ArrayList<SentFrame>()
        val sender = StateSender(clock, 0xCAFEBABEL, captureSink(clock, sent))

        sender.submitState(PadState(PadButtons.A, 100, 0, 0, 0, 0, 0))
        assertEquals(1, sent.size)
        assertEquals(1L, sent[0].counter)
        assertEquals(100.toShort(), sent[0].leftX)

        // Rapid updates within 8 ms window: newest overwrites mailbox.
        clock.advanceMs(2)
        sender.submitState(PadState(PadButtons.A, 200, 0, 0, 0, 0, 0))
        clock.advanceMs(3)
        sender.submitState(PadState(PadButtons.A or PadButtons.B, 300, 0, 0, 0, 0, 0))
        clock.advanceMs(2)
        sender.submitState(PadState(PadButtons.A, 400, 0, 0, 0, 0, 0))
        assertEquals(1, sent.size)

        // At t=8 ms, coalesced newest state (400) is sent, with B preserved in latch!
        clock.advanceMs(1)
        assertEquals(2, sent.size)
        assertEquals(8L, sent[1].timeMs)
        assertEquals(2L, sent[1].counter)
        assertEquals(400.toShort(), sent[1].leftX)
        assertEquals(PadButtons.A, sent[1].buttons)
        assertEquals(PadButtons.A or PadButtons.B, sent[1].latch)

        // After 10 ms (>= 8 ms), next change sends immediately.
        clock.advanceMs(10)
        sender.submitState(PadState(PadButtons.A, 500, 0, 0, 0, 0, 0))
        assertEquals(3, sent.size)
        assertEquals(18L, sent[2].timeMs)
        assertEquals(3L, sent[2].counter)
        assertEquals(500.toShort(), sent[2].leftX)

        sender.close()
    }

    @Test
    fun idleHeartbeatEvery33Ms_producesNoExtraWorkOrTimers() {
        val clock = FakeClock()
        val sent = ArrayList<SentFrame>()
        val sender = StateSender(clock, 1L, captureSink(clock, sent))

        // Before start or first input: idle produces zero work.
        clock.advanceMs(500)
        assertEquals(0, sent.size)
        assertEquals(0L, clock.callbackInvocations)
        assertEquals(0, clock.pendingCount)

        // Submit initial state at t=500 ms.
        sender.submitState(PadState.NEUTRAL)
        assertEquals(1, sent.size)
        assertEquals(1, clock.pendingCount)

        val callbacksBeforeIdle = clock.callbackInvocations
        // Advance 330 ms -> exactly 10 heartbeats at 33 ms intervals, and zero extra wakeups.
        clock.advanceMs(330)
        assertEquals(11, sent.size)
        assertEquals(10L, sender.heartbeatCount)
        assertEquals(10L, clock.callbackInvocations - callbacksBeforeIdle)
        for (i in 1 until sent.size) {
            assertEquals(33L, sent[i].timeMs - sent[i - 1].timeMs)
            assertEquals(sent[i - 1].counter + 1L, sent[i].counter)
        }

        // Duplicate identical state while idle does not trigger extra send or reset timers.
        sender.submitState(PadState.NEUTRAL)
        assertEquals(11, sent.size)

        sender.close()
        assertEquals(0, clock.pendingCount)
        clock.advanceMs(200)
        assertEquals(11, sent.size)
    }

    @Test
    fun tapWithinCoalesceWindow_setsLatchAndClearsOnlyWhenAcked() {
        val clock = FakeClock()
        val sent = ArrayList<SentFrame>()
        val sender = StateSender(clock, 1L, captureSink(clock, sent))

        sender.submitState(PadState.NEUTRAL) // counter 1 at t=0
        sender.onAck(1L)
        assertEquals(0, sender.activeLatch)

        // Tap A and release inside 8 ms window -> mailbox returns to NEUTRAL, but latch=A must send at t=8!
        clock.advanceMs(2)
        sender.submitState(PadState(PadButtons.A, 0, 0, 0, 0, 0, 0))
        clock.advanceMs(2)
        sender.submitState(PadState.NEUTRAL)
        clock.advanceMs(4) // t=8 ms

        assertEquals(2, sent.size)
        assertEquals(2L, sent[1].counter)
        assertEquals(PadButtons.NONE, sent[1].buttons)
        assertEquals(PadButtons.A, sent[1].latch)

        // Simulate packet 2 lost; tap B at t=18 -> counter 3 carries both A and B in latch.
        clock.advanceMs(10) // t=18 ms
        sender.submitState(PadState(PadButtons.B, 0, 0, 0, 0, 0, 0))
        assertEquals(3, sent.size)
        assertEquals(PadButtons.A or PadButtons.B, sent[2].latch)

        // Partial ack for counter 2 clears A (pressed for <= 2), preserves B (pressed for 3).
        sender.onAck(2L)
        assertEquals(PadButtons.B, sender.activeLatch)

        // Stale or future acks are ignored.
        sender.onAck(1L)
        sender.onAck(99L)
        assertEquals(PadButtons.B, sender.activeLatch)

        // Ack for counter 3 clears B; next heartbeat has latch=0.
        sender.onAck(3L)
        assertEquals(0, sender.activeLatch)
        clock.advanceMs(33)
        assertEquals(0, sent.last().latch)

        sender.close()
    }

    @Test
    fun heldButtonAckedWhileDown_doesNotLatchOnRelease() {
        val clock = FakeClock()
        val sent = ArrayList<SentFrame>()
        val sender = StateSender(clock, 1L, captureSink(clock, sent))

        sender.submitState(PadState(PadButtons.X, 0, 0, 0, 0, 0, 0)) // counter 1
        sender.onAck(1L)
        assertEquals(0, sender.activeLatch)

        clock.advanceMs(10)
        sender.submitState(PadState.NEUTRAL) // counter 2
        assertEquals(2, sent.size)
        assertEquals(PadButtons.NONE, sent[1].buttons)
        assertEquals(PadButtons.NONE, sent[1].latch)
        sender.close()
    }

    @Test
    fun sendPath_allocatesZeroBytes() {
        val clock = FakeClock()
        val header = MutableFrameHeader()
        val payload = MutableStatePayload()
        var lastLen = 0
        var lastCounter = 0L
        val sink = StateFrameSink { buf, len ->
            lastLen = len
            if (FrameReader.tryReadStateFrame(buf, 0, len, header, payload) == ProtocolErrorCode.NONE) {
                lastCounter = header.counter
            }
        }
        val sender = StateSender(clock, 0x12345678L, sink)

        // Warm up JIT & FakeClock pool across all branches (immediate, coalesce, heartbeat, ack).
        for (i in 0 until 1000) {
            sender.submitState(PadButtons.A, i, -i, i * 2, -i * 2, 100, 200)
            clock.advanceMs(4)
            sender.submitState(PadButtons.NONE, i + 1, -i, i * 2, -i * 2, 0, 0)
            clock.advanceMs(4)
            sender.onAck(sender.lastSentCounter)
            if (i % 50 == 0) {
                clock.advanceMs(35)
            }
        }
        clock.advanceMs(40)

        val mxBean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        val measureAlloc = mxBean != null && mxBean.isThreadAllocatedMemorySupported
        val before = if (measureAlloc) mxBean!!.currentThreadAllocatedBytes else 0L

        for (i in 0 until 1000) {
            sender.submitState(PadButtons.A, i, -i, i * 2, -i * 2, 100, 200)
            clock.advanceMs(4)
            sender.submitState(PadButtons.NONE, i + 1, -i, i * 2, -i * 2, 0, 0)
            clock.advanceMs(4)
            sender.onAck(sender.lastSentCounter)
            if (i % 50 == 0) {
                clock.advanceMs(35) // Trigger idle heartbeat in steady state too.
            }
        }

        val after = if (measureAlloc) mxBean!!.currentThreadAllocatedBytes else 0L
        assertEquals(ProtocolConstants.HEADER_SIZE + ProtocolConstants.STATE_PAYLOAD_SIZE, lastLen)
        assertTrue(lastCounter >= 1000L)
        if (measureAlloc) {
            assertEquals(0L, after - before)
        }
        sender.close()
    }
}
