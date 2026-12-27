package io.github.adyan5786.phantompad.core.protocol

object FrameWriter {

    fun tryWriteStreamFrame(
        destination: ByteArray,
        destOffset: Int,
        frame: ByteArray,
        frameOffset: Int,
        frameLength: Int,
    ): Int {
        if (frameLength < ProtocolConstants.MinFrameSizeSafe ||
            frameLength > ProtocolConstants.MAX_FRAME_SIZE ||
            !hasRange(frame, frameOffset, frameLength) ||
            !hasRange(destination, destOffset, ProtocolConstants.STREAM_LENGTH_PREFIX_SIZE + frameLength)
        ) {
            return -1
        }

        writeU16LE(destination, destOffset, frameLength)
        System.arraycopy(frame, frameOffset, destination, destOffset + ProtocolConstants.STREAM_LENGTH_PREFIX_SIZE, frameLength)
        return ProtocolConstants.STREAM_LENGTH_PREFIX_SIZE + frameLength
    }

    fun tryWriteHeader(
        destination: ByteArray,
        destOffset: Int,
        header: FrameHeader,
    ): Int = writeHeaderFields(
        destination, destOffset, header.version, header.typeCode, header.flags, header.sessionId, header.counter,
    )

    fun tryWriteHeader(
        destination: ByteArray,
        destOffset: Int,
        header: MutableFrameHeader,
    ): Int = writeHeaderFields(
        destination, destOffset, header.version, header.typeCode, header.flags, header.sessionId, header.counter,
    )

    fun tryWriteReliablePrefix(
        destination: ByteArray,
        destOffset: Int,
        prefix: ReliablePrefix,
    ): Int {
        if (prefix.msgId !in 1..0xFFFF ||
            !hasRange(destination, destOffset, ProtocolConstants.RELIABLE_PREFIX_SIZE)
        ) {
            return -1
        }
        writeU16LE(destination, destOffset, prefix.msgId)
        writeU8(destination, destOffset + 2, prefix.attempt)
        writeU8(destination, destOffset + 3, 0)
        return ProtocolConstants.RELIABLE_PREFIX_SIZE
    }

    fun tryWriteState(
        destination: ByteArray,
        destOffset: Int,
        header: FrameHeader,
        payload: StatePayload,
    ): Int = writeStateFields(
        destination, destOffset,
        header.version, header.typeCode, header.flags, header.sessionId, header.counter,
        payload.buttons, payload.latch,
        payload.leftX, payload.leftY, payload.rightX, payload.rightY,
        payload.leftTrigger, payload.rightTrigger,
        payload.gyroX, payload.gyroY, payload.gyroZ,
        payload.accelX, payload.accelY, payload.accelZ,
        payload.motionFlags, payload.phoneTimestampUs,
    )

    fun tryWriteState(
        destination: ByteArray,
        destOffset: Int,
        header: MutableFrameHeader,
        payload: MutableStatePayload,
    ): Int = writeStateFields(
        destination, destOffset,
        header.version, header.typeCode, header.flags, header.sessionId, header.counter,
        payload.buttons, payload.latch,
        payload.leftX, payload.leftY, payload.rightX, payload.rightY,
        payload.leftTrigger, payload.rightTrigger,
        payload.gyroX, payload.gyroY, payload.gyroZ,
        payload.accelX, payload.accelY, payload.accelZ,
        payload.motionFlags, payload.phoneTimestampUs,
    )

    fun tryWriteAck(destination: ByteArray, destOffset: Int, header: FrameHeader, payload: AckPayload): Int {
        val bodyOffset = beginUnreliable(destination, destOffset, header, MessageType.ACK, ProtocolConstants.ACK_PAYLOAD_SIZE)
        if (bodyOffset < 0) return -1
        writeU64LE(destination, bodyOffset, payload.ackCounter)
        writeU64LE(destination, bodyOffset + 8, payload.echoedPhoneTimestampUs)
        writeU32LE(destination, bodyOffset + 16, payload.rxReceived)
        writeU32LE(destination, bodyOffset + 20, payload.rxLost)
        writeU32LE(destination, bodyOffset + 24, payload.rxOutOfOrder)
        writeU8(destination, bodyOffset + 28, payload.hostLoadPct)
        writeU8(destination, bodyOffset + 29, payload.hostQueueDepth)
        writeU16LE(destination, bodyOffset + 30, payload.ackMsgId)
        return ProtocolConstants.HEADER_SIZE + ProtocolConstants.ACK_PAYLOAD_SIZE
    }

