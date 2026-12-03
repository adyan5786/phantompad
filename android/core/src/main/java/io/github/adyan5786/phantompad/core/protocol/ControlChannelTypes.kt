package io.github.adyan5786.phantompad.core.protocol

data class ControlTransmit(
    val type: MessageType,
    val prefix: ReliablePrefix,
    val body: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is ControlTransmit &&
            type == other.type &&
            prefix == other.prefix &&
            body.contentEquals(other.body))

    override fun hashCode(): Int {
        var result = type.hashCode()
        result = 31 * result + prefix.hashCode()
        result = 31 * result + body.contentHashCode()
        return result
    }
}

data class ControlMessage(
    val type: MessageType,
    val msgId: Int,
    val body: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is ControlMessage &&
            type == other.type &&
            msgId == other.msgId &&
            body.contentEquals(other.body))

    override fun hashCode(): Int {
        var result = type.hashCode()
        result = 31 * result + msgId
        result = 31 * result + body.contentHashCode()
        return result
    }
}

enum class ControlReceiveStatus {
    DELIVERED,
    BUFFERED,
    DUPLICATE,
    DROPPED,
}

data class ControlChannelOptions(
    val initialTxMsgId: Int = 1,
    val initialRxMsgId: Int = 1,
    val maxInFlight: Int = ControlChannel.WINDOW_SIZE,
)
