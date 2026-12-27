package io.github.adyan5786.phantompad.core.protocol

class MutableStreamResult(
    var frameOffset: Int = 0,
    var frameLength: Int = 0,
    var bytesConsumed: Int = 0,
    var error: ProtocolErrorCode = ProtocolErrorCode.NONE,
) {
    fun reset() {
        frameOffset = 0
        frameLength = 0
        bytesConsumed = 0
        error = ProtocolErrorCode.NONE
    }
}

class MutableHeaderResult(
    val header: MutableFrameHeader = MutableFrameHeader(),
    var payloadOffset: Int = 0,
    var payloadLength: Int = 0,
    var hasReliable: Boolean = false,
    val reliable: MutableReliablePrefix = MutableReliablePrefix(),
    var bodyOffset: Int = 0,
    var bodyLength: Int = 0,
    var cipherOffset: Int = 0,
    var cipherLength: Int = 0,
    var tagOffset: Int = 0,
    var error: ProtocolErrorCode = ProtocolErrorCode.NONE,
) {
    fun reset() {
        header.reset()
        payloadOffset = 0
        payloadLength = 0
        hasReliable = false
        reliable.reset()
        bodyOffset = 0
        bodyLength = 0
        cipherOffset = 0
        cipherLength = 0
        tagOffset = 0
        error = ProtocolErrorCode.NONE
    }
}

data class ReadResult<T>(
    val value: T?,
    val error: ProtocolErrorCode,
) {
    val isOk: Boolean get() = error == ProtocolErrorCode.NONE && value != null

    companion object {
        fun <T> ok(value: T): ReadResult<T> = ReadResult(value, ProtocolErrorCode.NONE)
        fun <T> err(error: ProtocolErrorCode): ReadResult<T> = ReadResult(null, error)
    }
}

object FrameReader {

