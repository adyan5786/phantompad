package io.github.adyan5786.phantompad.core.protocol

object ProtocolConstants {
    const val MAGIC_0: Byte = 'P'.code.toByte()
    const val MAGIC_1: Byte = 'P'.code.toByte()
    const val VERSION_1: Int = 1

    const val HEADER_SIZE: Int = 17
    const val RELIABLE_PREFIX_SIZE: Int = 4
    const val AEAD_TAG_SIZE: Int = 16
    const val AEAD_NONCE_SIZE: Int = 12

    const val MIN_FRAME_SIZE: Int = HEADER_SIZE
    const val MAX_FRAME_SIZE: Int = 512
    const val MAX_PAYLOAD_SIZE: Int = MAX_FRAME_SIZE - HEADER_SIZE
    const val MAX_ENCRYPTED_PAYLOAD_SIZE: Int = MAX_FRAME_SIZE - HEADER_SIZE - AEAD_TAG_SIZE
    const val STREAM_LENGTH_PREFIX_SIZE: Int = 2

    const val DEFAULT_UDP_PORT: Int = 45821

    const val STATE_PAYLOAD_SIZE: Int = 36
    const val KEYBOARD_BODY_SIZE: Int = 8
    const val MOUSE_PAYLOAD_SIZE: Int = 12
    const val ACK_PAYLOAD_SIZE: Int = 32
    const val PING_PAYLOAD_SIZE: Int = 8
    const val PONG_PAYLOAD_SIZE: Int = 16
    const val BYE_BODY_SIZE: Int = 4
    const val ERROR_PAYLOAD_SIZE: Int = 12
    const val HELLO_PAYLOAD_SIZE: Int = 40 // Dev-link builds only
    const val HELLO_ACK_PAYLOAD_SIZE: Int = 40 // Dev-link builds only
    const val HS_MSG_FIXED_BODY_SIZE: Int = 4
    const val DISCOVER_RESP_FIXED_PAYLOAD_SIZE: Int = 28
    const val MAX_HOST_NAME_BYTES: Int = 64
    const val DISCOVER_RESP_MAX_FRAME_SIZE: Int = HEADER_SIZE + DISCOVER_RESP_FIXED_PAYLOAD_SIZE + MAX_HOST_NAME_BYTES
    const val DISCOVER_REQ_PAYLOAD_SIZE: Int = DISCOVER_RESP_MAX_FRAME_SIZE - HEADER_SIZE
    const val DISCOVER_REQ_MIN_FRAME_SIZE: Int = DISCOVER_RESP_MAX_FRAME_SIZE
    const val CONFIG_BODY_SIZE: Int = 8
    const val LAYOUT_FIXED_BODY_SIZE: Int = 10
    const val RUMBLE_PAYLOAD_SIZE: Int = 6

    const val MAX_HS_MSG_NOISE_BYTES: Int = MAX_PAYLOAD_SIZE - RELIABLE_PREFIX_SIZE - HS_MSG_FIXED_BODY_SIZE
    const val MAX_LAYOUT_CHUNK_BYTES: Int = 400
    const val MIN_INPUT_RATE_HZ: Int = 1
    const val MAX_INPUT_RATE_HZ: Int = 1000

    const val VALID_BUTTON_MASK: Int = 0x7FFF
    const val VALID_FLAGS_MASK: Int = 0x07
    const val VALID_KEYBOARD_MODIFIERS_MASK: Int = 0x0F
    const val VALID_MOUSE_BUTTONS_MASK: Int = 0x1F

    const val MOTION_FLAG_VALID: Int = 0x0001
    const val MOTION_GYRO_SCALE: Int = 16
    const val MOTION_ACCEL_SCALE: Int = 4096

    @Volatile
    var devLinkEnabled: Boolean = false

    fun isDefinedV1Type(code: Int, allowDevLink: Boolean = devLinkEnabled): Boolean = when (code) {
        MessageType.STATE.code,
        MessageType.KEYBOARD.code,
        MessageType.MOUSE.code,
        MessageType.ACK.code,
        MessageType.PING.code,
        MessageType.PONG.code,
        MessageType.BYE.code,
        MessageType.ERROR.code,
        MessageType.HS_MSG.code,
        MessageType.DISCOVER_REQ.code,
        MessageType.DISCOVER_RESP.code,
        MessageType.CONFIG.code,
        MessageType.LAYOUT.code,
        MessageType.RUMBLE.code -> true
        MessageType.HELLO.code,
        MessageType.HELLO_ACK.code -> allowDevLink
        else -> false
    }
}

enum class MessageType(val code: Int) {
    INVALID(0x00),
    STATE(0x01),
    KEYBOARD(0x03),
    MOUSE(0x04),
    ACK(0x20),
    PING(0x21),
    PONG(0x22),
    BYE(0x23),
    ERROR(0x24),
    HELLO(0x40),
    HELLO_ACK(0x41),
    HS_MSG(0x44),
    DISCOVER_REQ(0x60),
    DISCOVER_RESP(0x61),
    CONFIG(0x80),
    LAYOUT(0x81),
    RUMBLE(0x82);