    fun tryWritePing(destination: ByteArray, destOffset: Int, header: FrameHeader, payload: PingPayload): Int {
        val bodyOffset = beginUnreliable(destination, destOffset, header, MessageType.PING, ProtocolConstants.PING_PAYLOAD_SIZE)
        if (bodyOffset < 0) return -1
        writeU64LE(destination, bodyOffset, payload.senderTimestampUs)
        return ProtocolConstants.HEADER_SIZE + ProtocolConstants.PING_PAYLOAD_SIZE
    }

    fun tryWritePong(destination: ByteArray, destOffset: Int, header: FrameHeader, payload: PongPayload): Int {
        val bodyOffset = beginUnreliable(destination, destOffset, header, MessageType.PONG, ProtocolConstants.PONG_PAYLOAD_SIZE)
        if (bodyOffset < 0) return -1
        writeU64LE(destination, bodyOffset, payload.echoedTimestampUs)
        writeU64LE(destination, bodyOffset + 8, payload.responderTimestampUs)
        return ProtocolConstants.HEADER_SIZE + ProtocolConstants.PONG_PAYLOAD_SIZE
    }

    fun tryWriteBye(
        destination: ByteArray,
        destOffset: Int,
        header: FrameHeader,
        payload: ByePayload,
        reliable: ReliablePrefix?,
    ): Int {
        val isReliable = (header.flags and FrameFlags.RELIABLE) != 0
        val bodyOffset = if (isReliable) {
            if (reliable == null) return -1
            beginReliable(destination, destOffset, header, MessageType.BYE, reliable, ProtocolConstants.BYE_BODY_SIZE)
        } else {
            if (reliable != null) return -1
            beginUnreliable(destination, destOffset, header, MessageType.BYE, ProtocolConstants.BYE_BODY_SIZE)
        }
        if (bodyOffset < 0) return -1

        writeU8(destination, bodyOffset, payload.reason.code)
        writeU16LE(destination, bodyOffset + 1, payload.errorCode)
        writeU8(destination, bodyOffset + 3, 0)
        return bodyOffset - destOffset + ProtocolConstants.BYE_BODY_SIZE
    }

    fun tryWriteError(destination: ByteArray, destOffset: Int, header: FrameHeader, payload: ErrorPayload): Int {
        val bodyOffset = beginUnreliable(destination, destOffset, header, MessageType.ERROR, ProtocolConstants.ERROR_PAYLOAD_SIZE)
        if (bodyOffset < 0) return -1
        writeU16LE(destination, bodyOffset, payload.errorCode)
        writeU8(destination, bodyOffset + 2, payload.offendingType)
        writeU8(destination, bodyOffset + 3, payload.offendingVersion)
        writeU8(destination, bodyOffset + 4, payload.minVersion)
        writeU8(destination, bodyOffset + 5, payload.maxVersion)
        writeU16LE(destination, bodyOffset + 6, payload.detail)
        writeU32LE(destination, bodyOffset + 8, payload.offendingCounterLow)
        return ProtocolConstants.HEADER_SIZE + ProtocolConstants.ERROR_PAYLOAD_SIZE
    }

    fun tryWriteHello(destination: ByteArray, destOffset: Int, header: FrameHeader, payload: HelloPayload): Int {
        if (!ProtocolConstants.devLinkEnabled) return -1
        val bodyOffset = beginUnreliable(destination, destOffset, header, MessageType.HELLO, ProtocolConstants.HELLO_PAYLOAD_SIZE)
        if (bodyOffset < 0) return -1
        writeU8(destination, bodyOffset, payload.minVersion)
        writeU8(destination, bodyOffset + 1, payload.maxVersion)
        writeU16LE(destination, bodyOffset + 2, payload.capabilities)
        payload.clientId.writeTo(destination, bodyOffset + 4)
        payload.clientNonce.writeTo(destination, bodyOffset + 20)
        writeU16LE(destination, bodyOffset + 36, payload.preferredTickHz)
        writeU16LE(destination, bodyOffset + 38, 0)
        return ProtocolConstants.HEADER_SIZE + ProtocolConstants.HELLO_PAYLOAD_SIZE
    }

