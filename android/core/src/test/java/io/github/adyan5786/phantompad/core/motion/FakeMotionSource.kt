package io.github.adyan5786.phantompad.core.motion

class FakeMotionSource(
    override val availableSensors: Set<MotionSensorKind> = setOf(
        MotionSensorKind.GYROSCOPE,
        MotionSensorKind.GAME_ROTATION_VECTOR,
        MotionSensorKind.GRAVITY,
        MotionSensorKind.ACCELEROMETER,
    ),
) : MotionSource {

    override var isRegistered: Boolean = false
        private set

    var accelerometerRegistered: Boolean = false
        private set

    var registerCalls: Int = 0
        private set

    var unregisterCalls: Int = 0
        private set

    var closed: Boolean = false
        private set

    private var listener: MotionSampleListener? = null

    override fun register(listener: MotionSampleListener, includeAccelerometer: Boolean): Boolean {
        if (closed || availableSensors.isEmpty()) return false
        registerCalls++
        this.listener = listener
        isRegistered = true
        accelerometerRegistered = includeAccelerometer && MotionSensorKind.ACCELEROMETER in availableSensors
        return true
    }

    override fun unregister() {
        if (isRegistered) {
            unregisterCalls++
        }
        isRegistered = false
        accelerometerRegistered = false
        listener = null
    }

    override fun close() {
        closed = true
        unregister()
    }

    fun emitGyro(rx: Float, ry: Float, rz: Float, timestampNs: Long) {
        if (!isRegistered) return
        listener?.onGyro(rx, ry, rz, timestampNs)
    }

    fun emitGameRotationVector(qx: Float, qy: Float, qz: Float, qw: Float, timestampNs: Long) {
        if (!isRegistered) return
        listener?.onGameRotationVector(qx, qy, qz, qw, timestampNs)
    }

    fun emitGravity(gx: Float, gy: Float, gz: Float, timestampNs: Long) {
        if (!isRegistered) return
        listener?.onGravity(gx, gy, gz, timestampNs)
    }

    fun emitAccel(ax: Float, ay: Float, az: Float, timestampNs: Long) {
        if (!isRegistered || !accelerometerRegistered) return
        listener?.onAccel(ax, ay, az, timestampNs)
    }
}
