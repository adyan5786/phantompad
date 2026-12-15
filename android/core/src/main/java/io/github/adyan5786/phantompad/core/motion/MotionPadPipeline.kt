package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.input.StickMath
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.PadState

fun interface PadOutputSink {
    fun onPadOutput(
        buttons: Int,
        leftX: Short,
        leftY: Short,
        rightX: Short,
        rightY: Short,
        leftTrigger: Int,
        rightTrigger: Int,
    )
}

/**
 * Thread-safe, zero-allocation motion+touch combiner producing [PadState] outputs.
 * Touch inputs from UI and sensor samples from [MotionSource] combine cleanly without
 * holding locks across I/O sinks.
 */
class MotionPadPipeline(
    val gyroMapper: GyroStickMapper = GyroStickMapper(),
    val tiltMapper: TiltSteerMapper = TiltSteerMapper(),
) : MotionSampleListener {

    private val lock = Any()

    @Volatile
    var outputSink: PadOutputSink? = null

    private var touchButtons: Int = PadButtons.NONE
    private var touchLeftX: Short = 0
    private var touchLeftY: Short = 0
    private var touchRightX: Short = 0
    private var touchRightY: Short = 0
    private var touchLeftTrigger: Int = 0
    private var touchRightTrigger: Int = 0

    var outButtons: Int = PadButtons.NONE
        private set
    var outLeftX: Short = 0
        private set
    var outLeftY: Short = 0
        private set
    var outRightX: Short = 0
        private set
    var outRightY: Short = 0
        private set
    var outLeftTrigger: Int = 0
        private set
    var outRightTrigger: Int = 0
        private set

    inline fun <T> withLock(block: () -> T): T = synchronized(lockRef()) { block() }

    @PublishedApi
    internal fun lockRef(): Any = lock

    fun setConfig(config: MotionConfig): Boolean {
        val changed: Boolean
        val b: Int
        val lx: Short
        val ly: Short
        val rx: Short
        val ry: Short
        val lt: Int
        val rt: Int
        synchronized(lock) {
            gyroMapper.config = config
            tiltMapper.config = config
            changed = recomputeLocked()
            b = outButtons; lx = outLeftX; ly = outLeftY; rx = outRightX; ry = outRightY; lt = outLeftTrigger; rt = outRightTrigger
        }
        if (changed) outputSink?.onPadOutput(b, lx, ly, rx, ry, lt, rt)
        return changed
    }

    fun setRotation(rotation: LandscapeRotation): Boolean {
        val changed: Boolean
        val b: Int
        val lx: Short
        val ly: Short
        val rx: Short
        val ry: Short
        val lt: Int
        val rt: Int
        synchronized(lock) {
            gyroMapper.rotation = rotation
            tiltMapper.rotation = rotation
            changed = recomputeLocked()
            b = outButtons; lx = outLeftX; ly = outLeftY; rx = outRightX; ry = outRightY; lt = outLeftTrigger; rt = outRightTrigger
        }
        if (changed) outputSink?.onPadOutput(b, lx, ly, rx, ry, lt, rt)
        return changed
    }

    fun setBias(bias: GyroBias): Boolean {
        val changed: Boolean
        val b: Int
        val lx: Short
        val ly: Short
        val rx: Short
        val ry: Short
        val lt: Int
        val rt: Int
        synchronized(lock) {
            gyroMapper.bias = bias
            changed = recomputeLocked()
            b = outButtons; lx = outLeftX; ly = outLeftY; rx = outRightX; ry = outRightY; lt = outLeftTrigger; rt = outRightTrigger
        }
        if (changed) outputSink?.onPadOutput(b, lx, ly, rx, ry, lt, rt)
        return changed
    }

    fun recenter(): Boolean {
        val changed: Boolean
        val b: Int
        val lx: Short
        val ly: Short
        val rx: Short
        val ry: Short
        val lt: Int
        val rt: Int
        synchronized(lock) {
            gyroMapper.recenter()
            tiltMapper.recenterHold()
            changed = recomputeLocked()
            b = outButtons; lx = outLeftX; ly = outLeftY; rx = outRightX; ry = outRightY; lt = outLeftTrigger; rt = outRightTrigger
        }
        if (changed) outputSink?.onPadOutput(b, lx, ly, rx, ry, lt, rt)
        return changed
    }

    fun reset() {
        synchronized(lock) {
            touchButtons = PadButtons.NONE
            touchLeftX = 0
            touchLeftY = 0
            touchRightX = 0
            touchRightY = 0
            touchLeftTrigger = 0
            touchRightTrigger = 0
            gyroMapper.reset()
            tiltMapper.reset()
            recomputeLocked()
        }
    }

    fun updateTouchState(
        buttons: Int,
        leftX: Short,
        leftY: Short,
        rightX: Short,
        rightY: Short,
        leftTrigger: Int,
        rightTrigger: Int,
    ): Boolean {
        val changed: Boolean
        val b: Int
        val lx: Short
        val ly: Short
        val rx: Short
        val ry: Short
        val lt: Int
        val rt: Int
        synchronized(lock) {
            touchButtons = buttons
            touchLeftX = leftX
            touchLeftY = leftY
            touchRightX = rightX
            touchRightY = rightY
            touchLeftTrigger = leftTrigger
            touchRightTrigger = rightTrigger
            changed = recomputeLocked()
            b = outButtons; lx = outLeftX; ly = outLeftY; rx = outRightX; ry = outRightY; lt = outLeftTrigger; rt = outRightTrigger
        }
        if (changed) outputSink?.onPadOutput(b, lx, ly, rx, ry, lt, rt)
        return changed
    }

    fun syncFromProcessorLocked(processor: MultiTouchProcessor): Boolean {
        touchButtons = processor.buttons
        touchLeftX = processor.touchLeftX
        touchLeftY = processor.touchLeftY
        touchRightX = processor.touchRightX
        touchRightY = processor.touchRightY
        touchLeftTrigger = processor.leftTrigger
        touchRightTrigger = processor.rightTrigger
        return recomputeLocked()
    }

    fun emitSnapshotIfChanged(changed: Boolean) {
        if (!changed) return
        val b: Int
        val lx: Short
        val ly: Short
        val rx: Short
        val ry: Short
        val lt: Int
        val rt: Int
        synchronized(lock) {
            b = outButtons; lx = outLeftX; ly = outLeftY; rx = outRightX; ry = outRightY; lt = outLeftTrigger; rt = outRightTrigger
        }
        outputSink?.onPadOutput(b, lx, ly, rx, ry, lt, rt)
    }

    fun snapshotPadState(): PadState = synchronized(lock) {
        PadState(
            buttons = outButtons,
            leftX = outLeftX,
            leftY = outLeftY,
            rightX = outRightX,
            rightY = outRightY,
            leftTrigger = outLeftTrigger,
            rightTrigger = outRightTrigger,
        )
    }

    override fun onGyro(rxRadPerSec: Float, ryRadPerSec: Float, rzRadPerSec: Float, timestampNs: Long) {
        val changed: Boolean
        val b: Int
        val lx: Short
        val ly: Short
        val rx: Short
        val ry: Short
        val lt: Int
        val rt: Int
        synchronized(lock) {
            gyroMapper.onGyro(rxRadPerSec, ryRadPerSec, rzRadPerSec, timestampNs)
            changed = recomputeLocked()
            b = outButtons; lx = outLeftX; ly = outLeftY; rx = outRightX; ry = outRightY; lt = outLeftTrigger; rt = outRightTrigger
        }
        if (changed) outputSink?.onPadOutput(b, lx, ly, rx, ry, lt, rt)
    }

    override fun onGameRotationVector(qx: Float, qy: Float, qz: Float, qw: Float, timestampNs: Long) {
        val changed: Boolean
        val b: Int
        val lx: Short
        val ly: Short
        val rx: Short
        val ry: Short
        val lt: Int
        val rt: Int
        synchronized(lock) {
            gyroMapper.onGameRotationVector(qx, qy, qz, qw, timestampNs)
            tiltMapper.onGameRotationVector(qx, qy, qz, qw, timestampNs)
            changed = recomputeLocked()
            b = outButtons; lx = outLeftX; ly = outLeftY; rx = outRightX; ry = outRightY; lt = outLeftTrigger; rt = outRightTrigger
        }
        if (changed) outputSink?.onPadOutput(b, lx, ly, rx, ry, lt, rt)
    }

    override fun onGravity(gx: Float, gy: Float, gz: Float, timestampNs: Long) {
        val changed: Boolean
        val b: Int
        val lx: Short
        val ly: Short
        val rx: Short
        val ry: Short
        val lt: Int
        val rt: Int
        synchronized(lock) {
            gyroMapper.onGravity(gx, gy, gz, timestampNs)
            tiltMapper.onGravity(gx, gy, gz, timestampNs)
            changed = recomputeLocked()
            b = outButtons; lx = outLeftX; ly = outLeftY; rx = outRightX; ry = outRightY; lt = outLeftTrigger; rt = outRightTrigger
        }
        if (changed) outputSink?.onPadOutput(b, lx, ly, rx, ry, lt, rt)
    }

    private fun recomputeLocked(): Boolean {
        var leftPacked = StickMath.pack(touchLeftX, touchLeftY)
        var rightPacked = StickMath.pack(touchRightX, touchRightY)

        if (tiltMapper.isTiltEnabled) {
            when (tiltMapper.config.tiltTargetAxis) {
                TiltOutputAxis.LEFT_X, TiltOutputAxis.LEFT_Y -> {
                    leftPacked = tiltMapper.combineLeftStickPacked(
                        StickMath.unpackX(leftPacked),
                        StickMath.unpackY(leftPacked),
                    )
                }
                TiltOutputAxis.RIGHT_X, TiltOutputAxis.RIGHT_Y -> {
                    rightPacked = tiltMapper.combineRightStickPacked(
                        StickMath.unpackX(rightPacked),
                        StickMath.unpackY(rightPacked),
                    )
                }
            }
        }

        rightPacked = gyroMapper.combineRightStickPacked(
            StickMath.unpackX(rightPacked),
            StickMath.unpackY(rightPacked),
        )

        val newLX = StickMath.unpackX(leftPacked)
        val newLY = StickMath.unpackY(leftPacked)
        val newRX = StickMath.unpackX(rightPacked)
        val newRY = StickMath.unpackY(rightPacked)

        val changed = touchButtons != outButtons ||
            newLX != outLeftX ||
            newLY != outLeftY ||
            newRX != outRightX ||
            newRY != outRightY ||
            touchLeftTrigger != outLeftTrigger ||
            touchRightTrigger != outRightTrigger

        outButtons = touchButtons
        outLeftX = newLX
        outLeftY = newLY
        outRightX = newRX
        outRightY = newRY
        outLeftTrigger = touchLeftTrigger
        outRightTrigger = touchRightTrigger
        return changed
    }
}
