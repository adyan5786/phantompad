package io.github.adyan5786.phantompad.core.protocol

import io.github.adyan5786.phantompad.core.AllocationProbe
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.PadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.Random

class FrameFuzzAndRoundTripTests {

    @Test
    fun allMessageTypes_roundTripEquality() {
        val buf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val b16a = Bytes16.tryFrom(ByteArray(16) { (it + 1).toByte() })!!
        val b16b = Bytes16.tryFrom(ByteArray(16) { (16 - it).toByte() })!!

        fun h(t: MessageType, f: Int = FrameFlags.NONE) = FrameHeader(1, t, f, 0xCAFEBABEL, 99L)
        val rel = ReliablePrefix(42, 2, 0)
        val hr = MutableHeaderResult()

        val stateIn = StatePayload.fromPadState(
            PadState(PadButtons.A or PadButtons.GUIDE, -12345, 32767, 500, -32768, 255, 1),
            PadButtons.START,
            1234567890L,
        )
        var n = FrameWriter.tryWriteState(buf, 0, h(MessageType.STATE, FrameFlags.ACK_REQ), stateIn)
        assertTrue(n > 0)
        val mutH = MutableFrameHeader()
        val mutS = MutableStatePayload()
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadStateFrame(buf, 0, n, mutH, mutS))
        assertEquals(h(MessageType.STATE, FrameFlags.ACK_REQ), mutH.toImmutable())
        assertEquals(stateIn, mutS.toImmutable())

        val ackIn = AckPayload(77L, 88888L, 100L, 2L, 1L, 45, 3, 9)
        n = FrameWriter.tryWriteAck(buf, 0, h(MessageType.ACK), ackIn)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(ackIn, FrameReaderPayloads.tryReadAck(buf, hr.payloadOffset, hr.payloadLength).value)

        val pingIn = PingPayload(999999L)
        n = FrameWriter.tryWritePing(buf, 0, h(MessageType.PING, FrameFlags.ACK_REQ), pingIn)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(pingIn, FrameReaderPayloads.tryReadPing(buf, hr.payloadOffset, hr.payloadLength).value)

        val pongIn = PongPayload(999999L, 1000500L)
        n = FrameWriter.tryWritePong(buf, 0, h(MessageType.PONG), pongIn)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(pongIn, FrameReaderPayloads.tryReadPong(buf, hr.payloadOffset, hr.payloadLength).value)