    fun tryReadStreamLength(
        source: ByteArray,
        offset: Int,
        length: Int,
        outResult: MutableStreamResult,
    ): ProtocolErrorCode {
        outResult.reset()
        if (!hasRange(source, offset, length) || length < ProtocolConstants.STREAM_LENGTH_PREFIX_SIZE) {
            outResult.error = ProtocolErrorCode.MALFORMED_FRAME
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        val declaredLen = readU16LE(source, offset)
        outResult.frameLength = declaredLen
        if (declaredLen < ProtocolConstants.MIN_FRAME_SIZE || declaredLen > ProtocolConstants.MAX_FRAME_SIZE) {
            outResult.error = ProtocolErrorCode.MALFORMED_FRAME
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        return ProtocolErrorCode.NONE
    }

    fun tryReadStreamFrame(
        source: ByteArray,
        offset: Int,
        length: Int,
        outResult: MutableStreamResult,
    ): ProtocolErrorCode {
        val lenErr = tryReadStreamLength(source, offset, length, outResult)
        if (lenErr != ProtocolErrorCode.NONE) {
            return lenErr
        }

        val total = ProtocolConstants.STREAM_LENGTH_PREFIX_SIZE + outResult.frameLength
        if (length < total) {
            outResult.frameOffset = 0
            outResult.bytesConsumed = 0
            outResult.error = ProtocolErrorCode.MALFORMED_FRAME
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        outResult.frameOffset = offset + ProtocolConstants.STREAM_LENGTH_PREFIX_SIZE
        outResult.bytesConsumed = total
        outResult.error = ProtocolErrorCode.NONE
        return ProtocolErrorCode.NONE
    }

    fun tryReadHeader(
        frame: ByteArray,
        offset: Int,
        length: Int,
        outResult: MutableHeaderResult,
    ): ProtocolErrorCode {
        outResult.reset()
        if (!hasRange(frame, offset, length) ||
            length < ProtocolConstants.MIN_FRAME_SIZE ||
            length > ProtocolConstants.MAX_FRAME_SIZE ||
            frame[offset] != ProtocolConstants.MAGIC_0 ||
            frame[offset + 1] != ProtocolConstants.MAGIC_1
        ) {
            outResult.error = ProtocolErrorCode.MALFORMED_FRAME
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        val version = readU8(frame, offset + 2)
        val typeCode = readU8(frame, offset + 3)
        val flags = readU8(frame, offset + 4) and ProtocolConstants.VALID_FLAGS_MASK
        val sessionId = readU32LE(frame, offset + 5)
        val counter = readI64LE(frame, offset + 9)
        outResult.header.set(version, typeCode, flags, sessionId, counter)

        if (version != ProtocolConstants.VERSION_1) {
            outResult.error = ProtocolErrorCode.UNSUPPORTED_VERSION
            return ProtocolErrorCode.UNSUPPORTED_VERSION
        }

        if (!ProtocolConstants.isDefinedV1Type(typeCode)) {
            outResult.error = ProtocolErrorCode.UNKNOWN_TYPE
            return ProtocolErrorCode.UNKNOWN_TYPE
        }

        outResult.payloadOffset = offset + ProtocolConstants.HEADER_SIZE
        outResult.payloadLength = length - ProtocolConstants.HEADER_SIZE
        outResult.error = ProtocolErrorCode.NONE
        return ProtocolErrorCode.NONE
    }

    fun tryReadEncryptedHeader(
        frame: ByteArray,
        offset: Int,
        length: Int,
        outResult: MutableHeaderResult,
    ): ProtocolErrorCode {
        val headerErr = tryReadHeader(frame, offset, length, outResult)
        if (headerErr != ProtocolErrorCode.NONE) {
            return headerErr
        }

        if ((outResult.header.flags and FrameFlags.ENCRYPTED) == 0 ||
            outResult.payloadLength < ProtocolConstants.AEAD_TAG_SIZE
        ) {
            outResult.error = ProtocolErrorCode.MALFORMED_FRAME
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        if (outResult.header.counter == 0L) {
            outResult.error = ProtocolErrorCode.REPLAY_DETECTED
            return ProtocolErrorCode.REPLAY_DETECTED
        }

        val cipherLen = outResult.payloadLength - ProtocolConstants.AEAD_TAG_SIZE
        outResult.cipherOffset = outResult.payloadOffset
        outResult.cipherLength = cipherLen
        outResult.tagOffset = outResult.payloadOffset + cipherLen
        outResult.error = ProtocolErrorCode.NONE
        return ProtocolErrorCode.NONE
    }

    fun tryUnwrapReliable(
        frame: ByteArray,
        headerResult: MutableHeaderResult,
    ): ProtocolErrorCode {
        val isReliable = (headerResult.header.flags and FrameFlags.RELIABLE) != 0
        val typeCode = headerResult.header.typeCode

        val requiresReliable = when (typeCode) {
            MessageType.KEYBOARD.code,
            MessageType.HS_MSG.code,
            MessageType.CONFIG.code,
            MessageType.LAYOUT.code -> true
            else -> false
        }
        val forbidsReliable = when (typeCode) {
            MessageType.STATE.code,
            MessageType.MOUSE.code,
            MessageType.ACK.code,
            MessageType.ERROR.code,
            MessageType.DISCOVER_REQ.code,
            MessageType.DISCOVER_RESP.code,
            MessageType.RUMBLE.code -> true
            else -> false
        }

        if ((requiresReliable && !isReliable) || (forbidsReliable && isReliable)) {
            headerResult.hasReliable = false
            headerResult.reliable.reset()
            headerResult.bodyOffset = 0
            headerResult.bodyLength = 0
            headerResult.error = ProtocolErrorCode.MALFORMED_FRAME
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        if (!isReliable) {
            headerResult.hasReliable = false
            headerResult.reliable.reset()
            headerResult.bodyOffset = headerResult.payloadOffset
            headerResult.bodyLength = headerResult.payloadLength
            headerResult.error = ProtocolErrorCode.NONE
            return ProtocolErrorCode.NONE
        }

        if (headerResult.payloadLength < ProtocolConstants.RELIABLE_PREFIX_SIZE ||
            !hasRange(frame, headerResult.payloadOffset, headerResult.payloadLength)
        ) {
            headerResult.hasReliable = false
            headerResult.reliable.reset()
            headerResult.bodyOffset = 0
            headerResult.bodyLength = 0
            headerResult.error = ProtocolErrorCode.MALFORMED_FRAME
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        val pOff = headerResult.payloadOffset
        val msgId = readU16LE(frame, pOff)
        val attempt = readU8(frame, pOff + 2)
        val reserved = readU8(frame, pOff + 3)

        if (msgId == 0 || reserved != 0) {
            headerResult.hasReliable = false
            headerResult.reliable.reset()
            headerResult.bodyOffset = 0
            headerResult.bodyLength = 0
            headerResult.error = ProtocolErrorCode.MALFORMED_FRAME
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        headerResult.hasReliable = true
        headerResult.reliable.msgId = msgId
        headerResult.reliable.attempt = attempt
        headerResult.reliable.reserved = reserved
        headerResult.bodyOffset = pOff + ProtocolConstants.RELIABLE_PREFIX_SIZE
        headerResult.bodyLength = headerResult.payloadLength - ProtocolConstants.RELIABLE_PREFIX_SIZE
        headerResult.error = ProtocolErrorCode.NONE
        return ProtocolErrorCode.NONE
    }

    fun tryReadStateFrame(
        frame: ByteArray,
        offset: Int,
        length: Int,
        outHeader: MutableFrameHeader,
        outState: MutableStatePayload,
    ): ProtocolErrorCode {
        if (!hasRange(frame, offset, length) ||
            length < ProtocolConstants.MIN_FRAME_SIZE ||
            length > ProtocolConstants.MAX_FRAME_SIZE ||
            frame[offset] != ProtocolConstants.MAGIC_0 ||
            frame[offset + 1] != ProtocolConstants.MAGIC_1
        ) {
            outHeader.reset()
            outState.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        val version = readU8(frame, offset + 2)
        val typeCode = readU8(frame, offset + 3)
        val flags = readU8(frame, offset + 4) and ProtocolConstants.VALID_FLAGS_MASK
        val sessionId = readU32LE(frame, offset + 5)
        val counter = readI64LE(frame, offset + 9)
        outHeader.set(version, typeCode, flags, sessionId, counter)

        if (version != ProtocolConstants.VERSION_1) {
            outState.reset()
            return ProtocolErrorCode.UNSUPPORTED_VERSION
        }
        if (!ProtocolConstants.isDefinedV1Type(typeCode)) {
            outState.reset()
            return ProtocolErrorCode.UNKNOWN_TYPE
        }
        if (typeCode != MessageType.STATE.code ||
            (flags and (FrameFlags.RELIABLE or FrameFlags.ENCRYPTED)) != 0
        ) {
            outState.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        return tryReadState(
            frame,
            offset + ProtocolConstants.HEADER_SIZE,
            length - ProtocolConstants.HEADER_SIZE,
            outState,
        )
    }

    fun tryReadState(
        payload: ByteArray,
        offset: Int,
        length: Int,
        outState: MutableStatePayload,
    ): ProtocolErrorCode {
        if (length != ProtocolConstants.STATE_PAYLOAD_SIZE || !hasRange(payload, offset, length)) {
            outState.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        outState.buttons = readU16LE(payload, offset) and ProtocolConstants.VALID_BUTTON_MASK
        outState.latch = readU16LE(payload, offset + 2) and ProtocolConstants.VALID_BUTTON_MASK
        outState.leftX = readI16LE(payload, offset + 4)
        outState.leftY = readI16LE(payload, offset + 6)
        outState.rightX = readI16LE(payload, offset + 8)
        outState.rightY = readI16LE(payload, offset + 10)
        outState.leftTrigger = readU8(payload, offset + 12)
        outState.rightTrigger = readU8(payload, offset + 13)
        outState.gyroX = readI16LE(payload, offset + 14)
        outState.gyroY = readI16LE(payload, offset + 16)
        outState.gyroZ = readI16LE(payload, offset + 18)
        outState.accelX = readI16LE(payload, offset + 20)
        outState.accelY = readI16LE(payload, offset + 22)
        outState.accelZ = readI16LE(payload, offset + 24)
        outState.motionFlags = readU16LE(payload, offset + 26)
        outState.phoneTimestampUs = readI64LE(payload, offset + 28)
        return ProtocolErrorCode.NONE
    }

    fun tryReadKeyboardFrame(
        frame: ByteArray,
        offset: Int,
        length: Int,
        outHeader: MutableFrameHeader,
        outReliable: MutableReliablePrefix,
        outKeyboard: MutableKeyboardPayload,
    ): ProtocolErrorCode {
        if (!hasRange(frame, offset, length) ||
            length < ProtocolConstants.MIN_FRAME_SIZE ||
            length > ProtocolConstants.MAX_FRAME_SIZE ||
            frame[offset] != ProtocolConstants.MAGIC_0 ||
            frame[offset + 1] != ProtocolConstants.MAGIC_1
        ) {
            outHeader.reset()
            outReliable.reset()
            outKeyboard.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        val version = readU8(frame, offset + 2)
        val typeCode = readU8(frame, offset + 3)
        val flags = readU8(frame, offset + 4) and ProtocolConstants.VALID_FLAGS_MASK
        val sessionId = readU32LE(frame, offset + 5)
        val counter = readI64LE(frame, offset + 9)
        outHeader.set(version, typeCode, flags, sessionId, counter)

        if (version != ProtocolConstants.VERSION_1) {
            outReliable.reset()
            outKeyboard.reset()
            return ProtocolErrorCode.UNSUPPORTED_VERSION
        }
        if (!ProtocolConstants.isDefinedV1Type(typeCode)) {
            outReliable.reset()
            outKeyboard.reset()
            return ProtocolErrorCode.UNKNOWN_TYPE
        }
        if (typeCode != MessageType.KEYBOARD.code ||
            (flags and FrameFlags.RELIABLE) == 0 ||
            (flags and FrameFlags.ENCRYPTED) != 0
        ) {
            outReliable.reset()
            outKeyboard.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        val payloadOffset = offset + ProtocolConstants.HEADER_SIZE
        val payloadLength = length - ProtocolConstants.HEADER_SIZE
        if (payloadLength < ProtocolConstants.RELIABLE_PREFIX_SIZE) {
            outReliable.reset()
            outKeyboard.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        val msgId = readU16LE(frame, payloadOffset)
        val attempt = readU8(frame, payloadOffset + 2)
        val relReserved = readU8(frame, payloadOffset + 3)
        if (msgId == 0 || relReserved != 0) {
            outReliable.reset()
            outKeyboard.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }
        outReliable.msgId = msgId
        outReliable.attempt = attempt
        outReliable.reserved = relReserved

        return tryReadKeyboard(
            frame,
            payloadOffset + ProtocolConstants.RELIABLE_PREFIX_SIZE,
            payloadLength - ProtocolConstants.RELIABLE_PREFIX_SIZE,
            outKeyboard,
        )
    }

    fun tryReadKeyboard(
        body: ByteArray,
        offset: Int,
        length: Int,
        outKeyboard: MutableKeyboardPayload,
    ): ProtocolErrorCode {
        if (length != ProtocolConstants.KEYBOARD_BODY_SIZE || !hasRange(body, offset, length)) {
            outKeyboard.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        val action = readU8(body, offset)
        val keyCode = readU16LE(body, offset + 1)
        val modifiers = readU8(body, offset + 3)
        val reserved = readU32LE(body, offset + 4)

        if (!KeyboardAction.isValid(action) ||
            !PcKeyCode.isDefinedCode(keyCode) ||
            (modifiers and ProtocolConstants.VALID_KEYBOARD_MODIFIERS_MASK.inv()) != 0 ||
            reserved != 0L
        ) {
            outKeyboard.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        outKeyboard.set(action, keyCode, modifiers, reserved)
        return ProtocolErrorCode.NONE
    }

    fun tryReadMouseFrame(
        frame: ByteArray,
        offset: Int,
        length: Int,
        outHeader: MutableFrameHeader,
        outMouse: MutableMousePayload,
    ): ProtocolErrorCode {
        if (!hasRange(frame, offset, length) ||
            length < ProtocolConstants.MIN_FRAME_SIZE ||
            length > ProtocolConstants.MAX_FRAME_SIZE ||
            frame[offset] != ProtocolConstants.MAGIC_0 ||
            frame[offset + 1] != ProtocolConstants.MAGIC_1
        ) {
            outHeader.reset()
            outMouse.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        val version = readU8(frame, offset + 2)
        val typeCode = readU8(frame, offset + 3)
        val flags = readU8(frame, offset + 4) and ProtocolConstants.VALID_FLAGS_MASK
        val sessionId = readU32LE(frame, offset + 5)
        val counter = readI64LE(frame, offset + 9)
        outHeader.set(version, typeCode, flags, sessionId, counter)

        if (version != ProtocolConstants.VERSION_1) {
            outMouse.reset()
            return ProtocolErrorCode.UNSUPPORTED_VERSION
        }
        if (!ProtocolConstants.isDefinedV1Type(typeCode)) {
            outMouse.reset()
            return ProtocolErrorCode.UNKNOWN_TYPE
        }
        if (typeCode != MessageType.MOUSE.code ||
            (flags and (FrameFlags.RELIABLE or FrameFlags.ENCRYPTED)) != 0
        ) {
            outMouse.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        return tryReadMouse(
            frame,
            offset + ProtocolConstants.HEADER_SIZE,
            length - ProtocolConstants.HEADER_SIZE,
            outMouse,
        )
    }

    fun tryReadMouse(
        payload: ByteArray,
        offset: Int,
        length: Int,
        outMouse: MutableMousePayload,
    ): ProtocolErrorCode {
        if (length != ProtocolConstants.MOUSE_PAYLOAD_SIZE || !hasRange(payload, offset, length)) {
            outMouse.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        val buttons = readU8(payload, offset + 8)
        val flags = readU8(payload, offset + 9)
        val reserved = readU16LE(payload, offset + 10)

        if ((buttons and ProtocolConstants.VALID_MOUSE_BUTTONS_MASK.inv()) != 0 ||
            flags != 0 ||
            reserved != 0
        ) {
            outMouse.reset()
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        outMouse.set(
            dx = readI16LE(payload, offset),
            dy = readI16LE(payload, offset + 2),
            wheelY = readI16LE(payload, offset + 4),
            wheelX = readI16LE(payload, offset + 6),
            buttons = buttons,
            flags = flags,
            reserved = reserved,
        )
        return ProtocolErrorCode.NONE
    }
}