    fun tryWriteHelloAck(destination: ByteArray, destOffset: Int, header: FrameHeader, payload: HelloAckPayload): Int {
        if (!ProtocolConstants.devLinkEnabled) return -1
        val bodyOffset = beginUnreliable(destination, destOffset, header, MessageType.HELLO_ACK, ProtocolConstants.HELLO_ACK_PAYLOAD_SIZE)
        if (bodyOffset < 0) return -1
        writeU8(destination, bodyOffset, payload.selectedVersion)
        writeU8(destination, bodyOffset + 1, payload.minVersion)
        writeU8(destination, bodyOffset + 2, payload.maxVersion)
        writeU8(destination, bodyOffset + 3, if (payload.authRequired) 1 else 0)
        writeU16LE(destination, bodyOffset + 4, payload.capabilities)
        writeU16LE(destination, bodyOffset + 6, payload.negotiatedTickHz)
        payload.hostId.writeTo(destination, bodyOffset + 8)
        payload.hostNonce.writeTo(destination, bodyOffset + 24)
        return ProtocolConstants.HEADER_SIZE + ProtocolConstants.HELLO_ACK_PAYLOAD_SIZE
    }

    fun tryWriteHsMsg(
        destination: ByteArray,
        destOffset: Int,
        header: FrameHeader,
        reliable: ReliablePrefix,
        payload: HsMsgPayload,
    ): Int {
        val noiseLen = payload.noiseBytes.size
        if (!payload.hsPattern.isValidMsgIndex(payload.msgIndex) ||
            noiseLen > ProtocolConstants.MAX_HS_MSG_NOISE_BYTES
        ) {
            return -1
        }
        val bodySize = ProtocolConstants.HS_MSG_FIXED_BODY_SIZE + noiseLen
        val bodyOffset = beginReliable(destination, destOffset, header, MessageType.HS_MSG, reliable, bodySize)
        if (bodyOffset < 0) return -1

        writeU8(destination, bodyOffset, payload.hsPattern.code)
        writeU8(destination, bodyOffset + 1, payload.msgIndex)
        writeU16LE(destination, bodyOffset + 2, noiseLen)
        System.arraycopy(payload.noiseBytes, 0, destination, bodyOffset + 4, noiseLen)
        return ProtocolConstants.HEADER_SIZE + ProtocolConstants.RELIABLE_PREFIX_SIZE + bodySize
    }

    fun tryWriteDiscoverReq(destination: ByteArray, destOffset: Int, header: FrameHeader, payload: DiscoverReqPayload): Int {
        val bodyOffset = beginUnreliable(destination, destOffset, header, MessageType.DISCOVER_REQ, ProtocolConstants.DISCOVER_REQ_PAYLOAD_SIZE)
        if (bodyOffset < 0) return -1
        writeU8(destination, bodyOffset, payload.minVersion)
        writeU8(destination, bodyOffset + 1, payload.maxVersion)
        writeU16LE(destination, bodyOffset + 2, 0)
        writeU32LE(destination, bodyOffset + 4, payload.probeTag)
        destination.fill(0, bodyOffset + 8, bodyOffset + ProtocolConstants.DISCOVER_REQ_PAYLOAD_SIZE)
        return ProtocolConstants.HEADER_SIZE + ProtocolConstants.DISCOVER_REQ_PAYLOAD_SIZE
    }

    fun tryWriteDiscoverResp(destination: ByteArray, destOffset: Int, header: FrameHeader, payload: DiscoverRespPayload): Int {
        val nameBytes = payload.hostName.toByteArray(Charsets.UTF_8)
        if (nameBytes.size > ProtocolConstants.MAX_HOST_NAME_BYTES) return -1
        val bodySize = ProtocolConstants.DISCOVER_RESP_FIXED_PAYLOAD_SIZE + nameBytes.size
        val bodyOffset = beginUnreliable(destination, destOffset, header, MessageType.DISCOVER_RESP, bodySize)
        if (bodyOffset < 0) return -1

        writeU8(destination, bodyOffset, payload.minVersion)
        writeU8(destination, bodyOffset + 1, payload.maxVersion)
        writeU16LE(destination, bodyOffset + 2, payload.udpPort)
        writeU32LE(destination, bodyOffset + 4, payload.echoedProbeTag)
        payload.hostId.writeTo(destination, bodyOffset + 8)
        writeU16LE(destination, bodyOffset + 24, payload.capabilities)
        writeU8(destination, bodyOffset + 26, if (payload.busy) 1 else 0)
        writeU8(destination, bodyOffset + 27, nameBytes.size)
        System.arraycopy(nameBytes, 0, destination, bodyOffset + 28, nameBytes.size)
        return ProtocolConstants.HEADER_SIZE + bodySize
    }

