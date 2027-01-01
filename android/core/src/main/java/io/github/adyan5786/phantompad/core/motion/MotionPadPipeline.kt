package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.input.StickMath
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.PadState
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants

fun interface PadOutputSink {
    fun onPadOutput(
        buttons: Int,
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
    )
}

/**
 * Thread-safe, zero-allocation motion+touch combiner producing [PadState] and optional DSU motion outputs.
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

    @Volatile
    var cachedRotation: LandscapeRotation = LandscapeRotation.ROTATION_90
        private set

    private var touchButtons: Int = PadButtons.NONE
    private var touchLeftX: Short = 0
    private var touchLeftY: Short = 0
    private var touchRightX: Short = 0
    private var touchRightY: Short = 0
    private var touchLeftTrigger: Int = 0
    private var touchRightTrigger: Int = 0

    private var dsuGyroX: Short = 0
    private var dsuGyroY: Short = 0
    private var dsuGyroZ: Short = 0
    private var dsuAccelX: Short = 0
    private var dsuAccelY: Short = 0
    private var dsuAccelZ: Short = 0
    private var hasDsuGyro: Boolean = false
    private var hasDsuAccel: Boolean = false

    private var smoothDsuTiltX: Float = 0f
    private var smoothDsuTiltY: Float = 0f
    private var lastRawDsuTiltX: Float = 0f
    private var lastRawDsuTiltY: Float = 0f
    private var dsuTiltRefX: Float = 0f
    private var dsuTiltRefY: Float = 0f
    private var hasDsuTiltSample: Boolean = false
    private var pendingDsuTiltRecenter: Boolean = false

    private var companionMode: Boolean = false

    @Volatile
    var outDsuTiltX: Float = 0f
        private set
    @Volatile
    var outDsuTiltY: Float = 0f
        private set

    @Volatile
    var outButtons: Int = PadButtons.NONE
        private set
    @Volatile
    var outLeftX: Short = 0
        private set
    @Volatile
    var outLeftY: Short = 0
        private set
    @Volatile
    var outRightX: Short = 0
        private set
    @Volatile
    var outRightY: Short = 0
        private set
    @Volatile
    var outLeftTrigger: Int = 0
        private set
    @Volatile
    var outRightTrigger: Int = 0
        private set
    @Volatile
    var outGyroX: Short = 0
        private set
    @Volatile
    var outGyroY: Short = 0
        private set
    @Volatile
    var outGyroZ: Short = 0
        private set
    @Volatile
    var outAccelX: Short = 0
        private set
    @Volatile
    var outAccelY: Short = 0
        private set
    @Volatile
    var outAccelZ: Short = 0
        private set
    @Volatile
    var outMotionFlags: Int = 0
        private set

    val isTiltActive: Boolean
        get() = tiltMapper.isTiltEnabled

    inline fun <T> withLock(block: () -> T): T = synchronized(lockRef()) { block() }

    @PublishedApi
    internal fun lockRef(): Any = lock

    fun setCompanionMode(enabled: Boolean): Boolean = updateAndEmit {
        companionMode = enabled
        if (enabled) {
            touchButtons = PadButtons.NONE
            touchLeftX = 0
            touchLeftY = 0
            touchRightX = 0
            touchRightY = 0
            touchLeftTrigger = 0
            touchRightTrigger = 0
        }
        recomputeLocked()
    }

    fun setConfig(config: MotionConfig): Boolean = updateAndEmit {
        gyroMapper.config = config
        tiltMapper.config = config
        if (config.motionOutput != MotionOutput.DSU) {
            clearDsuSamplesLocked()
        }
        recomputeLocked()
    }

    fun setRotation(rotation: LandscapeRotation): Boolean = updateAndEmit {
        cachedRotation = rotation
        gyroMapper.rotation = rotation
        tiltMapper.rotation = rotation
        recomputeLocked()
    }

    fun setBias(bias: GyroBias): Boolean = updateAndEmit {
        gyroMapper.bias = bias
        recomputeLocked()
    }

    fun recenter(): Boolean = updateAndEmit {
        gyroMapper.recenter()
        tiltMapper.recenterHold()
        if (hasDsuTiltSample) {
            dsuTiltRefX = lastRawDsuTiltX
            dsuTiltRefY = lastRawDsuTiltY
            smoothDsuTiltX = lastRawDsuTiltX
            smoothDsuTiltY = lastRawDsuTiltY
            pendingDsuTiltRecenter = false
        } else {
            dsuTiltRefX = 0f
            dsuTiltRefY = 0f
            pendingDsuTiltRecenter = true
        }
        outDsuTiltX = 0f
        outDsuTiltY = 0f
        recomputeLocked()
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
            clearDsuSamplesLocked()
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
    ): Boolean = updateAndEmit {
        touchButtons = buttons
        touchLeftX = leftX
        touchLeftY = leftY
        touchRightX = rightX
        touchRightY = rightY
        touchLeftTrigger = leftTrigger
        touchRightTrigger = rightTrigger
        recomputeLocked()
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
        val gx: Short
        val gy: Short
        val gz: Short
        val ax: Short
        val ay: Short
        val az: Short
        val mf: Int
        synchronized(lock) {
            b = outButtons; lx = outLeftX; ly = outLeftY; rx = outRightX; ry = outRightY
            lt = outLeftTrigger; rt = outRightTrigger
            gx = outGyroX; gy = outGyroY; gz = outGyroZ
            ax = outAccelX; ay = outAccelY; az = outAccelZ
            mf = outMotionFlags
        }
        outputSink?.onPadOutput(b, lx, ly, rx, ry, lt, rt, gx, gy, gz, ax, ay, az, mf)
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
        updateAndEmit {
            if (gyroMapper.config.motionOutput == MotionOutput.DSU) {
                if (gyroMapper.isGyroEnabled) {
                    val bias = gyroMapper.bias
                    dsuGyroX = MotionWireEncoding.encodeGyroRadPerSec(rxRadPerSec - bias.bx)
                    dsuGyroY = MotionWireEncoding.encodeGyroRadPerSec(ryRadPerSec - bias.by)
                    dsuGyroZ = MotionWireEncoding.encodeGyroRadPerSec(rzRadPerSec - bias.bz)
                    hasDsuGyro = true
                }
            } else {
                gyroMapper.onGyro(rxRadPerSec, ryRadPerSec, rzRadPerSec, timestampNs)
            }
            recomputeLocked()
        }
    }

    override fun onGameRotationVector(qx: Float, qy: Float, qz: Float, qw: Float, timestampNs: Long) {
        updateAndEmit {
            if (gyroMapper.config.motionOutput == MotionOutput.DSU) return@updateAndEmit false
            gyroMapper.onGameRotationVector(qx, qy, qz, qw, timestampNs)
            tiltMapper.onGameRotationVector(qx, qy, qz, qw, timestampNs)
            recomputeLocked()
        }
    }

    override fun onGravity(gx: Float, gy: Float, gz: Float, timestampNs: Long) {
        updateAndEmit {
            if (gyroMapper.config.motionOutput == MotionOutput.DSU) return@updateAndEmit false
            gyroMapper.onGravity(gx, gy, gz, timestampNs)
            tiltMapper.onGravity(gx, gy, gz, timestampNs)
            recomputeLocked()
        }
    }

    override fun onAccel(axMps2: Float, ayMps2: Float, azMps2: Float, timestampNs: Long) {
        updateAndEmit {
            if (gyroMapper.config.motionOutput != MotionOutput.DSU || !gyroMapper.isGyroEnabled) {
                return@updateAndEmit false
            }
            dsuAccelX = MotionWireEncoding.encodeAccelMps2(axMps2)
            dsuAccelY = MotionWireEncoding.encodeAccelMps2(ayMps2)
            dsuAccelZ = MotionWireEncoding.encodeAccelMps2(azMps2)
            hasDsuAccel = true
            val invG = 1f / MotionWireEncoding.STANDARD_GRAVITY_MPS2.toFloat()
            val rawTx = (ayMps2 * invG).coerceIn(-1.5f, 1.5f)
            val rawTy = (axMps2 * invG).coerceIn(-1.5f, 1.5f)
            if (rawTx.isFinite() && rawTy.isFinite()) {
                lastRawDsuTiltX = rawTx
                lastRawDsuTiltY = rawTy
                if (pendingDsuTiltRecenter) {
                    dsuTiltRefX = rawTx
                    dsuTiltRefY = rawTy
                    smoothDsuTiltX = rawTx
                    smoothDsuTiltY = rawTy
                    hasDsuTiltSample = true
                    pendingDsuTiltRecenter = false
                    outDsuTiltX = 0f
                    outDsuTiltY = 0f
                } else {
                    if (!hasDsuTiltSample) {
                        smoothDsuTiltX = rawTx
                        smoothDsuTiltY = rawTy
                        hasDsuTiltSample = true
                    } else {
                        smoothDsuTiltX += DSU_TILT_EMA_ALPHA * (rawTx - smoothDsuTiltX)
                        smoothDsuTiltY += DSU_TILT_EMA_ALPHA * (rawTy - smoothDsuTiltY)
                    }
                    outDsuTiltX = (smoothDsuTiltX - dsuTiltRefX).coerceIn(-1f, 1f)
                    outDsuTiltY = (smoothDsuTiltY - dsuTiltRefY).coerceIn(-1f, 1f)
                }
            }
            recomputeLocked()
        }
    }

    private inline fun updateAndEmit(mutateLocked: () -> Boolean): Boolean {
        val changed: Boolean
        val b: Int
        val lx: Short
        val ly: Short
        val rx: Short
        val ry: Short
        val lt: Int
        val rt: Int
        val gx: Short
        val gy: Short
        val gz: Short
        val ax: Short
        val ay: Short
        val az: Short
        val mf: Int
        synchronized(lock) {
            changed = mutateLocked()
            b = outButtons; lx = outLeftX; ly = outLeftY; rx = outRightX; ry = outRightY
            lt = outLeftTrigger; rt = outRightTrigger
            gx = outGyroX; gy = outGyroY; gz = outGyroZ
            ax = outAccelX; ay = outAccelY; az = outAccelZ
            mf = outMotionFlags
        }
        if (changed) outputSink?.onPadOutput(b, lx, ly, rx, ry, lt, rt, gx, gy, gz, ax, ay, az, mf)
        return changed
    }

    private fun clearDsuSamplesLocked() {
        dsuGyroX = 0
        dsuGyroY = 0
        dsuGyroZ = 0
        dsuAccelX = 0
        dsuAccelY = 0
        dsuAccelZ = 0
        hasDsuGyro = false
        hasDsuAccel = false
        smoothDsuTiltX = 0f
        smoothDsuTiltY = 0f
        lastRawDsuTiltX = 0f
        lastRawDsuTiltY = 0f
        dsuTiltRefX = 0f
        dsuTiltRefY = 0f
        hasDsuTiltSample = false
        pendingDsuTiltRecenter = false
        outDsuTiltX = 0f
        outDsuTiltY = 0f
    }

    private companion object {
        const val DSU_TILT_EMA_ALPHA: Float = 0.20f
    }

    private fun recomputeLocked(): Boolean {
        val effButtons = if (companionMode) PadButtons.NONE else touchButtons
        val effLT = if (companionMode) 0 else touchLeftTrigger
        val effRT = if (companionMode) 0 else touchRightTrigger
        var leftPacked = if (companionMode) 0L else StickMath.pack(touchLeftX, touchLeftY)
        var rightPacked = if (companionMode) 0L else StickMath.pack(touchRightX, touchRightY)

        val isDsuMode = gyroMapper.config.motionOutput == MotionOutput.DSU
        if (!isDsuMode) {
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
        }

        val newLX = StickMath.unpackX(leftPacked)
        val newLY = StickMath.unpackY(leftPacked)
        val newRX = StickMath.unpackX(rightPacked)
        val newRY = StickMath.unpackY(rightPacked)

        val newGX: Short
        val newGY: Short
        val newGZ: Short
        val newAX: Short
        val newAY: Short
        val newAZ: Short
        val newMotionFlags: Int
        if (isDsuMode && gyroMapper.isGyroEnabled) {
            newGX = dsuGyroX
            newGY = dsuGyroY
            newGZ = dsuGyroZ
            newAX = dsuAccelX
            newAY = dsuAccelY
            newAZ = dsuAccelZ
            newMotionFlags = if (hasDsuGyro || hasDsuAccel) ProtocolConstants.MOTION_FLAG_VALID else 0
        } else {
            if (isDsuMode) {
                clearDsuSamplesLocked()
            }
            newGX = 0
            newGY = 0
            newGZ = 0
            newAX = 0
            newAY = 0
            newAZ = 0
            newMotionFlags = 0
        }

        val changed = effButtons != outButtons ||
            newLX != outLeftX ||
            newLY != outLeftY ||
            newRX != outRightX ||
            newRY != outRightY ||
            effLT != outLeftTrigger ||
            effRT != outRightTrigger ||
            newGX != outGyroX ||
            newGY != outGyroY ||
            newGZ != outGyroZ ||
            newAX != outAccelX ||
            newAY != outAccelY ||
            newAZ != outAccelZ ||
            newMotionFlags != outMotionFlags

        outButtons = effButtons
        outLeftX = newLX
        outLeftY = newLY
        outRightX = newRX
        outRightY = newRY
        outLeftTrigger = effLT
        outRightTrigger = effRT
        outGyroX = newGX
        outGyroY = newGY
        outGyroZ = newGZ
        outAccelX = newAX
        outAccelY = newAY
        outAccelZ = newAZ
        outMotionFlags = newMotionFlags
        return changed
    }
}
