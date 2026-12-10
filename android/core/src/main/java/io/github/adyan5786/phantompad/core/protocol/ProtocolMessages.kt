package io.github.adyan5786.phantompad.core.protocol

import io.github.adyan5786.phantompad.core.pad.PadState

data class FrameHeader(
    val version: Int,
    val typeCode: Int,
    val flags: Int,
    val sessionId: Long,
    val counter: Long,
) {
    val type: MessageType? get() = MessageType.fromCode(typeCode)

    constructor(
        version: Int,
        type: MessageType,
        flags: Int,
        sessionId: Long,
        counter: Long,
    ) : this(version, type.code, flags, sessionId, counter)
}

class MutableFrameHeader(
    var version: Int = 0,
    var typeCode: Int = 0,
    var flags: Int = 0,
    var sessionId: Long = 0L,
    var counter: Long = 0L,
) {
    val type: MessageType? get() = MessageType.fromCode(typeCode)

    fun set(version: Int, typeCode: Int, flags: Int, sessionId: Long, counter: Long) {
        this.version = version
        this.typeCode = typeCode
        this.flags = flags
        this.sessionId = sessionId
        this.counter = counter
    }

    fun set(version: Int, type: MessageType, flags: Int, sessionId: Long, counter: Long) =
        set(version, type.code, flags, sessionId, counter)

    fun reset() = set(0, 0, 0, 0L, 0L)

    fun toImmutable(): FrameHeader = FrameHeader(version, typeCode, flags, sessionId, counter)
}

data class ReliablePrefix(
    val msgId: Int,
    val attempt: Int,
    val reserved: Int = 0,
)

class MutableReliablePrefix(
    var msgId: Int = 0,
    var attempt: Int = 0,
    var reserved: Int = 0,
) {
    fun reset() {
        msgId = 0
        attempt = 0
        reserved = 0
    }

    fun toImmutable(): ReliablePrefix = ReliablePrefix(msgId, attempt, reserved)
}

data class StatePayload(
    val buttons: Int,
    val latch: Int,
    val leftX: Short,
    val leftY: Short,
    val rightX: Short,
    val rightY: Short,
    val leftTrigger: Int,
    val rightTrigger: Int,
    val gyroX: Short,
    val gyroY: Short,
    val gyroZ: Short,
    val gravityX: Short,
    val gravityY: Short,
    val gravityZ: Short,
    val motionFlags: Int,
    val phoneTimestampUs: Long,
) {
    fun toPadState(): PadState =
        PadState(buttons, leftX, leftY, rightX, rightY, leftTrigger, rightTrigger).normalize()

    companion object {
        fun fromPadState(state: PadState, latch: Int, phoneTimestampUs: Long): StatePayload {
            val normalized = state.normalize()
            return StatePayload(
                buttons = normalized.buttons,
                latch = latch and ProtocolConstants.VALID_BUTTON_MASK,
                leftX = normalized.leftX,
                leftY = normalized.leftY,
                rightX = normalized.rightX,
                rightY = normalized.rightY,
                leftTrigger = normalized.leftTrigger,
                rightTrigger = normalized.rightTrigger,
                gyroX = 0,
                gyroY = 0,
                gyroZ = 0,
                gravityX = 0,
                gravityY = 0,
                gravityZ = 0,
                motionFlags = 0,
                phoneTimestampUs = phoneTimestampUs,
            )
        }
    }
}