    fun tryWriteConfig(
        destination: ByteArray,
        destOffset: Int,
        header: FrameHeader,
        reliable: ReliablePrefix,
        payload: ConfigPayload,
    ): Int {
        if (payload.inputRateHz !in ProtocolConstants.MIN_INPUT_RATE_HZ..ProtocolConstants.MAX_INPUT_RATE_HZ) {
            return -1
        }
        val bodyOffset = beginReliable(destination, destOffset, header, MessageType.CONFIG, reliable, ProtocolConstants.CONFIG_BODY_SIZE)
        if (bodyOffset < 0) return -1
        writeU16LE(destination, bodyOffset, payload.inputRateHz)
        writeU16LE(destination, bodyOffset + 2, payload.idleTimeoutSec)
        writeU16LE(destination, bodyOffset + 4, payload.activeFeatures)
        writeU16LE(destination, bodyOffset + 6, 0)
        return ProtocolConstants.HEADER_SIZE + ProtocolConstants.RELIABLE_PREFIX_SIZE + ProtocolConstants.CONFIG_BODY_SIZE
    }

    fun tryWriteLayout(
        destination: ByteArray,
        destOffset: Int,
        header: FrameHeader,
        reliable: ReliablePrefix,
        payload: LayoutPayload,
    ): Int {
        val chunkLen = payload.chunkData.size
        if (payload.totalChunks !in 1..0xFFFF ||
            payload.chunkIndex !in 0 until payload.totalChunks ||
            chunkLen > ProtocolConstants.MAX_LAYOUT_CHUNK_BYTES
        ) {
            return -1
        }
        val bodySize = ProtocolConstants.LAYOUT_FIXED_BODY_SIZE + chunkLen
        val bodyOffset = beginReliable(destination, destOffset, header, MessageType.LAYOUT, reliable, bodySize)
        if (bodyOffset < 0) return -1

        writeU32LE(destination, bodyOffset, payload.layoutHash)
        writeU16LE(destination, bodyOffset + 4, payload.chunkIndex)
        writeU16LE(destination, bodyOffset + 6, payload.totalChunks)
        writeU16LE(destination, bodyOffset + 8, chunkLen)
        System.arraycopy(payload.chunkData, 0, destination, bodyOffset + 10, chunkLen)
        return ProtocolConstants.HEADER_SIZE + ProtocolConstants.RELIABLE_PREFIX_SIZE + bodySize
    }

    fun tryWriteRumble(destination: ByteArray, destOffset: Int, header: FrameHeader, payload: RumblePayload): Int {
        val bodyOffset = beginUnreliable(destination, destOffset, header, MessageType.RUMBLE, ProtocolConstants.RUMBLE_PAYLOAD_SIZE)
        if (bodyOffset < 0) return -1
        writeU16LE(destination, bodyOffset, payload.leftMotor)
        writeU16LE(destination, bodyOffset + 2, payload.rightMotor)
        writeU16LE(destination, bodyOffset + 4, payload.durationMs)
        return ProtocolConstants.HEADER_SIZE + ProtocolConstants.RUMBLE_PAYLOAD_SIZE
    }

    fun tryWriteKeyboard(
        destination: ByteArray,
        destOffset: Int,
        header: FrameHeader,
        reliable: ReliablePrefix,
        payload: KeyboardPayload,
    ): Int = writeKeyboardFields(
        destination, destOffset,
        header.version, header.typeCode, header.flags, header.sessionId, header.counter,
        reliable.msgId, reliable.attempt,
        payload.action, payload.keyCode, payload.modifiers, payload.reserved,
    )

    fun tryWriteKeyboard(
        destination: ByteArray,
        destOffset: Int,
        header: MutableFrameHeader,
        reliable: MutableReliablePrefix,
        payload: MutableKeyboardPayload,
    ): Int = writeKeyboardFields(
        destination, destOffset,
        header.version, header.typeCode, header.flags, header.sessionId, header.counter,
        reliable.msgId, reliable.attempt,
        payload.action, payload.keyCode, payload.modifiers, payload.reserved,
    )

