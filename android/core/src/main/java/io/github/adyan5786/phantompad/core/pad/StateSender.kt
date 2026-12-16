package io.github.adyan5786.phantompad.core.pad

import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MutableFrameHeader
import io.github.adyan5786.phantompad.core.protocol.MutableStatePayload
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import java.io.Closeable

fun interface StateFrameSink {
    fun onStateFrame(buffer: ByteArray, length: Int)
}

/**
 * Rate-limited (125 Hz), heartbeat-driven (33 ms) STATE frame sender with a single-slot
 * overwrite mailbox and per-button unacked tap latch.
 */
class StateSender(
    private val clock: IClock,
    private val sessionId: Long,
    private val sink: StateFrameSink,
    options: StateSenderOptions = StateSenderOptions(),
) : Closeable {

    private val minIntervalNs: Long = options.minIntervalMs * NS_PER_MS
    private val heartbeatIntervalNs: Long = options.heartbeatIntervalMs * NS_PER_MS
    private val gate = Any()

    private val txBuffer = ByteArray(ProtocolConstants.HEADER_SIZE + ProtocolConstants.STATE_PAYLOAD_SIZE)
    private val txHeader = MutableFrameHeader()
    private val txPayload = MutableStatePayload()
    private val latchPressedAtCounter = LongArray(BUTTON_BIT_COUNT)
    private val timerCallback = Runnable { onTimer() }

    private var timerTask: ScheduledTask? = null
    private var timerDueNs: Long = Long.MAX_VALUE
    private var closed: Boolean = false

    private var hasSentAny: Boolean = false
    private var lastSendNs: Long = 0L
    private var counter: Long = 0L
    private var ackedCounter: Long = 0L
    private var txCount: Long = 0L
    private var txHeartbeatCount: Long = 0L

    private var prevInputButtons: Int = 0
    private var latchMask: Int = 0

    private var mailboxButtons: Int = 0
    private var mailboxLeftX: Short = 0
    private var mailboxLeftY: Short = 0
    private var mailboxRightX: Short = 0
    private var mailboxRightY: Short = 0
    private var mailboxLeftTrigger: Int = 0
    private var mailboxRightTrigger: Int = 0
    private var mailboxGyroX: Short = 0
    private var mailboxGyroY: Short = 0
    private var mailboxGyroZ: Short = 0
    private var mailboxAccelX: Short = 0
    private var mailboxAccelY: Short = 0
    private var mailboxAccelZ: Short = 0
    private var mailboxMotionFlags: Int = 0
    private var hasPendingChange: Boolean = false

    private var lastSentButtons: Int = 0
    private var lastSentLatchMask: Int = 0
    private var lastSentLeftX: Short = 0
    private var lastSentLeftY: Short = 0
    private var lastSentRightX: Short = 0
    private var lastSentRightY: Short = 0
    private var lastSentLeftTrigger: Int = 0
    private var lastSentRightTrigger: Int = 0
    private var lastSentGyroX: Short = 0
    private var lastSentGyroY: Short = 0
    private var lastSentGyroZ: Short = 0
    private var lastSentAccelX: Short = 0
    private var lastSentAccelY: Short = 0
    private var lastSentAccelZ: Short = 0
    private var lastSentMotionFlags: Int = 0

    val lastSentCounter: Long
        get() = synchronized(gate) { counter }

    val lastAckedCounter: Long
        get() = synchronized(gate) { ackedCounter }

    val activeLatch: Int
        get() = synchronized(gate) { latchMask }

    val sentCount: Long
        get() = synchronized(gate) { txCount }

    val heartbeatCount: Long
        get() = synchronized(gate) { txHeartbeatCount }

    fun start() {
        var send = false
        var sendNowNs = 0L
        var snapCounter = 0L
        var snapButtons = 0
        var snapLatch = 0
        var snapLX: Short = 0
        var snapLY: Short = 0
        var snapRX: Short = 0
        var snapRY: Short = 0
        var snapLT = 0
        var snapRT = 0
        var snapGX: Short = 0
        var snapGY: Short = 0
        var snapGZ: Short = 0
        var snapAX: Short = 0
        var snapAY: Short = 0
        var snapAZ: Short = 0
        var snapMF = 0

        synchronized(gate) {
            if (closed || hasSentAny) return
            val nowNs = clock.nowNs()
            send = true
            sendNowNs = nowNs
            snapCounter = commitSendLocked(nowNs, isHeartbeat = false)
            snapButtons = lastSentButtons
            snapLatch = lastSentLatchMask
            snapLX = lastSentLeftX
            snapLY = lastSentLeftY
            snapRX = lastSentRightX
            snapRY = lastSentRightY
            snapLT = lastSentLeftTrigger
            snapRT = lastSentRightTrigger
            snapGX = lastSentGyroX
            snapGY = lastSentGyroY
            snapGZ = lastSentGyroZ
            snapAX = lastSentAccelX
            snapAY = lastSentAccelY
            snapAZ = lastSentAccelZ
            snapMF = lastSentMotionFlags
        }

        if (send) {
            emitAndReschedule(
                sendNowNs, snapCounter, snapButtons, snapLatch,
                snapLX, snapLY, snapRX, snapRY, snapLT, snapRT,
                snapGX, snapGY, snapGZ, snapAX, snapAY, snapAZ, snapMF,
            )
        }
    }

    fun submitState(state: PadState) {
        submitState(
            buttons = state.buttons,
            leftX = state.leftX.toInt(),
            leftY = state.leftY.toInt(),
            rightX = state.rightX.toInt(),
            rightY = state.rightY.toInt(),
            leftTrigger = state.leftTrigger,
            rightTrigger = state.rightTrigger,
        )
    }

    fun submitState(
        buttons: Int,
        leftX: Int,
        leftY: Int,
        rightX: Int,
        rightY: Int,
        leftTrigger: Int,
        rightTrigger: Int,
    ) {
        submitState(
            buttons = buttons,
            leftX = leftX,
            leftY = leftY,
            rightX = rightX,
            rightY = rightY,
            leftTrigger = leftTrigger,
            rightTrigger = rightTrigger,
            gyroX = 0,
            gyroY = 0,
            gyroZ = 0,
            accelX = 0,
            accelY = 0,
            accelZ = 0,
            motionFlags = 0,
        )
    }

    fun submitState(
        buttons: Int,
        leftX: Int,
        leftY: Int,
        rightX: Int,
        rightY: Int,
        leftTrigger: Int,
        rightTrigger: Int,
        gyroX: Int,
        gyroY: Int,
        gyroZ: Int,
        accelX: Int,
        accelY: Int,
        accelZ: Int,
        motionFlags: Int,
    ) {
        val normButtons = buttons and PadButtons.ALL_VALID
        val normLX = clampAxis(leftX)
        val normLY = clampAxis(leftY)
        val normRX = clampAxis(rightX)
        val normRY = clampAxis(rightY)
        val normLT = clampTrigger(leftTrigger)
        val normRT = clampTrigger(rightTrigger)
        val normGX = clampAxis(gyroX)
        val normGY = clampAxis(gyroY)
        val normGZ = clampAxis(gyroZ)
        val normAX = clampAxis(accelX)
        val normAY = clampAxis(accelY)
        val normAZ = clampAxis(accelZ)
        val normMF = motionFlags and ProtocolConstants.MOTION_FLAG_VALID

        var send = false
        var sendNowNs = 0L
        var snapCounter = 0L
        var snapButtons = 0
        var snapLatch = 0
        var snapLX: Short = 0
        var snapLY: Short = 0
        var snapRX: Short = 0
        var snapRY: Short = 0
        var snapLT = 0
        var snapRT = 0
        var snapGX: Short = 0
        var snapGY: Short = 0
        var snapGZ: Short = 0
        var snapAX: Short = 0
        var snapAY: Short = 0
        var snapAZ: Short = 0
        var snapMF = 0

        synchronized(gate) {
            if (closed) return

            val newlyPressed = normButtons and prevInputButtons.inv()
            prevInputButtons = normButtons
            if (newlyPressed != 0) {
                recordButtonPressesLocked(newlyPressed, counter + 1L)
            }

            mailboxButtons = normButtons
            mailboxLeftX = normLX
            mailboxLeftY = normLY
            mailboxRightX = normRX
            mailboxRightY = normRY
            mailboxLeftTrigger = normLT
            mailboxRightTrigger = normRT
            mailboxGyroX = normGX
            mailboxGyroY = normGY
            mailboxGyroZ = normGZ
            mailboxAccelX = normAX
            mailboxAccelY = normAY
            mailboxAccelZ = normAZ
            mailboxMotionFlags = normMF

            val changed = !hasSentAny || mailboxDiffersFromLastSentLocked() || latchMask != lastSentLatchMask
            if (!changed) {
                hasPendingChange = false
                return
            }

            val nowNs = clock.nowNs()
            if (!hasSentAny || nowNs - lastSendNs >= minIntervalNs) {
                send = true
                sendNowNs = nowNs
                snapCounter = commitSendLocked(nowNs, isHeartbeat = false)
                snapButtons = lastSentButtons
                snapLatch = lastSentLatchMask
                snapLX = lastSentLeftX
                snapLY = lastSentLeftY
                snapRX = lastSentRightX
                snapRY = lastSentRightY
                snapLT = lastSentLeftTrigger
                snapRT = lastSentRightTrigger
                snapGX = lastSentGyroX
                snapGY = lastSentGyroY
                snapGZ = lastSentGyroZ
                snapAX = lastSentAccelX
                snapAY = lastSentAccelY
                snapAZ = lastSentAccelZ
                snapMF = lastSentMotionFlags
            } else {
                hasPendingChange = true
                ensureTimerLocked(nowNs, lastSendNs + minIntervalNs)
            }
        }

        if (send) {
            emitAndReschedule(
                sendNowNs, snapCounter, snapButtons, snapLatch,
                snapLX, snapLY, snapRX, snapRY, snapLT, snapRT,
                snapGX, snapGY, snapGZ, snapAX, snapAY, snapAZ, snapMF,
            )
        }
    }

    fun onAck(ackCounter: Long) {
        synchronized(gate) {
            if (closed || ackCounter <= ackedCounter || ackCounter > counter) return
            ackedCounter = ackCounter
            var scan = latchMask
            while (scan != 0) {
                val bit = Integer.numberOfTrailingZeros(scan)
                val flag = 1 shl bit
                scan = scan and flag.inv()
                if (latchPressedAtCounter[bit] <= ackCounter) {
                    latchMask = latchMask and flag.inv()
                }
            }
        }
    }

    override fun close() {
        synchronized(gate) {
            if (closed) return
            closed = true
            hasPendingChange = false
            timerTask?.cancel()
            timerTask = null
            timerDueNs = Long.MAX_VALUE
        }
    }

    private fun onTimer() {
        var send = false
        var sendNowNs = 0L
        var snapCounter = 0L
        var snapButtons = 0
        var snapLatch = 0
        var snapLX: Short = 0
        var snapLY: Short = 0
        var snapRX: Short = 0
        var snapRY: Short = 0
        var snapLT = 0
        var snapRT = 0
        var snapGX: Short = 0
        var snapGY: Short = 0
        var snapGZ: Short = 0
        var snapAX: Short = 0
        var snapAY: Short = 0
        var snapAZ: Short = 0
        var snapMF = 0

        synchronized(gate) {
            if (closed) return
            timerTask = null
            timerDueNs = Long.MAX_VALUE

            val nowNs = clock.nowNs()
            val pendingDirty = hasPendingChange && (mailboxDiffersFromLastSentLocked() || latchMask != lastSentLatchMask)
            if (pendingDirty) {
                val minDueNs = lastSendNs + minIntervalNs
                if (!hasSentAny || nowNs >= minDueNs) {
                    send = true
                    sendNowNs = nowNs
                    snapCounter = commitSendLocked(nowNs, isHeartbeat = false)
                } else {
                    ensureTimerLocked(nowNs, minDueNs)
                    return
                }
            } else {
                hasPendingChange = false
                if (!hasSentAny) return
                val hbDueNs = lastSendNs + heartbeatIntervalNs
                if (nowNs >= hbDueNs) {
                    send = true
                    sendNowNs = nowNs
                    snapCounter = commitSendLocked(nowNs, isHeartbeat = true)
                } else {
                    ensureTimerLocked(nowNs, hbDueNs)
                    return
                }
            }

            snapButtons = lastSentButtons
            snapLatch = lastSentLatchMask
            snapLX = lastSentLeftX
            snapLY = lastSentLeftY
            snapRX = lastSentRightX
            snapRY = lastSentRightY
            snapLT = lastSentLeftTrigger
            snapRT = lastSentRightTrigger
            snapGX = lastSentGyroX
            snapGY = lastSentGyroY
            snapGZ = lastSentGyroZ
            snapAX = lastSentAccelX
            snapAY = lastSentAccelY
            snapAZ = lastSentAccelZ
            snapMF = lastSentMotionFlags
        }

        if (send) {
            emitAndReschedule(
                sendNowNs, snapCounter, snapButtons, snapLatch,
                snapLX, snapLY, snapRX, snapRY, snapLT, snapRT,
                snapGX, snapGY, snapGZ, snapAX, snapAY, snapAZ, snapMF,
            )
        }
    }

    private fun emitAndReschedule(
        nowNs: Long,
        frameCounter: Long,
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
    ) {
        txHeader.set(
            ProtocolConstants.VERSION_1,
            MessageType.STATE,
            FrameFlags.ACK_REQ,
            sessionId,
            frameCounter,
        )
        txPayload.buttons = buttons
        txPayload.latch = latch
        txPayload.leftX = leftX
        txPayload.leftY = leftY
        txPayload.rightX = rightX
        txPayload.rightY = rightY
        txPayload.leftTrigger = leftTrigger
        txPayload.rightTrigger = rightTrigger
        txPayload.gyroX = gyroX
        txPayload.gyroY = gyroY
        txPayload.gyroZ = gyroZ
        txPayload.accelX = accelX
        txPayload.accelY = accelY
        txPayload.accelZ = accelZ
        txPayload.motionFlags = motionFlags
        txPayload.phoneTimestampUs = nowNs / NS_PER_US

        val written = FrameWriter.tryWriteState(txBuffer, 0, txHeader, txPayload)
        if (written > 0) {
            sink.onStateFrame(txBuffer, written)
        }

        synchronized(gate) {
            if (closed) return
            val currentNs = clock.nowNs()
            val desiredDueNs = if (hasPendingChange && (mailboxDiffersFromLastSentLocked() || latchMask != lastSentLatchMask)) {
                lastSendNs + minIntervalNs
            } else {
                lastSendNs + heartbeatIntervalNs
            }
            ensureTimerLocked(currentNs, desiredDueNs)
        }
    }

    private fun commitSendLocked(nowNs: Long, isHeartbeat: Boolean): Long {
        counter += 1L
        txCount += 1L
        if (isHeartbeat) {
            txHeartbeatCount += 1L
        }
        hasSentAny = true
        lastSendNs = nowNs
        hasPendingChange = false

        lastSentButtons = mailboxButtons
        lastSentLatchMask = latchMask
        lastSentLeftX = mailboxLeftX
        lastSentLeftY = mailboxLeftY
        lastSentRightX = mailboxRightX
        lastSentRightY = mailboxRightY
        lastSentLeftTrigger = mailboxLeftTrigger
        lastSentRightTrigger = mailboxRightTrigger
        lastSentGyroX = mailboxGyroX
        lastSentGyroY = mailboxGyroY
        lastSentGyroZ = mailboxGyroZ
        lastSentAccelX = mailboxAccelX
        lastSentAccelY = mailboxAccelY
        lastSentAccelZ = mailboxAccelZ
        lastSentMotionFlags = mailboxMotionFlags
        return counter
    }

    private fun ensureTimerLocked(nowNs: Long, dueNs: Long) {
        if (timerTask != null && timerDueNs == dueNs) return
        timerTask?.cancel()
        timerDueNs = dueNs
        val delayNs = (dueNs - nowNs).coerceAtLeast(0L)
        timerTask = clock.schedule(delayNs, timerCallback)
    }

    private fun recordButtonPressesLocked(newlyPressed: Int, targetCounter: Long) {
        var scan = newlyPressed
        while (scan != 0) {
            val bit = Integer.numberOfTrailingZeros(scan)
            val flag = 1 shl bit
            scan = scan and flag.inv()
            latchMask = latchMask or flag
            latchPressedAtCounter[bit] = targetCounter
        }
    }

    private fun mailboxDiffersFromLastSentLocked(): Boolean =
        mailboxButtons != lastSentButtons ||
            mailboxLeftX != lastSentLeftX ||
            mailboxLeftY != lastSentLeftY ||
            mailboxRightX != lastSentRightX ||
            mailboxRightY != lastSentRightY ||
            mailboxLeftTrigger != lastSentLeftTrigger ||
            mailboxRightTrigger != lastSentRightTrigger ||
            mailboxGyroX != lastSentGyroX ||
            mailboxGyroY != lastSentGyroY ||
            mailboxGyroZ != lastSentGyroZ ||
            mailboxAccelX != lastSentAccelX ||
            mailboxAccelY != lastSentAccelY ||
            mailboxAccelZ != lastSentAccelZ ||
            mailboxMotionFlags != lastSentMotionFlags

    private companion object {
        const val NS_PER_MS = 1_000_000L
        const val NS_PER_US = 1_000L
        const val BUTTON_BIT_COUNT = 15

        fun clampAxis(value: Int): Short =
            value.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

        fun clampTrigger(value: Int): Int =
            value.coerceIn(0, 255)
    }
}