class MutableStatePayload(
    var buttons: Int = 0,
    var latch: Int = 0,
    var leftX: Short = 0,
    var leftY: Short = 0,
    var rightX: Short = 0,
    var rightY: Short = 0,
    var leftTrigger: Int = 0,
    var rightTrigger: Int = 0,
    var gyroX: Short = 0,
    var gyroY: Short = 0,
    var gyroZ: Short = 0,
    var gravityX: Short = 0,
    var gravityY: Short = 0,
    var gravityZ: Short = 0,
    var motionFlags: Int = 0,
    var phoneTimestampUs: Long = 0L,
) {
    fun setFromPadState(state: PadState, latch: Int, phoneTimestampUs: Long) {
        val normalized = state.normalize()
        buttons = normalized.buttons
        this.latch = latch and ProtocolConstants.VALID_BUTTON_MASK
        leftX = normalized.leftX
        leftY = normalized.leftY
        rightX = normalized.rightX
        rightY = normalized.rightY
        leftTrigger = normalized.leftTrigger
        rightTrigger = normalized.rightTrigger
        gyroX = 0
        gyroY = 0
        gyroZ = 0
        gravityX = 0
        gravityY = 0
        gravityZ = 0
        motionFlags = 0
        this.phoneTimestampUs = phoneTimestampUs
    }

    fun reset() {
        buttons = 0
        latch = 0
        leftX = 0
        leftY = 0
        rightX = 0
        rightY = 0
        leftTrigger = 0
        rightTrigger = 0
        gyroX = 0
        gyroY = 0
        gyroZ = 0
        gravityX = 0
        gravityY = 0
        gravityZ = 0
        motionFlags = 0
        phoneTimestampUs = 0L
    }

    fun toImmutable(): StatePayload = StatePayload(
        buttons, latch, leftX, leftY, rightX, rightY, leftTrigger, rightTrigger,
        gyroX, gyroY, gyroZ, gravityX, gravityY, gravityZ, motionFlags, phoneTimestampUs,
    )
}

data class AckPayload(
    val ackCounter: Long,
    val echoedPhoneTimestampUs: Long,
    val rxReceived: Long,
    val rxLost: Long,
    val rxOutOfOrder: Long,
    val hostLoadPct: Int,
    val hostQueueDepth: Int,
    val ackMsgId: Int,
)

data class PingPayload(val senderTimestampUs: Long)

data class PongPayload(val echoedTimestampUs: Long, val responderTimestampUs: Long)

data class ByePayload(
    val reason: ByeReason,
    val errorCode: Int,
    val flags: Int = 0,
)

data class ErrorPayload(
    val errorCode: Int,
    val offendingType: Int,
    val offendingVersion: Int,
    val minVersion: Int,
    val maxVersion: Int,
    val detail: Int,
    val offendingCounterLow: Long,
)

data class HelloPayload(
    val minVersion: Int,
    val maxVersion: Int,
    val capabilities: Int,
    val clientId: Bytes16,
    val clientNonce: Bytes16,
    val preferredTickHz: Int,
    val reserved: Int = 0,
)

data class HelloAckPayload(
    val selectedVersion: Int,
    val minVersion: Int,
    val maxVersion: Int,
    val authRequired: Boolean,
    val capabilities: Int,
    val negotiatedTickHz: Int,
    val hostId: Bytes16,
    val hostNonce: Bytes16,
)

data class HsMsgPayload(
    val hsPattern: HsPattern,
    val msgIndex: Int,
    val noiseBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is HsMsgPayload &&
            hsPattern == other.hsPattern &&
            msgIndex == other.msgIndex &&
            noiseBytes.contentEquals(other.noiseBytes))

    override fun hashCode(): Int {
        var result = hsPattern.hashCode()
        result = 31 * result + msgIndex
        result = 31 * result + noiseBytes.contentHashCode()
        return result
    }
}

data class DiscoverReqPayload(
    val minVersion: Int,
    val maxVersion: Int,
    val reserved: Int,
    val probeTag: Long,
)

data class DiscoverRespPayload(
    val minVersion: Int,
    val maxVersion: Int,
    val udpPort: Int,
    val echoedProbeTag: Long,
    val hostId: Bytes16,
    val capabilities: Int,
    val busy: Boolean,
    val hostName: String,
)

data class ConfigPayload(
    val inputRateHz: Int,
    val idleTimeoutSec: Int,
    val activeFeatures: Int,
    val reserved: Int = 0,
)

data class LayoutPayload(
    val layoutHash: Long,
    val chunkIndex: Int,
    val totalChunks: Int,
    val chunkData: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is LayoutPayload &&
            layoutHash == other.layoutHash &&
            chunkIndex == other.chunkIndex &&
            totalChunks == other.totalChunks &&
            chunkData.contentEquals(other.chunkData))

    override fun hashCode(): Int {
        var result = layoutHash.hashCode()
        result = 31 * result + chunkIndex
        result = 31 * result + totalChunks
        result = 31 * result + chunkData.contentHashCode()
        return result
    }
}

data class RumblePayload(
    val leftMotor: Int,
    val rightMotor: Int,
    val durationMs: Int,
)
