package io.github.adyan5786.phantompad.core.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

internal fun tryParseFullFrame(frame: ByteArray, offset: Int, length: Int): ProtocolErrorCode {
    val headerRes = MutableHeaderResult()
    val err = FrameReader.tryReadHeader(frame, offset, length, headerRes)
    if (err != ProtocolErrorCode.NONE) return err
    return tryParsePayload(frame, headerRes)
}

internal fun tryParsePayload(frame: ByteArray, headerRes: MutableHeaderResult): ProtocolErrorCode {
    if ((headerRes.header.flags and FrameFlags.ENCRYPTED) != 0) {
        return ProtocolErrorCode.MALFORMED_FRAME
    }
    val unwrapErr = FrameReader.tryUnwrapReliable(frame, headerRes)
    if (unwrapErr != ProtocolErrorCode.NONE) return unwrapErr

    val bOff = headerRes.bodyOffset
    val bLen = headerRes.bodyLength
    return when (headerRes.header.type) {
        MessageType.STATE -> FrameReader.tryReadState(frame, bOff, bLen, MutableStatePayload())
        MessageType.KEYBOARD -> FrameReader.tryReadKeyboard(frame, bOff, bLen, MutableKeyboardPayload())
        MessageType.MOUSE -> FrameReader.tryReadMouse(frame, bOff, bLen, MutableMousePayload())
        MessageType.ACK -> FrameReaderPayloads.tryReadAck(frame, bOff, bLen).error
        MessageType.PING -> FrameReaderPayloads.tryReadPing(frame, bOff, bLen).error
        MessageType.PONG -> FrameReaderPayloads.tryReadPong(frame, bOff, bLen).error
        MessageType.BYE -> FrameReaderPayloads.tryReadBye(frame, bOff, bLen).error
        MessageType.ERROR -> FrameReaderPayloads.tryReadError(frame, bOff, bLen).error
        MessageType.HELLO -> FrameReaderPayloads.tryReadHello(frame, bOff, bLen).error
        MessageType.HELLO_ACK -> FrameReaderPayloads.tryReadHelloAck(frame, bOff, bLen).error
        MessageType.HS_MSG -> FrameReaderPayloads.tryReadHsMsg(frame, bOff, bLen).error
        MessageType.DISCOVER_REQ -> FrameReaderPayloads.tryReadDiscoverReq(frame, bOff, bLen).error
        MessageType.DISCOVER_RESP -> FrameReaderPayloads.tryReadDiscoverResp(frame, bOff, bLen).error
        MessageType.CONFIG -> FrameReaderPayloads.tryReadConfig(frame, bOff, bLen).error
        MessageType.LAYOUT -> FrameReaderPayloads.tryReadLayout(frame, bOff, bLen).error
        MessageType.RUMBLE -> FrameReaderPayloads.tryReadRumble(frame, bOff, bLen).error
        else -> ProtocolErrorCode.UNKNOWN_TYPE
    }
}