    fun tryWriteMouse(
        destination: ByteArray,
        destOffset: Int,
        header: FrameHeader,
        payload: MousePayload,
    ): Int = writeMouseFields(
        destination, destOffset,
        header.version, header.typeCode, header.flags, header.sessionId, header.counter,
        payload.dx, payload.dy, payload.wheelY, payload.wheelX, payload.buttons, payload.flags, payload.reserved,
    )

    fun tryWriteMouse(
        destination: ByteArray,
        destOffset: Int,
        header: MutableFrameHeader,
        payload: MutableMousePayload,
    ): Int = writeMouseFields(
        destination, destOffset,
        header.version, header.typeCode, header.flags, header.sessionId, header.counter,
        payload.dx, payload.dy, payload.wheelY, payload.wheelX, payload.buttons, payload.flags, payload.reserved,
    )

    private fun writeKeyboardFields(
        dst: ByteArray,
        off: Int,
        version: Int,
        typeCode: Int,
        flags: Int,
        sessionId: Long,
        counter: Long,
        msgId: Int,
        attempt: Int,
        action: Int,
        keyCode: Int,
        modifiers: Int,
        reserved: Long,
    ): Int {
        val total = ProtocolConstants.HEADER_SIZE + ProtocolConstants.RELIABLE_PREFIX_SIZE + ProtocolConstants.KEYBOARD_BODY_SIZE
        if (typeCode != MessageType.KEYBOARD.code ||
            (flags and FrameFlags.RELIABLE) == 0 ||
            msgId !in 1..0xFFFF ||
            !KeyboardAction.isValid(action) ||
            !PcKeyCode.isDefinedCode(keyCode) ||
            (modifiers and ProtocolConstants.VALID_KEYBOARD_MODIFIERS_MASK.inv()) != 0 ||
            reserved != 0L ||
            !hasRange(dst, off, total)
        ) {
            return -1
        }
        writeHeaderFields(dst, off, version, typeCode, flags, sessionId, counter)
        val pOff = off + ProtocolConstants.HEADER_SIZE
        writeU16LE(dst, pOff, msgId)
        writeU8(dst, pOff + 2, attempt)
        writeU8(dst, pOff + 3, 0)
        val b = pOff + ProtocolConstants.RELIABLE_PREFIX_SIZE
        writeU8(dst, b, action)
        writeU16LE(dst, b + 1, keyCode)
        writeU8(dst, b + 3, modifiers)
        writeU32LE(dst, b + 4, 0L)
        return total
    }

    private fun writeMouseFields(
        dst: ByteArray,
        off: Int,
        version: Int,
        typeCode: Int,
        flags: Int,
        sessionId: Long,
        counter: Long,
        dx: Short,
        dy: Short,
        wheelY: Short,
        wheelX: Short,
        buttons: Int,
        mouseFlags: Int,
        reserved: Int,
    ): Int {
        val total = ProtocolConstants.HEADER_SIZE + ProtocolConstants.MOUSE_PAYLOAD_SIZE
        if (typeCode != MessageType.MOUSE.code ||
            (flags and FrameFlags.RELIABLE) != 0 ||
            (buttons and ProtocolConstants.VALID_MOUSE_BUTTONS_MASK.inv()) != 0 ||
            mouseFlags != 0 ||
            reserved != 0 ||
            !hasRange(dst, off, total)
        ) {
            return -1
        }
        writeHeaderFields(dst, off, version, typeCode, flags, sessionId, counter)
        val b = off + ProtocolConstants.HEADER_SIZE
        writeI16LE(dst, b, dx)
        writeI16LE(dst, b + 2, dy)
        writeI16LE(dst, b + 4, wheelY)
        writeI16LE(dst, b + 6, wheelX)
        writeU8(dst, b + 8, buttons)
        writeU8(dst, b + 9, 0)
        writeU16LE(dst, b + 10, 0)
        return total
    }

