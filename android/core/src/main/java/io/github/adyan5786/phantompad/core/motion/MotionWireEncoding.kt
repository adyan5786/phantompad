package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import kotlin.math.roundToLong

/**
 * Pure, zero-allocation wire-format scaling and clamping for DSU motion fields in STATE.
 */
object MotionWireEncoding {
    const val STANDARD_GRAVITY_MPS2: Double = 9.80665
    private const val RAD_TO_DEG: Double = 180.0 / Math.PI
    private const val GYRO_SCALE: Double = ProtocolConstants.MOTION_GYRO_SCALE.toDouble()
    private const val ACCEL_SCALE: Double = ProtocolConstants.MOTION_ACCEL_SCALE.toDouble()

    fun encodeGyroRadPerSec(radPerSec: Float): Short {
        if (!radPerSec.isFinite()) return 0
        val scaled = (radPerSec.toDouble() * RAD_TO_DEG * GYRO_SCALE).roundToLong()
        return scaled.coerceIn(Short.MIN_VALUE.toLong(), Short.MAX_VALUE.toLong()).toShort()
    }

    fun encodeAccelMps2(mps2: Float): Short {
        if (!mps2.isFinite()) return 0
        val scaled = ((mps2.toDouble() / STANDARD_GRAVITY_MPS2) * ACCEL_SCALE).roundToLong()
        return scaled.coerceIn(Short.MIN_VALUE.toLong(), Short.MAX_VALUE.toLong()).toShort()
    }
}