        val byeIn = ByePayload(ByeReason.ERROR, ProtocolErrorCode.TIMEOUT.code, 0)
        n = FrameWriter.tryWriteBye(buf, 0, h(MessageType.BYE), byeIn, null)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryUnwrapReliable(buf, hr))
        assertTrue(!hr.hasReliable)
        assertEquals(byeIn, FrameReaderPayloads.tryReadBye(buf, hr.bodyOffset, hr.bodyLength).value)

        n = FrameWriter.tryWriteBye(buf, 0, h(MessageType.BYE, FrameFlags.RELIABLE), byeIn, rel)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryUnwrapReliable(buf, hr))
        assertTrue(hr.hasReliable)
        assertEquals(rel, hr.reliable.toImmutable())
        assertEquals(byeIn, FrameReaderPayloads.tryReadBye(buf, hr.bodyOffset, hr.bodyLength).value)

        val errIn = ErrorPayload(ProtocolErrorCode.BUSY.code, 0x40, 1, 1, 1, 7, 123L)
        n = FrameWriter.tryWriteError(buf, 0, h(MessageType.ERROR), errIn)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(errIn, FrameReaderPayloads.tryReadError(buf, hr.payloadOffset, hr.payloadLength).value)

        val helloIn = HelloPayload(1, 1, ProtocolCapabilities.ENCRYPT or ProtocolCapabilities.RUMBLE, b16a, b16b, 120)
        val helloAckIn = HelloAckPayload(1, 1, 1, true, ProtocolCapabilities.RUMBLE, 120, b16b, b16a)
        assertEquals(-1, FrameWriter.tryWriteHello(buf, 0, h(MessageType.HELLO, FrameFlags.ACK_REQ), helloIn))
        assertEquals(-1, FrameWriter.tryWriteHelloAck(buf, 0, h(MessageType.HELLO_ACK), helloAckIn))
        assertEquals(ProtocolErrorCode.UNKNOWN_TYPE, FrameReaderPayloads.tryReadHello(buf, 0, ProtocolConstants.HELLO_PAYLOAD_SIZE).error)
        assertEquals(ProtocolErrorCode.UNKNOWN_TYPE, FrameReaderPayloads.tryReadHelloAck(buf, 0, ProtocolConstants.HELLO_ACK_PAYLOAD_SIZE).error)

        val prevDevLink = ProtocolConstants.devLinkEnabled
        ProtocolConstants.devLinkEnabled = true
        try {
            n = FrameWriter.tryWriteHello(buf, 0, h(MessageType.HELLO, FrameFlags.ACK_REQ), helloIn)
            assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
            assertEquals(helloIn, FrameReaderPayloads.tryReadHello(buf, hr.payloadOffset, hr.payloadLength).value)

            n = FrameWriter.tryWriteHelloAck(buf, 0, h(MessageType.HELLO_ACK), helloAckIn)
            assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
            assertEquals(helloAckIn, FrameReaderPayloads.tryReadHelloAck(buf, hr.payloadOffset, hr.payloadLength).value)
        } finally {
            ProtocolConstants.devLinkEnabled = prevDevLink
        }

        val hsMsgIn = HsMsgPayload(HsPattern.XX, 2, ByteArray(32) { it.toByte() })
        n = FrameWriter.tryWriteHsMsg(buf, 0, h(MessageType.HS_MSG, FrameFlags.RELIABLE), rel, hsMsgIn)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryUnwrapReliable(buf, hr))
        assertEquals(hsMsgIn, FrameReaderPayloads.tryReadHsMsg(buf, hr.bodyOffset, hr.bodyLength).value)

        val dReqIn = DiscoverReqPayload(1, 1, 0, 0xDEADBEEFL)
        n = FrameWriter.tryWriteDiscoverReq(buf, 0, h(MessageType.DISCOVER_REQ), dReqIn)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(dReqIn, FrameReaderPayloads.tryReadDiscoverReq(buf, hr.payloadOffset, hr.payloadLength).value)

        val dRespIn = DiscoverRespPayload(1, 1, 45821, 0xDEADBEEFL, b16a, ProtocolCapabilities.ENCRYPT, true, "Desktop-Host")
        n = FrameWriter.tryWriteDiscoverResp(buf, 0, h(MessageType.DISCOVER_RESP), dRespIn)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(dRespIn, FrameReaderPayloads.tryReadDiscoverResp(buf, hr.payloadOffset, hr.payloadLength).value)

        val cfgIn = ConfigPayload(240, 60, ConfigFeatures.RUMBLE or ConfigFeatures.MOTION)
        n = FrameWriter.tryWriteConfig(buf, 0, h(MessageType.CONFIG, FrameFlags.RELIABLE), rel, cfgIn)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryUnwrapReliable(buf, hr))
        assertEquals(cfgIn, FrameReaderPayloads.tryReadConfig(buf, hr.bodyOffset, hr.bodyLength).value)

        val layoutIn = LayoutPayload(0x12345678L, 1, 3, "{\"btn\":\"A\"}".toByteArray(Charsets.UTF_8))
        n = FrameWriter.tryWriteLayout(buf, 0, h(MessageType.LAYOUT, FrameFlags.RELIABLE), rel, layoutIn)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryUnwrapReliable(buf, hr))
        assertEquals(layoutIn, FrameReaderPayloads.tryReadLayout(buf, hr.bodyOffset, hr.bodyLength).value)

        val rumbleIn = RumblePayload(50000, 12000, 300)
        n = FrameWriter.tryWriteRumble(buf, 0, h(MessageType.RUMBLE), rumbleIn)
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(rumbleIn, FrameReaderPayloads.tryReadRumble(buf, hr.payloadOffset, hr.payloadLength).value)

        val kbIn = KeyboardPayload(KeyboardAction.TAP, PcKeyCode.C.code, KeyboardModifiers.CTRL or KeyboardModifiers.SHIFT)
        n = FrameWriter.tryWriteKeyboard(buf, 0, h(MessageType.KEYBOARD, FrameFlags.RELIABLE), rel, kbIn)
        assertTrue(n > 0)
        val mutRel = MutableReliablePrefix()
        val mutKb = MutableKeyboardPayload()
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadKeyboardFrame(buf, 0, n, mutH, mutRel, mutKb))
        assertEquals(rel, mutRel.toImmutable())
        assertEquals(kbIn, mutKb.toImmutable())

        val mouseIn = MousePayload(-120, 45, 120, -60, MouseButtons.LEFT or MouseButtons.FORWARD)
        n = FrameWriter.tryWriteMouse(buf, 0, h(MessageType.MOUSE), mouseIn)
        assertTrue(n > 0)
        val mutMouse = MutableMousePayload()
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadMouseFrame(buf, 0, n, mutH, mutMouse))
        assertEquals(mouseIn, mutMouse.toImmutable())
    }

    @Test
    fun randomBuffers_tenThousandUpToTwoKilobytes_neverThrowAndNeverReadOutOfBounds() {
        val rng = Random(20261204L)
        val buffer = ByteArray(2048)
        val slice = ByteArray(2048)
        val streamRes = MutableStreamResult()
        val headerRes = MutableHeaderResult()
        val mutH = MutableFrameHeader()
        val mutS = MutableStatePayload()

        for (i in 0 until 10_000) {
            val len = rng.nextInt(buffer.size + 1)
            rng.nextBytes(slice)
            System.arraycopy(slice, 0, buffer, 0, len)

            FrameReader.tryReadStreamLength(buffer, 0, len, streamRes)
            FrameReader.tryReadStreamFrame(buffer, 0, len, streamRes)
            FrameReader.tryReadStateFrame(buffer, 0, len, mutH, mutS)
            FrameReader.tryReadEncryptedHeader(buffer, 0, len, headerRes)
            tryParseFullFrame(buffer, 0, len)
        }
    }

    @Test
    fun stateEncodeAndDecode_allocateZeroBytes() {
        val buffer = ByteArray(ProtocolConstants.HEADER_SIZE + ProtocolConstants.STATE_PAYLOAD_SIZE)
        val txHeader = MutableFrameHeader(1, MessageType.STATE.code, FrameFlags.ACK_REQ, 0x12345678L, 1L)
        val txState = MutableStatePayload().apply {
            setFromPadState(
                PadState(PadButtons.A or PadButtons.RB, -1000, 2000, -3000, 4000, 100, 200),
                PadButtons.A,
                500_000L,
            )
        }
        val rxHeader = MutableFrameHeader()
        val rxState = MutableStatePayload()

        var allOk = true
        val minBytes = AllocationProbe.minAllocatedBytes {
            val written = FrameWriter.tryWriteState(buffer, 0, txHeader, txState)
            if (written <= 0 ||
                FrameReader.tryReadStateFrame(buffer, 0, written, rxHeader, rxState) != ProtocolErrorCode.NONE ||
                rxState.buttons != txState.buttons ||
                rxState.leftX != txState.leftX ||
                rxState.phoneTimestampUs != txState.phoneTimestampUs
            ) {
                allOk = false
            }
        }

        assertTrue(allOk)
        assertEquals(0L, minBytes)
    }

    @Test
    fun keyboardAndMouseEncodeAndDecode_allocateZeroBytes() {
        val kbBuf = ByteArray(ProtocolConstants.HEADER_SIZE + ProtocolConstants.RELIABLE_PREFIX_SIZE + ProtocolConstants.KEYBOARD_BODY_SIZE)
        val mouseBuf = ByteArray(ProtocolConstants.HEADER_SIZE + ProtocolConstants.MOUSE_PAYLOAD_SIZE)
        val txKbHeader = MutableFrameHeader(1, MessageType.KEYBOARD.code, FrameFlags.RELIABLE, 0x12345678L, 2L)
        val txRel = MutableReliablePrefix(5, 0, 0)
        val txKb = MutableKeyboardPayload(KeyboardAction.TAP, PcKeyCode.C.code, KeyboardModifiers.CTRL)
        val txMouseHeader = MutableFrameHeader(1, MessageType.MOUSE.code, FrameFlags.NONE, 0x12345678L, 3L)
        val txMouse = MutableMousePayload(120, -45, 120, -60, MouseButtons.LEFT or MouseButtons.MIDDLE)
        val rxHeader = MutableFrameHeader()
        val rxRel = MutableReliablePrefix()
        val rxKb = MutableKeyboardPayload()
        val rxMouse = MutableMousePayload()

        var allOk = true
        val minBytes = AllocationProbe.minAllocatedBytes {
            val kn = FrameWriter.tryWriteKeyboard(kbBuf, 0, txKbHeader, txRel, txKb)
            val mn = FrameWriter.tryWriteMouse(mouseBuf, 0, txMouseHeader, txMouse)
            if (kn <= 0 || mn <= 0 ||
                FrameReader.tryReadKeyboardFrame(kbBuf, 0, kn, rxHeader, rxRel, rxKb) != ProtocolErrorCode.NONE ||
                rxKb.keyCode != txKb.keyCode ||
                FrameReader.tryReadMouseFrame(mouseBuf, 0, mn, rxHeader, rxMouse) != ProtocolErrorCode.NONE ||
                rxMouse.dx != txMouse.dx
            ) {
                allOk = false
            }
        }

        assertTrue(allOk)
        assertEquals(0L, minBytes)
    }

    @Test
    fun reservedBitsAndBoundaryChecks_areEnforcedWithoutThrowing() {
        val buf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val hr = MutableHeaderResult()
        val mutH = MutableFrameHeader()
        val mutS = MutableStatePayload()

        val highFlagsHeader = FrameHeader(1, MessageType.PING, 0xFC, 1L, 1L)
        val n = FrameWriter.tryWritePing(buf, 0, highFlagsHeader, PingPayload(42L))
        assertTrue(n > 0)
        assertEquals(FrameFlags.ACK_REQ, buf[4].toInt() and 0xFF)
        buf[4] = 0xFF.toByte()
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(buf, 0, n, hr))
        assertEquals(FrameFlags.ENCRYPTED or FrameFlags.RELIABLE or FrameFlags.ACK_REQ, hr.header.flags)

        val rawState = StatePayload(0x8001, 0x8002, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1L)
        val sn = FrameWriter.tryWriteState(buf, 0, FrameHeader(1, MessageType.STATE, FrameFlags.NONE, 1L, 1L), rawState)
        assertTrue(sn > 0)
        buf[ProtocolConstants.HEADER_SIZE + 1] = (buf[ProtocolConstants.HEADER_SIZE + 1].toInt() or 0x80).toByte()
        buf[ProtocolConstants.HEADER_SIZE + 3] = (buf[ProtocolConstants.HEADER_SIZE + 3].toInt() or 0x80).toByte()
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadStateFrame(buf, 0, sn, mutH, mutS))
        assertEquals(PadButtons.A, mutS.buttons)
        assertEquals(PadButtons.B, mutS.latch)

        assertEquals(-1, FrameWriter.tryWriteHeader(ByteArray(16), 0, FrameHeader(1, MessageType.PING, FrameFlags.NONE, 0L, 0L)))
        assertEquals(-1, FrameWriter.tryWriteState(ByteArray(52), 0, FrameHeader(1, MessageType.STATE, FrameFlags.NONE, 0L, 0L), rawState))
        assertEquals(-1, FrameWriter.tryWriteReliablePrefix(buf, 0, ReliablePrefix(0, 0)))
        assertEquals(-1, FrameWriter.tryWriteConfig(buf, 0, FrameHeader(1, MessageType.CONFIG, FrameFlags.RELIABLE, 1L, 1L), ReliablePrefix(1, 0), ConfigPayload(0, 0, ConfigFeatures.NONE)))
        assertEquals(-1, FrameWriter.tryWriteConfig(buf, 0, FrameHeader(1, MessageType.CONFIG, FrameFlags.RELIABLE, 1L, 1L), ReliablePrefix(1, 0), ConfigPayload(1001, 0, ConfigFeatures.NONE)))

        val encZeroCounter = FrameHeader(1, MessageType.StateSafe, FrameFlags.ENCRYPTED, 1L, 0L)
        assertTrue(FrameWriter.tryWriteHeader(buf, 0, encZeroCounter) > 0)
        val encErr = FrameReader.tryReadEncryptedHeader(buf, 0, ProtocolConstants.HEADER_SIZE + ProtocolConstants.AEAD_TAG_SIZE, hr)
        assertEquals(ProtocolErrorCode.REPLAY_DETECTED, encErr)
    }

    @Test
    fun mutatedValidFramesAndHsMsg_boundedTimeAndAllocation_neverThrow() {
        val corpus = buildValidFrameCorpus()
        val rng = Random(20261211L)
        val work = ByteArray(2048)
        val streamRes = MutableStreamResult()
        val headerRes = MutableHeaderResult()
        val mutH = MutableFrameHeader()
        val mutS = MutableStatePayload()
        val iterations = 5_000

        for (i in 0 until 2_000) {
            val off = rng.nextInt(16)
            val len = prepareMutatedInput(rng, corpus, work, off)
            exerciseZeroAllocReaders(work, off, len, streamRes, headerRes, mutH, mutS)
            tryParseFullFrame(work, off, len)
        }

        val mxBean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        val measureAlloc = mxBean != null && mxBean.isThreadAllocatedMemorySupported
        val t0 = System.nanoTime()
        val beforeZero = if (measureAlloc) mxBean!!.currentThreadAllocatedBytes else 0L
        for (i in 0 until iterations) {
            val off = rng.nextInt(16)
            val len = prepareMutatedInput(rng, corpus, work, off)
            exerciseZeroAllocReaders(work, off, len, streamRes, headerRes, mutH, mutS)
        }
        val zeroAlloc = if (measureAlloc) mxBean!!.currentThreadAllocatedBytes - beforeZero else 0L

        val beforeFull = if (measureAlloc) mxBean!!.currentThreadAllocatedBytes else 0L
        for (i in 0 until iterations) {
            val off = rng.nextInt(16)
            val len = prepareMutatedInput(rng, corpus, work, off)
            tryParseFullFrame(work, off, len)
        }
        val fullAlloc = if (measureAlloc) mxBean!!.currentThreadAllocatedBytes - beforeFull else 0L
        val elapsedNs = System.nanoTime() - t0

        assertTrue("Fuzz took ${elapsedNs / 1_000_000} ms", elapsedNs < 5_000_000_000L)
        if (measureAlloc) {
            assertTrue("Zero-alloc reader allocated $zeroAlloc", zeroAlloc <= 1024L)
            assertTrue("Full reader allocated $fullAlloc", fullAlloc <= iterations * 512L)
        }
    }

    private fun exerciseZeroAllocReaders(
        work: ByteArray, off: Int, len: Int,
        sr: MutableStreamResult, hr: MutableHeaderResult, mh: MutableFrameHeader, ms: MutableStatePayload,
    ) {
        FrameReader.tryReadStreamLength(work, off, len, sr)
        FrameReader.tryReadStreamFrame(work, off, len, sr)
        FrameReader.tryReadStateFrame(work, off, len, mh, ms)
        FrameReader.tryReadEncryptedHeader(work, off, len, hr)
        if (FrameReader.tryReadHeader(work, off, len, hr) == ProtocolErrorCode.NONE) {
            FrameReader.tryUnwrapReliable(work, hr)
        }
    }

    private fun prepareMutatedInput(rng: Random, corpus: Array<ByteArray>, work: ByteArray, off: Int): Int {
        val maxLen = work.size - off
        val mode = rng.nextInt(4)
        if (mode == 0) {
            val len = rng.nextInt(maxLen + 1)
            for (i in off until off + len) work[i] = rng.nextInt(256).toByte()
            return len
        }
        val seed = corpus[rng.nextInt(corpus.size)]
        System.arraycopy(seed, 0, work, off, seed.size)
        var lenOut = seed.size
        repeat(rng.nextInt(4) + 1) {
            val idx = off + rng.nextInt(lenOut)
            work[idx] = (work[idx].toInt() xor (1 shl rng.nextInt(8))).toByte()
        }
        if (mode == 2) lenOut = rng.nextInt(lenOut)
        else if (mode == 3) {
            val extra = rng.nextInt(maxLen - lenOut) + 1
            for (i in off + lenOut until off + lenOut + extra) work[i] = rng.nextInt(256).toByte()
            lenOut += extra
        }
        return lenOut
    }

    private fun buildValidFrameCorpus(): Array<ByteArray> {
        val buf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        fun h(t: MessageType, f: Int = FrameFlags.NONE) = FrameHeader(1, t, f, 0x12345678L, 7L)
        val rel = ReliablePrefix(1, 0)
        val out = ArrayList<ByteArray>()
        fun add(n: Int) { if (n > 0) out.add(buf.copyOf(n)) }
        add(FrameWriter.tryWriteState(buf, 0, h(MessageType.STATE), StatePayload.fromPadState(PadState.NEUTRAL, 0, 1L)))
        add(FrameWriter.tryWriteAck(buf, 0, h(MessageType.ACK), AckPayload(1, 1, 1, 0, 0, 5, 0, 0)))
        add(FrameWriter.TryWritePingSafe(buf, h(MessageType.PING)))
        add(FrameWriter.tryWritePong(buf, 0, h(MessageType.PONG), PongPayload(42, 43)))
        add(FrameWriter.tryWriteBye(buf, 0, h(MessageType.BYE, FrameFlags.RELIABLE), ByePayload(ByeReason.USER, 0), rel))
        add(FrameWriter.tryWriteError(buf, 0, h(MessageType.ERROR), ErrorPayload(ProtocolErrorCode.BUSY.code, 1, 1, 1, 1, 0, 0)))
        add(FrameWriter.tryWriteHsMsg(buf, 0, h(MessageType.HS_MSG, FrameFlags.RELIABLE), rel, HsMsgPayload(HsPattern.XX, 0, ByteArray(32))))
        add(FrameWriter.tryWriteHsMsg(buf, 0, h(MessageType.HS_MSG, FrameFlags.RELIABLE), rel, HsMsgPayload(HsPattern.IK, 1, ByteArray(48))))
        add(FrameWriter.tryWriteDiscoverReq(buf, 0, h(MessageType.DISCOVER_REQ), DiscoverReqPayload(1, 1, 0, 99L)))
        add(FrameWriter.tryWriteDiscoverResp(buf, 0, h(MessageType.DISCOVER_RESP), DiscoverRespPayload(1, 1, 45821, 99L, Bytes16.tryFrom(ByteArray(16))!!, ProtocolCapabilities.ENCRYPT, false, "Host")))
        add(FrameWriter.tryWriteConfig(buf, 0, h(MessageType.CONFIG, FrameFlags.RELIABLE), rel, ConfigPayload(125, 300, ConfigFeatures.RUMBLE)))
        add(FrameWriter.tryWriteLayout(buf, 0, h(MessageType.LAYOUT, FrameFlags.RELIABLE), rel, LayoutPayload(1L, 0, 1, byteArrayOf(1, 2, 3))))
        add(FrameWriter.tryWriteRumble(buf, 0, h(MessageType.RUMBLE), RumblePayload(100, 200, 50)))
        add(FrameWriter.tryWriteKeyboard(buf, 0, h(MessageType.KEYBOARD, FrameFlags.RELIABLE), rel, KeyboardPayload(KeyboardAction.TAP, PcKeyCode.A.code, KeyboardModifiers.CTRL)))
        add(FrameWriter.tryWriteMouse(buf, 0, h(MessageType.MOUSE), MousePayload(10, -10, 120, 0, MouseButtons.LEFT)))
        return out.toTypedArray()
    }

    private fun FrameWriter.TryWritePingSafe(buf: ByteArray, h: FrameHeader) = tryWritePing(buf, 0, h, PingPayload(42L))

    private val MessageType.Companion.StateSafe: MessageType get() = MessageType.STATE
}
