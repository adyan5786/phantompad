package io.github.adyan5786.phantompad.core.protocol

object FrameReaderPayloads {

    fun tryReadAck(payload: ByteArray, offset: Int, length: Int): ReadResult<AckPayload> {
        if (length != ProtocolConstants.ACK_PAYLOAD_SIZE || !hasRange(payload, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        return ReadResult.ok(
            AckPayload(
                ackCounter = readI64LE(payload, offset),
                echoedPhoneTimestampUs = readI64LE(payload, offset + 8),
                rxReceived = readU32LE(payload, offset + 16),
                rxLost = readU32LE(payload, offset + 20),
                rxOutOfOrder = readU32LE(payload, offset + 24),
                hostLoadPct = readU8(payload, offset + 28),
                hostQueueDepth = readU8(payload, offset + 29),
                ackMsgId = readU16LE(payload, offset + 30),
            ),
        )
    }

    fun tryReadPing(payload: ByteArray, offset: Int, length: Int): ReadResult<PingPayload> {
        if (length != ProtocolConstants.PING_PAYLOAD_SIZE || !hasRange(payload, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        return ReadResult.ok(PingPayload(readI64LE(payload, offset)))
    }

    fun tryReadPong(payload: ByteArray, offset: Int, length: Int): ReadResult<PongPayload> {
        if (length != ProtocolConstants.PONG_PAYLOAD_SIZE || !hasRange(payload, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        return ReadResult.ok(PongPayload(readI64LE(payload, offset), readI64LE(payload, offset + 8)))
    }

    fun tryReadBye(body: ByteArray, offset: Int, length: Int): ReadResult<ByePayload> {
        if (length != ProtocolConstants.BYE_BODY_SIZE || !hasRange(body, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        val reason = ByeReason.fromCode(readU8(body, offset))
            ?: return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        return ReadResult.ok(
            ByePayload(
                reason = reason,
                errorCode = readU16LE(body, offset + 1),
                flags = readU8(body, offset + 3),
            ),
        )
    }

    fun tryReadError(payload: ByteArray, offset: Int, length: Int): ReadResult<ErrorPayload> {
        if (length != ProtocolConstants.ERROR_PAYLOAD_SIZE || !hasRange(payload, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        return ReadResult.ok(
            ErrorPayload(
                errorCode = readU16LE(payload, offset),
                offendingType = readU8(payload, offset + 2),
                offendingVersion = readU8(payload, offset + 3),
                minVersion = readU8(payload, offset + 4),
                maxVersion = readU8(payload, offset + 5),
                detail = readU16LE(payload, offset + 6),
                offendingCounterLow = readU32LE(payload, offset + 8),
            ),
        )
    }

    fun tryReadHello(payload: ByteArray, offset: Int, length: Int): ReadResult<HelloPayload> {
        if (!ProtocolConstants.devLinkEnabled) {
            return ReadResult.err(ProtocolErrorCode.UNKNOWN_TYPE)
        }
        if (length != ProtocolConstants.HELLO_PAYLOAD_SIZE || !hasRange(payload, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        val clientId = Bytes16.tryFrom(payload, offset + 4, Bytes16.SIZE)
            ?: return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        val clientNonce = Bytes16.tryFrom(payload, offset + 20, Bytes16.SIZE)
            ?: return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        return ReadResult.ok(
            HelloPayload(
                minVersion = readU8(payload, offset),
                maxVersion = readU8(payload, offset + 1),
                capabilities = readU16LE(payload, offset + 2),
                clientId = clientId,
                clientNonce = clientNonce,
                preferredTickHz = readU16LE(payload, offset + 36),
                reserved = readU16LE(payload, offset + 38),
            ),
        )
    }

    fun tryReadHelloAck(payload: ByteArray, offset: Int, length: Int): ReadResult<HelloAckPayload> {
        if (!ProtocolConstants.devLinkEnabled) {
            return ReadResult.err(ProtocolErrorCode.UNKNOWN_TYPE)
        }
        if (length != ProtocolConstants.HELLO_ACK_PAYLOAD_SIZE || !hasRange(payload, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        val authByte = readU8(payload, offset + 3)
        if (authByte > 1) return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        val hostId = Bytes16.tryFrom(payload, offset + 8, Bytes16.SIZE)
            ?: return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        val hostNonce = Bytes16.tryFrom(payload, offset + 24, Bytes16.SIZE)
            ?: return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        return ReadResult.ok(
            HelloAckPayload(
                selectedVersion = readU8(payload, offset),
                minVersion = readU8(payload, offset + 1),
                maxVersion = readU8(payload, offset + 2),
                authRequired = authByte != 0,
                capabilities = readU16LE(payload, offset + 4),
                negotiatedTickHz = readU16LE(payload, offset + 6),
                hostId = hostId,
                hostNonce = hostNonce,
            ),
        )
    }

    fun tryReadHsMsg(body: ByteArray, offset: Int, length: Int): ReadResult<HsMsgPayload> {
        if (length < ProtocolConstants.HS_MSG_FIXED_BODY_SIZE || !hasRange(body, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        val hsPattern = HsPattern.fromCode(readU8(body, offset))
            ?: return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        val msgIndex = readU8(body, offset + 1)
        if (!hsPattern.isValidMsgIndex(msgIndex)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        val noiseLen = readU16LE(body, offset + 2)
        if (noiseLen > ProtocolConstants.MAX_HS_MSG_NOISE_BYTES ||
            length != ProtocolConstants.HS_MSG_FIXED_BODY_SIZE + noiseLen
        ) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        val noiseBytes = body.copyOfRange(offset + 4, offset + 4 + noiseLen)
        return ReadResult.ok(HsMsgPayload(hsPattern, msgIndex, noiseBytes))
    }

    fun tryReadDiscoverReq(payload: ByteArray, offset: Int, length: Int): ReadResult<DiscoverReqPayload> {
        if (length < ProtocolConstants.DISCOVER_REQ_PAYLOAD_SIZE || !hasRange(payload, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        return ReadResult.ok(
            DiscoverReqPayload(
                minVersion = readU8(payload, offset),
                maxVersion = readU8(payload, offset + 1),
                reserved = readU16LE(payload, offset + 2),
                probeTag = readU32LE(payload, offset + 4),
            ),
        )
    }

    fun tryReadDiscoverResp(payload: ByteArray, offset: Int, length: Int): ReadResult<DiscoverRespPayload> {
        if (length < ProtocolConstants.DISCOVER_RESP_FIXED_PAYLOAD_SIZE || !hasRange(payload, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        val busyByte = readU8(payload, offset + 26)
        if (busyByte > 1) return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        val nameLen = readU8(payload, offset + 27)
        if (nameLen > ProtocolConstants.MAX_HOST_NAME_BYTES ||
            length != ProtocolConstants.DISCOVER_RESP_FIXED_PAYLOAD_SIZE + nameLen
        ) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        val hostId = Bytes16.tryFrom(payload, offset + 8, Bytes16.SIZE)
            ?: return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        val hostName = decodeStrictUtf8(payload, offset + 28, nameLen)
            ?: return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        return ReadResult.ok(
            DiscoverRespPayload(
                minVersion = readU8(payload, offset),
                maxVersion = readU8(payload, offset + 1),
                udpPort = readU16LE(payload, offset + 2),
                echoedProbeTag = readU32LE(payload, offset + 4),
                hostId = hostId,
                capabilities = readU16LE(payload, offset + 24),
                busy = busyByte != 0,
                hostName = hostName,
            ),
        )
    }

    fun tryReadConfig(body: ByteArray, offset: Int, length: Int): ReadResult<ConfigPayload> {
        if (length != ProtocolConstants.CONFIG_BODY_SIZE || !hasRange(body, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        val inputRateHz = readU16LE(body, offset)
        if (inputRateHz !in ProtocolConstants.MIN_INPUT_RATE_HZ..ProtocolConstants.MAX_INPUT_RATE_HZ) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        return ReadResult.ok(
            ConfigPayload(
                inputRateHz = inputRateHz,
                idleTimeoutSec = readU16LE(body, offset + 2),
                activeFeatures = readU16LE(body, offset + 4),
                reserved = readU16LE(body, offset + 6),
            ),
        )
    }

    fun tryReadLayout(body: ByteArray, offset: Int, length: Int): ReadResult<LayoutPayload> {
        if (length < ProtocolConstants.LAYOUT_FIXED_BODY_SIZE || !hasRange(body, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        val chunkIndex = readU16LE(body, offset + 4)
        val totalChunks = readU16LE(body, offset + 6)
        val chunkLen = readU16LE(body, offset + 8)
        if (totalChunks == 0 ||
            chunkIndex >= totalChunks ||
            chunkLen > ProtocolConstants.MAX_LAYOUT_CHUNK_BYTES ||
            length != ProtocolConstants.LAYOUT_FIXED_BODY_SIZE + chunkLen
        ) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        val chunkData = body.copyOfRange(offset + 10, offset + 10 + chunkLen)
        return ReadResult.ok(LayoutPayload(readU32LE(body, offset), chunkIndex, totalChunks, chunkData))
    }

    fun tryReadRumble(payload: ByteArray, offset: Int, length: Int): ReadResult<RumblePayload> {
        if (length != ProtocolConstants.RUMBLE_PAYLOAD_SIZE || !hasRange(payload, offset, length)) {
            return ReadResult.err(ProtocolErrorCode.MALFORMED_FRAME)
        }
        return ReadResult.ok(
            RumblePayload(
                leftMotor = readU16LE(payload, offset),
                rightMotor = readU16LE(payload, offset + 2),
                durationMs = readU16LE(payload, offset + 4),
            ),
        )
    }

    fun tryReadKeyboard(body: ByteArray, offset: Int, length: Int): ReadResult<KeyboardPayload> {
        val out = MutableKeyboardPayload()
        val err = FrameReader.tryReadKeyboard(body, offset, length, out)
        return if (err == ProtocolErrorCode.NONE) ReadResult.ok(out.toImmutable()) else ReadResult.err(err)
    }

    fun tryReadMouse(payload: ByteArray, offset: Int, length: Int): ReadResult<MousePayload> {
        val out = MutableMousePayload()
        val err = FrameReader.tryReadMouse(payload, offset, length, out)
        return if (err == ProtocolErrorCode.NONE) ReadResult.ok(out.toImmutable()) else ReadResult.err(err)
    }
}