    private fun writeHeaderFields(
        dst: ByteArray,
        off: Int,
        version: Int,
        typeCode: Int,
        flags: Int,
        sessionId: Long,
        counter: Long,
    ): Int {
        if (!hasRange(dst, off, ProtocolConstants.HEADER_SIZE)) return -1
        dst[off] = ProtocolConstants.MAGIC_0
        dst[off + 1] = ProtocolConstants.MAGIC_1
        writeU8(dst, off + 2, version)
        writeU8(dst, off + 3, typeCode)
        writeU8(dst, off + 4, flags and ProtocolConstants.VALID_FLAGS_MASK)
        writeU32LE(dst, off + 5, sessionId)
        writeU64LE(dst, off + 9, counter)
        return ProtocolConstants.HEADER_SIZE
    }

    private fun writeStateFields(
        dst: ByteArray,
        off: Int,
        version: Int,
        typeCode: Int,
        flags: Int,
        sessionId: Long,
        counter: Long,
        buttons: Int,
        latch: Int,
        leftX: Short,
        leftY: Short,
        rightX: Short,
        rightY: Short,
        leftTrigger: Int,
        rightTrigger: Int,
        gyroX: Short,
        gyroY: Short,
        gyroZ: Short,
        accelX: Short,
        accelY: Short,
        accelZ: Short,
        motionFlags: Int,
        phoneTimestampUs: Long,
    ): Int {
        val total = ProtocolConstants.HEADER_SIZE + ProtocolConstants.STATE_PAYLOAD_SIZE
        if (typeCode != MessageType.STATE.code ||
            (flags and FrameFlags.RELIABLE) != 0 ||
            !hasRange(dst, off, total)
        ) {
            return -1
        }

        writeHeaderFields(dst, off, version, typeCode, flags, sessionId, counter)
        val b = off + ProtocolConstants.HEADER_SIZE
        writeU16LE(dst, b, buttons and ProtocolConstants.VALID_BUTTON_MASK)
        writeU16LE(dst, b + 2, latch and ProtocolConstants.VALID_BUTTON_MASK)
        writeI16LE(dst, b + 4, leftX)
        writeI16LE(dst, b + 6, leftY)
        writeI16LE(dst, b + 8, rightX)
        writeI16LE(dst, b + 10, rightY)
        writeU8(dst, b + 12, leftTrigger)
        writeU8(dst, b + 13, rightTrigger)
        writeI16LE(dst, b + 14, gyroX)
        writeI16LE(dst, b + 16, gyroY)
        writeI16LE(dst, b + 18, gyroZ)
        writeI16LE(dst, b + 20, accelX)
        writeI16LE(dst, b + 22, accelY)
        writeI16LE(dst, b + 24, accelZ)
        writeU16LE(dst, b + 26, motionFlags)
        writeU64LE(dst, b + 28, phoneTimestampUs)
        return total
    }

    private fun beginUnreliable(
        dst: ByteArray,
        off: Int,
        header: FrameHeader,
        expectedType: MessageType,
        bodySize: Int,
    ): Int {
        val total = ProtocolConstants.HEADER_SIZE + bodySize
        if (header.typeCode != expectedType.code ||
            (header.flags and FrameFlags.RELIABLE) != 0 ||
            total > ProtocolConstants.MAX_FRAME_SIZE ||
            !hasRange(dst, off, total)
        ) {
            return -1
        }
        writeHeaderFields(dst, off, header.version, header.typeCode, header.flags, header.sessionId, header.counter)
        return off + ProtocolConstants.HEADER_SIZE
    }

    private fun beginReliable(
        dst: ByteArray,
        off: Int,
        header: FrameHeader,
        expectedType: MessageType,
        reliable: ReliablePrefix,
        bodySize: Int,
    ): Int {
        val total = ProtocolConstants.HEADER_SIZE + ProtocolConstants.RELIABLE_PREFIX_SIZE + bodySize
        if (header.typeCode != expectedType.code ||
            (header.flags and FrameFlags.RELIABLE) == 0 ||
            reliable.msgId !in 1..0xFFFF ||
            total > ProtocolConstants.MAX_FRAME_SIZE ||
            !hasRange(dst, off, total)
        ) {
            return -1
        }
        writeHeaderFields(dst, off, header.version, header.typeCode, header.flags, header.sessionId, header.counter)
        tryWriteReliablePrefix(dst, off + ProtocolConstants.HEADER_SIZE, reliable)
        return off + ProtocolConstants.HEADER_SIZE + ProtocolConstants.RELIABLE_PREFIX_SIZE
    }

    private val ProtocolConstants.MinFrameSizeSafe: Int get() = MIN_FRAME_SIZE
}