    companion object {
        fun fromCode(code: Int): MessageType? = entries.firstOrNull { it.code == code }
    }
}

object FrameFlags {
    const val NONE: Int = 0
    const val ENCRYPTED: Int = 0x01
    const val RELIABLE: Int = 0x02
    const val ACK_REQ: Int = 0x04
}

enum class ProtocolErrorCode(val code: Int) {
    NONE(0x0000),
    INTERNAL(0x0001),
    UNSUPPORTED_VERSION(0x0002),
    MALFORMED_FRAME(0x0003),
    UNKNOWN_TYPE(0x0004),
    INVALID_SESSION(0x0005),
    AUTH_FAILED(0x0006),
    REPLAY_DETECTED(0x0007),
    BUSY(0x0008),
    RATE_LIMITED(0x0009),
    TIMEOUT(0x000A),
    DRIVER_UNAVAILABLE(0x000B);

    companion object {
        fun fromCode(code: Int): ProtocolErrorCode? = entries.firstOrNull { it.code == code }
    }
}

enum class ByeReason(val code: Int) {
    USER(0),
    ERROR(1),
    SUSPEND(2),
    IDLE(3);

    companion object {
        fun fromCode(code: Int): ByeReason? = entries.firstOrNull { it.code == code }
    }
}

enum class HsPattern(val code: Int) {
    XX(1),
    IK(2);

    fun isValidMsgIndex(msgIndex: Int): Boolean = when (this) {
        XX -> msgIndex in 0..2
        IK -> msgIndex in 0..1
    }

    companion object {
        fun fromCode(code: Int): HsPattern? = entries.firstOrNull { it.code == code }
    }
}

data class ProtocolVersionRange(
    val minVersion: Int,
    val maxVersion: Int,
) {
    val isValid: Boolean
        get() = minVersion in 1..255 && maxVersion in minVersion..255

    fun negotiate(peer: ProtocolVersionRange): Int? {
        if (!isValid || !peer.isValid) return null
        val lo = maxOf(minVersion, peer.minVersion)
        val hi = minOf(maxVersion, peer.maxVersion)
        return if (lo <= hi) hi else null
    }

    companion object {
        val CURRENT = ProtocolVersionRange(ProtocolConstants.VERSION_1, ProtocolConstants.VERSION_1)
    }
}

object ProtocolCapabilities {
    const val NONE: Int = 0
    const val ENCRYPT: Int = 0x0001
    const val RUMBLE: Int = 0x0002
    const val TRANSPORT_UDP: Int = 0x0004
    const val TRANSPORT_BLUETOOTH: Int = 0x0008
    const val PC_INPUT: Int = 0x0010
}

object ConfigFeatures {
    const val NONE: Int = 0
    const val RUMBLE: Int = 0x0001
    const val MOTION: Int = 0x0002
    const val PC_INPUT: Int = 0x0004
}

object KeyboardAction {
    const val TAP: Int = 0
    const val DOWN: Int = 1
    const val UP: Int = 2

    fun isValid(code: Int): Boolean = code in TAP..UP
}

object KeyboardModifiers {
    const val NONE: Int = 0
    const val CTRL: Int = 0x01
    const val SHIFT: Int = 0x02
    const val ALT: Int = 0x04
    const val WIN: Int = 0x08
}

object MouseButtons {
    const val NONE: Int = 0
    const val LEFT: Int = 0x01
    const val RIGHT: Int = 0x02
    const val MIDDLE: Int = 0x04
    const val BACK: Int = 0x08
    const val FORWARD: Int = 0x10
}

data class Bytes16(val w0: Long, val w1: Long) {
    fun writeTo(destination: ByteArray, offset: Int): Boolean {
        if (!hasRange(destination, offset, SIZE)) return false
        writeU64LE(destination, offset, w0)
        writeU64LE(destination, offset + 8, w1)
        return true
    }

    companion object {
        const val SIZE: Int = 16
        val ZERO = Bytes16(0L, 0L)

        fun tryFrom(source: ByteArray, offset: Int = 0, length: Int = source.size - offset): Bytes16? {
            if (length != SIZE || !hasRange(source, offset, SIZE)) return null
            return Bytes16(readI64LE(source, offset), readI64LE(source, offset + 8))
        }
    }
}

data class Bytes32(val w0: Long, val w1: Long, val w2: Long, val w3: Long) {
    fun writeTo(destination: ByteArray, offset: Int): Boolean {
        if (!hasRange(destination, offset, SIZE)) return false
        writeU64LE(destination, offset, w0)
        writeU64LE(destination, offset + 8, w1)
        writeU64LE(destination, offset + 16, w2)
        writeU64LE(destination, offset + 24, w3)
        return true
    }

    companion object {
        const val SIZE: Int = 32
        val ZERO = Bytes32(0L, 0L, 0L, 0L)

        fun tryFrom(source: ByteArray, offset: Int = 0, length: Int = source.size - offset): Bytes32? {
            if (length != SIZE || !hasRange(source, offset, SIZE)) return null
            return Bytes32(
                readI64LE(source, offset),
                readI64LE(source, offset + 8),
                readI64LE(source, offset + 16),
                readI64LE(source, offset + 24),
            )
        }
    }
}