internal fun assertPayloadAndReencode(
    header: FrameHeader,
    reliable: ReliablePrefix?,
    frame: ByteArray,
    bodyOffset: Int,
    bodyLength: Int,
    expected: Map<String, JsonVal>,
    destination: ByteArray,
): Int {
    return when (header.type) {
        MessageType.STATE -> {
            val stateMut = MutableStatePayload()
            assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadState(frame, bodyOffset, bodyLength, stateMut))
            val state = stateMut.toImmutable()
            assertEquals(expected.int("buttons"), state.buttons)
            assertEquals(expected.int("latch"), state.latch)
            assertEquals(expected.int("leftX").toShort(), state.leftX)
            assertEquals(expected.int("leftY").toShort(), state.leftY)
            assertEquals(expected.int("rightX").toShort(), state.rightX)
            assertEquals(expected.int("rightY").toShort(), state.rightY)
            assertEquals(expected.int("leftTrigger"), state.leftTrigger)
            assertEquals(expected.int("rightTrigger"), state.rightTrigger)
            assertEquals(expected.int("gyroX").toShort(), state.gyroX)
            assertEquals(expected.int("gyroY").toShort(), state.gyroY)
            assertEquals(expected.int("gyroZ").toShort(), state.gyroZ)
            assertEquals(expected.int("accelX").toShort(), state.accelX)
            assertEquals(expected.int("accelY").toShort(), state.accelY)
            assertEquals(expected.int("accelZ").toShort(), state.accelZ)
            assertEquals(expected.int("motionFlags"), state.motionFlags)
            assertEquals(expected.u64("phoneTimestampUs"), state.phoneTimestampUs)
            FrameWriter.tryWriteState(destination, 0, header, state)
        }
        MessageType.ACK -> {
            val res = FrameReaderPayloads.tryReadAck(frame, bodyOffset, bodyLength)
            assertTrue(res.isOk)
            val ack = res.value!!
            assertEquals(expected.u64("ackCounter"), ack.ackCounter)
            assertEquals(expected.u64("echoedPhoneTimestampUs"), ack.echoedPhoneTimestampUs)
            assertEquals(expected.u32("rxReceived"), ack.rxReceived)
            assertEquals(expected.u32("rxLost"), ack.rxLost)
            assertEquals(expected.u32("rxOutOfOrder"), ack.rxOutOfOrder)
            assertEquals(expected.int("hostLoadPct"), ack.hostLoadPct)
            assertEquals(expected.int("hostQueueDepth"), ack.hostQueueDepth)
            assertEquals(expected.int("ackMsgId"), ack.ackMsgId)
            FrameWriter.tryWriteAck(destination, 0, header, ack)
        }
        MessageType.PING -> {
            val ping = FrameReaderPayloads.tryReadPing(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.u64("senderTimestampUs"), ping.senderTimestampUs)
            FrameWriter.tryWritePing(destination, 0, header, ping)
        }
        MessageType.PONG -> {
            val pong = FrameReaderPayloads.tryReadPong(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.u64("echoedTimestampUs"), pong.echoedTimestampUs)
            assertEquals(expected.u64("responderTimestampUs"), pong.responderTimestampUs)
            FrameWriter.tryWritePong(destination, 0, header, pong)
        }
        MessageType.BYE -> {
            val bye = FrameReaderPayloads.tryReadBye(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.int("reason"), bye.reason.code)
            assertEquals(expected.int("errorCode"), bye.errorCode)
            assertEquals(expected.int("flags"), bye.flags)
            FrameWriter.tryWriteBye(destination, 0, header, bye, reliable)
        }
        MessageType.ERROR -> {
            val err = FrameReaderPayloads.tryReadError(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.int("errorCode"), err.errorCode)
            assertEquals(expected.int("offendingType"), err.offendingType)
            assertEquals(expected.int("offendingVersion"), err.offendingVersion)
            assertEquals(expected.int("minVersion"), err.minVersion)
            assertEquals(expected.int("maxVersion"), err.maxVersion)
            assertEquals(expected.int("detail"), err.detail)
            assertEquals(expected.u32("offendingCounterLow"), err.offendingCounterLow)
            FrameWriter.tryWriteError(destination, 0, header, err)
        }
        MessageType.HELLO -> {
            val h = FrameReaderPayloads.tryReadHello(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.int("minVersion"), h.minVersion)
            assertEquals(expected.int("maxVersion"), h.maxVersion)
            assertEquals(expected.int("capabilities"), h.capabilities)
            assertEquals(parseBytes16(expected.str("clientIdHex")), h.clientId)
            assertEquals(parseBytes16(expected.str("clientNonceHex")), h.clientNonce)
            assertEquals(expected.int("preferredTickHz"), h.preferredTickHz)
            assertEquals(expected.int("reserved"), h.reserved)
            FrameWriter.tryWriteHello(destination, 0, header, h)
        }
        MessageType.HELLO_ACK -> {
            val ha = FrameReaderPayloads.tryReadHelloAck(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.int("selectedVersion"), ha.selectedVersion)
            assertEquals(expected.int("minVersion"), ha.minVersion)
            assertEquals(expected.int("maxVersion"), ha.maxVersion)
            assertEquals(expected.int("authRequired") != 0, ha.authRequired)
            assertEquals(expected.int("capabilities"), ha.capabilities)
            assertEquals(expected.int("negotiatedTickHz"), ha.negotiatedTickHz)
            assertEquals(parseBytes16(expected.str("hostIdHex")), ha.hostId)
            assertEquals(parseBytes16(expected.str("hostNonceHex")), ha.hostNonce)
            FrameWriter.tryWriteHelloAck(destination, 0, header, ha)
        }
        MessageType.HS_MSG -> {
            val hs = FrameReaderPayloads.tryReadHsMsg(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.int("hsPattern"), hs.hsPattern.code)
            assertEquals(expected.int("msgIndex"), hs.msgIndex)
            assertEquals(expected.int("noiseLen"), hs.noiseBytes.size)
            assertTrue(TestVectors.hexToBytes(expected.str("noiseBytesHex")).contentEquals(hs.noiseBytes))
            FrameWriter.tryWriteHsMsg(destination, 0, header, reliable!!, hs)
        }
        MessageType.DISCOVER_REQ -> {
            val dr = FrameReaderPayloads.tryReadDiscoverReq(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.int("minVersion"), dr.minVersion)
            assertEquals(expected.int("maxVersion"), dr.maxVersion)
            assertEquals(expected.int("reserved"), dr.reserved)
            assertEquals(expected.u32("probeTag"), dr.probeTag)
            FrameWriter.tryWriteDiscoverReq(destination, 0, header, dr)
        }
        MessageType.DISCOVER_RESP -> {
            val dr = FrameReaderPayloads.tryReadDiscoverResp(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.int("minVersion"), dr.minVersion)
            assertEquals(expected.int("maxVersion"), dr.maxVersion)
            assertEquals(expected.int("udpPort"), dr.udpPort)
            assertEquals(expected.u32("echoedProbeTag"), dr.echoedProbeTag)
            assertEquals(parseBytes16(expected.str("hostIdHex")), dr.hostId)
            assertEquals(expected.int("capabilities"), dr.capabilities)
            assertEquals(expected.int("busy") != 0, dr.busy)
            assertEquals(expected.str("hostName"), dr.hostName)
            assertEquals(expected.int("nameLen"), dr.hostName.toByteArray(Charsets.UTF_8).size)
            FrameWriter.tryWriteDiscoverResp(destination, 0, header, dr)
        }
        MessageType.CONFIG -> {
            val cfg = FrameReaderPayloads.tryReadConfig(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.int("inputRateHz"), cfg.inputRateHz)
            assertEquals(expected.int("idleTimeoutSec"), cfg.idleTimeoutSec)
            assertEquals(expected.int("activeFeatures"), cfg.activeFeatures)
            assertEquals(expected.int("reserved"), cfg.reserved)
            FrameWriter.tryWriteConfig(destination, 0, header, reliable!!, cfg)
        }
        MessageType.LAYOUT -> {
            val l = FrameReaderPayloads.tryReadLayout(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.u32("layoutHash"), l.layoutHash)
            assertEquals(expected.int("chunkIndex"), l.chunkIndex)
            assertEquals(expected.int("totalChunks"), l.totalChunks)
            assertEquals(expected.int("chunkLen"), l.chunkData.size)
            assertEquals(expected.str("chunkDataUtf8"), l.chunkData.toString(Charsets.UTF_8))
            FrameWriter.tryWriteLayout(destination, 0, header, reliable!!, l)
        }
        MessageType.RUMBLE -> {
            val r = FrameReaderPayloads.tryReadRumble(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.int("leftMotor"), r.leftMotor)
            assertEquals(expected.int("rightMotor"), r.rightMotor)
            assertEquals(expected.int("durationMs"), r.durationMs)
            FrameWriter.tryWriteRumble(destination, 0, header, r)
        }
        MessageType.KEYBOARD -> {
            val kb = FrameReaderPayloads.tryReadKeyboard(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.int("action"), kb.action)
            assertEquals(expected.int("keyCode"), kb.keyCode)
            assertEquals(expected.int("modifiers"), kb.modifiers)
            assertEquals(expected.u32("reserved"), kb.reserved)
            FrameWriter.tryWriteKeyboard(destination, 0, header, reliable!!, kb)
        }
        MessageType.MOUSE -> {
            val m = FrameReaderPayloads.tryReadMouse(frame, bodyOffset, bodyLength).value!!
            assertEquals(expected.int("dx").toShort(), m.dx)
            assertEquals(expected.int("dy").toShort(), m.dy)
            assertEquals(expected.int("wheelY").toShort(), m.wheelY)
            assertEquals(expected.int("wheelX").toShort(), m.wheelX)
            assertEquals(expected.int("buttons"), m.buttons)
            assertEquals(expected.int("flags"), m.flags)
            assertEquals(expected.int("reserved"), m.reserved)
            FrameWriter.tryWriteMouse(destination, 0, header, m)
        }
        else -> error("Unexpected type ${header.typeCode}")
    }
}

private fun parseBytes16(hex: String): Bytes16 = Bytes16.tryFrom(TestVectors.hexToBytes(hex))!!
