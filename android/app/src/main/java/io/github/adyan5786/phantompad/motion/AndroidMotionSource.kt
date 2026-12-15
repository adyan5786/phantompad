package io.github.adyan5786.phantompad.motion

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import io.github.adyan5786.phantompad.core.motion.MotionSampleListener
import io.github.adyan5786.phantompad.core.motion.MotionSensorKind
import io.github.adyan5786.phantompad.core.motion.MotionSource
import kotlin.math.sqrt

/**
 * [MotionSource] backed by Android [SensorManager] for gyroscope, game rotation vector,
 * and gravity on a dedicated [HandlerThread] at 8 ms (125 Hz) with zero batching delay.
 */
class AndroidMotionSource(context: Context) : MotionSource {

    private val sensorManager: SensorManager? =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val gyroSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gameRotSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val gravitySensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)

    override val availableSensors: Set<MotionSensorKind> = buildSet {
        if (gyroSensor != null) add(MotionSensorKind.GYROSCOPE)
        if (gameRotSensor != null) add(MotionSensorKind.GAME_ROTATION_VECTOR)
        if (gravitySensor != null) add(MotionSensorKind.GRAVITY)
    }

    private val lifecycleLock = Any()
    private var handlerThread: HandlerThread? = null

    @Volatile
    private var activeListener: MotionSampleListener? = null

    @Volatile
    override var isRegistered: Boolean = false
        private set

    @Volatile
    private var closed: Boolean = false

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val listener = activeListener ?: return
            val values = event.values
            when (event.sensor.type) {
                Sensor.TYPE_GYROSCOPE -> {
                    if (values.size >= 3) {
                        listener.onGyro(values[0], values[1], values[2], event.timestamp)
                    }
                }
                Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                    if (values.size >= 3) {
                        val qx = values[0]
                        val qy = values[1]
                        val qz = values[2]
                        val qw = if (values.size >= 4) {
                            values[3]
                        } else {
                            val rem = 1.0f - (qx * qx + qy * qy + qz * qz)
                            if (rem > 0f) sqrt(rem) else 0f
                        }
                        listener.onGameRotationVector(qx, qy, qz, qw, event.timestamp)
                    }
                }
                Sensor.TYPE_GRAVITY -> {
                    if (values.size >= 3) {
                        listener.onGravity(values[0], values[1], values[2], event.timestamp)
                    }
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    override fun register(listener: MotionSampleListener): Boolean {
        synchronized(lifecycleLock) {
            if (closed) return false
            val sm = sensorManager ?: return false
            if (availableSensors.isEmpty()) return false
            if (isRegistered) {
                activeListener = listener
                return true
            }

            val thread = HandlerThread("PhantomPad-Motion").apply { start() }
            val handler = Handler(thread.looper)
            activeListener = listener

            var anyRegistered = false
            gyroSensor?.let { sensor ->
                if (sm.registerListener(
                        sensorListener,
                        sensor,
                        MotionSource.SAMPLING_PERIOD_US,
                        MotionSource.MAX_REPORT_LATENCY_US,
                        handler,
                    )
                ) {
                    anyRegistered = true
                }
            }
            gameRotSensor?.let { sensor ->
                if (sm.registerListener(
                        sensorListener,
                        sensor,
                        MotionSource.SAMPLING_PERIOD_US,
                        MotionSource.MAX_REPORT_LATENCY_US,
                        handler,
                    )
                ) {
                    anyRegistered = true
                }
            }
            gravitySensor?.let { sensor ->
                if (sm.registerListener(
                        sensorListener,
                        sensor,
                        MotionSource.SAMPLING_PERIOD_US,
                        MotionSource.MAX_REPORT_LATENCY_US,
                        handler,
                    )
                ) {
                    anyRegistered = true
                }
            }

            if (!anyRegistered) {
                activeListener = null
                sm.unregisterListener(sensorListener)
                thread.quitSafely()
                return false
            }

            handlerThread = thread
            isRegistered = true
            return true
        }
    }

    override fun unregister() {
        synchronized(lifecycleLock) {
            if (!isRegistered && handlerThread == null) return
            isRegistered = false
            activeListener = null
            sensorManager?.unregisterListener(sensorListener)
            handlerThread?.quitSafely()
            handlerThread = null
        }
    }

    override fun close() {
        synchronized(lifecycleLock) {
            if (closed) return
            closed = true
        }
        unregister()
    }
}
