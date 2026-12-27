package io.github.adyan5786.phantompad.core.protocol

import io.github.adyan5786.phantompad.core.time.IClock

/**
 * Reliable control mini-channel over v1 frames with 50/100/200/400 ms exponential
 * retransmit backoff, 64-ID sliding receive window, deduplication, and in-order delivery.
 */
class ControlChannel(
    private val clock: IClock,
    options: ControlChannelOptions = ControlChannelOptions(),
) {
    private val maxInFlight: Int
    private val gate = Any()

    private val pending = ArrayList<PendingSend>()
    private var txNextMsgId: Int

    private var rxHighWaterMark: Int
    private var rxSeenMask: Long = 0L
    private var rxNextDeliverMsgId: Int
    private val reorderBuffer = HashMap<Int, ControlMessage>()

    init {
        require(options.initialTxMsgId in 1..0xFFFF) {
            "initialTxMsgId must be 1..65535: ${options.initialTxMsgId}"
        }
        require(options.initialRxMsgId in 1..0xFFFF) {
            "initialRxMsgId must be 1..65535: ${options.initialRxMsgId}"
        }
        require(options.maxInFlight in 1..WINDOW_SIZE) {
            "maxInFlight must be 1..$WINDOW_SIZE: ${options.maxInFlight}"
        }

        maxInFlight = options.maxInFlight
        txNextMsgId = options.initialTxMsgId
        rxNextDeliverMsgId = options.initialRxMsgId
        rxHighWaterMark = prevMsgId(options.initialRxMsgId)
    }

    @Volatile
    var onTransmit: ((ControlTransmit) -> Unit)? = null

    @Volatile
    var onSendAck: ((Int) -> Unit)? = null

    @Volatile
    var onDelivered: ((ControlMessage) -> Unit)? = null

    @Volatile
    var onAcked: ((Int) -> Unit)? = null

    @Volatile
    var onFailed: ((Int, ProtocolErrorCode) -> Unit)? = null

    val pendingSendCount: Int
        get() = synchronized(gate) { pending.size }

    val bufferedReceiveCount: Int
        get() = synchronized(gate) { reorderBuffer.size }

    val nextTxMsgId: Int
        get() = synchronized(gate) { txNextMsgId }

    val nextDeliverMsgId: Int
        get() = synchronized(gate) { rxNextDeliverMsgId }

    fun trySend(
        type: MessageType,
        body: ByteArray,
        offset: Int = 0,
        length: Int = body.size,
    ): Int {
        if (!isSupportedReliableType(type) ||
            length < 0 ||
            length > MAX_RELIABLE_BODY_SIZE ||
            !hasRange(body, offset, length)
        ) {
            return 0
        }

        val msgId: Int
        val initialTransmit: ControlTransmit
        synchronized(gate) {
            if (pending.size >= maxInFlight) {
                return 0
            }

            msgId = txNextMsgId
            txNextMsgId = nextMsgId(txNextMsgId)

            val copy = if (length == 0) EMPTY_BYTES else body.copyOfRange(offset, offset + length)
            val nowNs = clock.nowNs()
            val nextDueNs = nowNs + RETRY_DELAYS_MS[0] * NS_PER_MS

            pending.add(PendingSend(msgId, type, copy, attempt = 0, nextDueNs = nextDueNs))
            initialTransmit = ControlTransmit(type, ReliablePrefix(msgId, 0, 0), copy)
        }

        onTransmit?.invoke(initialTransmit)
        return msgId
    }

    fun tick() {
        var retransmits: ArrayList<ControlTransmit>? = null
        var failures: ArrayList<Int>? = null

        synchronized(gate) {
            if (pending.isEmpty()) return

            val nowNs = clock.nowNs()
            for (i in pending.size - 1 downTo 0) {
                val item = pending[i]
                if (nowNs < item.nextDueNs) continue

                if (item.attempt >= MAX_RETRIES) {
                    pending.removeAt(i)
                    if (failures == null) failures = ArrayList(1)
                    failures!!.add(item.msgId)
                    continue
                }

                item.attempt++
                val delayMs = if (item.attempt < RETRY_DELAYS_MS.size) {
                    RETRY_DELAYS_MS[item.attempt]
                } else {
                    FINAL_ACK_TIMEOUT_MS
                }
                item.nextDueNs = nowNs + delayMs * NS_PER_MS

                if (retransmits == null) retransmits = ArrayList(1)
                retransmits!!.add(ControlTransmit(item.type, ReliablePrefix(item.msgId, item.attempt, 0), item.body))
            }
        }

        retransmits?.let { list ->
            val cb = onTransmit
            for (i in list.size - 1 downTo 0) {
                cb?.invoke(list[i])
            }
        }

        failures?.let { list ->
            val cb = onFailed
            for (i in list.size - 1 downTo 0) {
                cb?.invoke(list[i], ProtocolErrorCode.TIMEOUT)
            }
        }
    }

    fun receiveAck(ackMsgId: Int): Boolean {
        if (ackMsgId !in 1..0xFFFF) return false

        var found = false
        synchronized(gate) {
            for (i in 0 until pending.size) {
                if (pending[i].msgId == ackMsgId) {
                    pending.removeAt(i)
                    found = true
                    break
                }
            }
        }

        if (found) {
            onAcked?.invoke(ackMsgId)
        }
        return found
    }

    fun cancelPendingByType(type: MessageType): Int {
        var removed = 0
        synchronized(gate) {
            for (i in pending.size - 1 downTo 0) {
                if (pending[i].type == type) {
                    pending.removeAt(i)
                    removed++
                }
            }
        }
        return removed
    }

    fun receivePayload(frame: ByteArray, headerResult: MutableHeaderResult): ControlReceiveStatus {
        if (FrameReader.tryUnwrapReliable(frame, headerResult) != ProtocolErrorCode.NONE) {
            return ControlReceiveStatus.DROPPED
        }
        if (!headerResult.hasReliable) {
            return ControlReceiveStatus.DROPPED
        }
        val type = headerResult.header.type ?: return ControlReceiveStatus.DROPPED
        return receive(
            type = type,
            prefix = headerResult.reliable.toImmutable(),
            body = frame,
            offset = headerResult.bodyOffset,
            length = headerResult.bodyLength,
        )
    }

    fun receivePayload(
        header: FrameHeader,
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size,
    ): ControlReceiveStatus {
        val type = header.type ?: return ControlReceiveStatus.DROPPED
        if ((header.flags and FrameFlags.RELIABLE) == 0 ||
            length < ProtocolConstants.RELIABLE_PREFIX_SIZE ||
            !hasRange(payload, offset, length)
        ) {
            return ControlReceiveStatus.DROPPED
        }
        val msgId = readU16LE(payload, offset)
        val attempt = readU8(payload, offset + 2)
        val reserved = readU8(payload, offset + 3)
        return receive(
            type = type,
            prefix = ReliablePrefix(msgId, attempt, reserved),
            body = payload,
            offset = offset + ProtocolConstants.RELIABLE_PREFIX_SIZE,
            length = length - ProtocolConstants.RELIABLE_PREFIX_SIZE,
        )
    }

    fun receive(
        type: MessageType,
        prefix: ReliablePrefix,
        body: ByteArray,
        offset: Int = 0,
        length: Int = body.size,
    ): ControlReceiveStatus {
        if (prefix.msgId !in 1..0xFFFF ||
            prefix.reserved != 0 ||
            !isSupportedReliableType(type) ||
            length < 0 ||
            length > MAX_RELIABLE_BODY_SIZE ||
            !hasRange(body, offset, length)
        ) {
            return ControlReceiveStatus.DROPPED
        }

        val status: ControlReceiveStatus
        var toDeliver: ArrayList<ControlMessage>? = null
        var sendAck = false

        synchronized(gate) {
            val diffHwm = ringDiff(prefix.msgId, rxHighWaterMark)
            if (diffHwm <= -WINDOW_SIZE) {
                return ControlReceiveStatus.DROPPED
            }

            if (diffHwm <= 0) {
                val bit = -diffHwm
                val mask = 1L shl bit
                if ((rxSeenMask and mask) != 0L) {
                    status = ControlReceiveStatus.DUPLICATE
                    sendAck = true
                } else {
                    rxSeenMask = rxSeenMask or mask
                    sendAck = true
                    val out = ArrayList<ControlMessage>(1)
                    status = acceptInOrderOrBufferLocked(prefix.msgId, type, body, offset, length, out)
                    if (out.isNotEmpty()) toDeliver = out
                }
            } else {
                val diffDeliver = ringDiff(prefix.msgId, rxNextDeliverMsgId)
                if (diffDeliver < 0 || diffDeliver >= WINDOW_SIZE) {
                    return ControlReceiveStatus.DROPPED
                }

                rxHighWaterMark = prefix.msgId
                rxSeenMask = if (diffHwm >= WINDOW_SIZE) 1L else (rxSeenMask shl diffHwm) or 1L
                sendAck = true
                val out = ArrayList<ControlMessage>(1)
                status = acceptInOrderOrBufferLocked(prefix.msgId, type, body, offset, length, out)
                if (out.isNotEmpty()) toDeliver = out
            }
        }

        if (sendAck) {
            onSendAck?.invoke(prefix.msgId)
        }

        toDeliver?.let { list ->
            val cb = onDelivered
            for (i in 0 until list.size) {
                cb?.invoke(list[i])
            }
        }

        return status
    }

    private fun acceptInOrderOrBufferLocked(
        msgId: Int,
        type: MessageType,
        body: ByteArray,
        offset: Int,
        length: Int,
        toDeliver: MutableList<ControlMessage>,
    ): ControlReceiveStatus {
        val copy = if (length == 0) EMPTY_BYTES else body.copyOfRange(offset, offset + length)
        val message = ControlMessage(type, msgId, copy)

        if (msgId != rxNextDeliverMsgId) {
            reorderBuffer[msgId] = message
            return ControlReceiveStatus.BUFFERED
        }

        toDeliver.add(message)
        rxNextDeliverMsgId = nextMsgId(rxNextDeliverMsgId)

        while (true) {
            val next = reorderBuffer.remove(rxNextDeliverMsgId) ?: break
            toDeliver.add(next)
            rxNextDeliverMsgId = nextMsgId(rxNextDeliverMsgId)
        }

        return ControlReceiveStatus.DELIVERED
    }

    private class PendingSend(
        val msgId: Int,
        val type: MessageType,
        val body: ByteArray,
        var attempt: Int,
        var nextDueNs: Long,
    )

    companion object {
        const val WINDOW_SIZE: Int = 64
        const val MAX_RETRIES: Int = 4
        const val MAX_RELIABLE_BODY_SIZE: Int =
            ProtocolConstants.MAX_PAYLOAD_SIZE - ProtocolConstants.RELIABLE_PREFIX_SIZE

        private val RETRY_DELAYS_MS = intArrayOf(50, 100, 200, 400)
        private const val FINAL_ACK_TIMEOUT_MS = 400
        private const val NS_PER_MS = 1_000_000L
        private val EMPTY_BYTES = ByteArray(0)

        private fun isSupportedReliableType(type: MessageType): Boolean = when (type) {
            MessageType.BYE,
            MessageType.HS_MSG,
            MessageType.CONFIG,
            MessageType.LAYOUT,
            MessageType.KEYBOARD -> true
            else -> false
        }

        internal fun ringDiff(a: Int, b: Int): Int {
            var diff = a - b
            if (diff > 32767) diff -= 65535
            else if (diff < -32767) diff += 65535
            return diff
        }

        internal fun nextMsgId(id: Int): Int = if (id == 0xFFFF) 1 else id + 1

        internal fun prevMsgId(id: Int): Int = if (id <= 1) 0xFFFF else id - 1
    }
}
