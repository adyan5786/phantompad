package io.github.adyan5786.phantompad.motion

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutOrientation
import io.github.adyan5786.phantompad.core.motion.FileGyroBiasStore
import io.github.adyan5786.phantompad.core.motion.GyroBias
import io.github.adyan5786.phantompad.core.motion.GyroBiasCalibrator
import io.github.adyan5786.phantompad.core.motion.GyroCalibrationResult
import io.github.adyan5786.phantompad.core.motion.GyroDriftCheckResult
import io.github.adyan5786.phantompad.core.motion.GyroDriftSelfCheck
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.motion.MotionPadPipeline
import io.github.adyan5786.phantompad.core.motion.MotionSampleListener
import io.github.adyan5786.phantompad.core.motion.MotionSensorKind
import io.github.adyan5786.phantompad.core.motion.MotionSource
import java.io.Closeable
import java.io.File

/**
 * Coordinates persisted [MotionConfig], per-device [GyroBias] storage,
 * 3-second bias calibration, 60-second drift self-check, and [MotionPadPipeline].
 */
class PhoneMotionCoordinator(
    context: Context,
    private val prefs: SharedPreferences,
    private val motionSource: MotionSource,
) : Closeable {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val biasStore = FileGyroBiasStore(File(context.filesDir, "motion/gyro_bias.dat"))
    private val layoutMotionStore = LayoutMotionStore(SharedPrefsMotionPrefStore(prefs))
    val motionStore: LayoutMotionStore get() = layoutMotionStore
    private val deviceId: String = "${Build.MANUFACTURER}_${Build.MODEL}_${Build.HARDWARE}"
    private val companionState = CompanionMotionState(layoutMotionStore, BuiltinLayouts.SWITCH)

    private val calibrator = GyroBiasCalibrator()
    private val driftCheck = GyroDriftSelfCheck()
    private val diagnosticLock = Any()
    private var lastUiProgressNs: Long = 0L

    val pipeline: MotionPadPipeline = MotionPadPipeline()

    val hasGyroSensor: Boolean
        get() = MotionSensorKind.GYROSCOPE in motionSource.availableSensors

    val hasTiltSensor: Boolean
        get() = MotionSensorKind.GRAVITY in motionSource.availableSensors ||
            MotionSensorKind.GAME_ROTATION_VECTOR in motionSource.availableSensors

    var activeLayout by mutableStateOf(companionState.activeLayout)
        private set

    var isMotionCompanionMode by mutableStateOf(false)
        private set

    var motionConfig by mutableStateOf(companionState.motionConfig)
        private set

    var savedBias by mutableStateOf(biasStore.load(deviceId))
        private set

    var calibrationResult by mutableStateOf<GyroCalibrationResult>(GyroCalibrationResult.Idle)
        private set

    var driftCheckResult by mutableStateOf<GyroDriftCheckResult>(GyroDriftCheckResult.Idle)
        private set

    init {
        pipeline.setConfig(motionConfig)
        pipeline.setBias(savedBias ?: GyroBias.ZERO)
    }

    private val diagnosticListener = object : MotionSampleListener {
        override fun onGyro(rxRadPerSec: Float, ryRadPerSec: Float, rzRadPerSec: Float, timestampNs: Long) {
            var finishCalibration: GyroCalibrationResult? = null
            var progressCalibration: GyroCalibrationResult? = null
            var finishDrift: GyroDriftCheckResult? = null
            var progressDrift: GyroDriftCheckResult? = null
            var shouldUnregister = false

            synchronized(diagnosticLock) {
                if (calibrator.isRunning) {
                    val finished = calibrator.onSample(
                        rxRadPerSec = rxRadPerSec,
                        ryRadPerSec = ryRadPerSec,
                        rzRadPerSec = rzRadPerSec,
                        timestampNs = timestampNs,
                        wallClockMs = System.currentTimeMillis(),
                    )
                    if (finished) {
                        finishCalibration = calibrator.state
                        shouldUnregister = !driftCheck.isRunning
                    } else if (timestampNs - lastUiProgressNs >= UI_PROGRESS_INTERVAL_NS) {
                        lastUiProgressNs = timestampNs
                        progressCalibration = calibrator.state
                    }
                } else if (driftCheck.isRunning) {
                    val finished = driftCheck.onSample(
                        rxRadPerSec = rxRadPerSec,
                        ryRadPerSec = ryRadPerSec,
                        rzRadPerSec = rzRadPerSec,
                        timestampNs = timestampNs,
                    )
                    if (finished) {
                        finishDrift = driftCheck.state
                        shouldUnregister = !calibrator.isRunning
                    } else if (timestampNs - lastUiProgressNs >= UI_PROGRESS_INTERVAL_NS) {
                        lastUiProgressNs = timestampNs
                        progressDrift = driftCheck.state
                    }
                }
            }

            if (shouldUnregister) {
                motionSource.unregister()
            }

            finishCalibration?.let { res ->
                if (res is GyroCalibrationResult.Accepted) {
                    biasStore.save(deviceId, res.bias)
                    pipeline.setBias(res.bias)
                    mainHandler.post {
                        savedBias = res.bias
                        calibrationResult = res
                    }
                } else {
                    mainHandler.post { calibrationResult = res }
                }
            } ?: progressCalibration?.let { prog ->
                mainHandler.post {
                    if (calibrationResult is GyroCalibrationResult.Running) {
                        calibrationResult = prog
                    }
                }
            }

            finishDrift?.let { res ->
                mainHandler.post { driftCheckResult = res }
            } ?: progressDrift?.let { prog ->
                mainHandler.post {
                    if (driftCheckResult is GyroDriftCheckResult.Running) {
                        driftCheckResult = prog
                    }
                }
            }
        }
    }

    fun selectMotionOff() {
        updateConfig(motionConfig.copy(gyroMode = GyroMode.OFF, tiltEnabled = false))
    }

    fun updateGyroMode(mode: GyroMode) {
        updateConfig(motionConfig.copy(gyroMode = mode))
    }

    fun updateMotionOutput(output: MotionOutput) {
        if (!isMotionCompanionMode && output == MotionOutput.DSU && activeLayout.orientation == LayoutOrientation.PORTRAIT) {
            return
        }
        updateConfig(motionConfigForOutputChange(motionConfig, output))
    }

    fun updateSensitivity(sensitivity: Float) {
        val clamped = sensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        updateConfig(motionConfig.copy(sensitivityX = clamped, sensitivityY = clamped))
    }

    fun updateTiltEnabled(enabled: Boolean) {
        updateConfig(motionConfig.copy(tiltEnabled = enabled))
    }

    fun updateTiltRangeDegrees(rangeDegrees: Float) {
        val clamped = rangeDegrees.coerceIn(MotionConfig.MIN_TILT_RANGE_DEGREES, MotionConfig.MAX_TILT_RANGE_DEGREES)
        updateConfig(motionConfig.copy(tiltRangeDegrees = clamped))
    }

    fun recenterMotion() {
        pipeline.recenter()
    }

    fun startCalibration() {
        if (!hasGyroSensor) {
            calibrationResult = GyroCalibrationResult.Rejected(GyroCalibrationResult.RejectionReason.INSUFFICIENT_SAMPLES)
            return
        }
        synchronized(diagnosticLock) {
            driftCheck.cancel()
            calibrator.start()
            lastUiProgressNs = 0L
        }
        driftCheckResult = GyroDriftCheckResult.Idle
        calibrationResult = calibrator.state
        if (!motionSource.register(diagnosticListener)) {
            synchronized(diagnosticLock) { calibrator.cancel() }
            calibrationResult = GyroCalibrationResult.Rejected(GyroCalibrationResult.RejectionReason.INSUFFICIENT_SAMPLES)
        }
    }

    fun cancelCalibration() {
        val unregisterNow: Boolean
        synchronized(diagnosticLock) {
            calibrator.cancel()
            unregisterNow = !driftCheck.isRunning
        }
        if (unregisterNow) motionSource.unregister()
        calibrationResult = GyroCalibrationResult.Idle
    }

    fun clearSavedBias() {
        biasStore.clear(deviceId)
        savedBias = null
        pipeline.setBias(GyroBias.ZERO)
        if (calibrationResult is GyroCalibrationResult.Accepted) {
            calibrationResult = GyroCalibrationResult.Idle
        }
    }

    fun startDriftCheck() {
        if (!hasGyroSensor) {
            driftCheckResult = GyroDriftCheckResult.Failed(
                GyroDriftCheckResult.FailureReason.INSUFFICIENT_SAMPLES,
                0f,
                0,
            )
            return
        }
        val activeBias = savedBias ?: GyroBias.ZERO
        synchronized(diagnosticLock) {
            calibrator.cancel()
            driftCheck.start(motionConfig, activeBias)
            lastUiProgressNs = 0L
        }
        calibrationResult = GyroCalibrationResult.Idle
        driftCheckResult = driftCheck.state
        if (!motionSource.register(diagnosticListener)) {
            synchronized(diagnosticLock) { driftCheck.cancel() }
            driftCheckResult = GyroDriftCheckResult.Failed(
                GyroDriftCheckResult.FailureReason.INSUFFICIENT_SAMPLES,
                0f,
                0,
            )
        }
    }

    fun cancelDriftCheck() {
        val unregisterNow: Boolean
        synchronized(diagnosticLock) {
            driftCheck.cancel()
            unregisterNow = !calibrator.isRunning
        }
        if (unregisterNow) motionSource.unregister()
        driftCheckResult = GyroDriftCheckResult.Idle
    }

    fun cancelDiagnostics() {
        val wasRunning: Boolean
        synchronized(diagnosticLock) {
            wasRunning = calibrator.isRunning || driftCheck.isRunning
            calibrator.cancel()
            driftCheck.cancel()
        }
        if (wasRunning) {
            motionSource.unregister()
        }
        if (calibrationResult is GyroCalibrationResult.Running) {
            calibrationResult = GyroCalibrationResult.Idle
        }
        if (driftCheckResult is GyroDriftCheckResult.Running) {
            driftCheckResult = GyroDriftCheckResult.Idle
        }
    }

    override fun close() {
        cancelDiagnostics()
        pipeline.outputSink = null
    }

    fun enterMotionCompanion() {
        val next = companionState.enterMotionCompanion(hasGyro = hasGyroSensor, hasTilt = hasTiltSensor)
        isMotionCompanionMode = true
        motionConfig = next
        pipeline.setCompanionMode(true)
        pipeline.setConfig(next)
    }

    fun exitMotionCompanion() {
        val next = companionState.exitMotionCompanion()
        isMotionCompanionMode = false
        motionConfig = next
        pipeline.setCompanionMode(false)
        pipeline.setConfig(next)
    }

    fun selectActiveLayout(layout: LayoutDocument) {
        val effective = companionState.selectActiveLayout(layout)
        activeLayout = companionState.activeLayout
        isMotionCompanionMode = companionState.isMotionCompanionMode
        motionConfig = effective
        pipeline.setCompanionMode(false)
        pipeline.setConfig(effective)
    }

    fun removeLayoutOverride(layoutId: String) {
        layoutMotionStore.removeOverride(layoutId)
    }

    private fun updateConfig(next: MotionConfig) {
        val applied = companionState.updateConfig(next)
        motionConfig = applied
        pipeline.setConfig(applied)
    }

    companion object {
        const val MIN_SENSITIVITY: Float = 0.25f
        const val MAX_SENSITIVITY: Float = 3.00f
        private const val UI_PROGRESS_INTERVAL_NS: Long = 100_000_000L
    }
}

internal fun companionDefaultMotionConfig(
    hasGyro: Boolean,
    hasTilt: Boolean,
): MotionConfig = when {
    hasGyro -> MotionConfig.OFF.copy(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.ALWAYS)
    hasTilt -> MotionConfig.OFF.copy(motionOutput = MotionOutput.STICK, tiltEnabled = true)
    else -> MotionConfig.OFF
}

/**
 * Holds active layout vs ephemeral Motion Companion motion configuration so entering,
 * switching modes in, or exiting Motion Companion never overwrites saved per-layout overrides.
 */
internal class CompanionMotionState(
    private val layoutMotionStore: LayoutMotionStore,
    initialLayout: LayoutDocument,
) {
    var activeLayout: LayoutDocument = initialLayout
        private set

    var isMotionCompanionMode: Boolean = false
        private set

    var motionConfig: MotionConfig
        private set

    init {
        layoutMotionStore.migrateLegacyIfNeeded()
        motionConfig = effectiveMotionConfigForLayout(
            layoutMotionStore.getEffective(initialLayout),
            initialLayout.orientation,
        )
    }

    fun enterMotionCompanion(hasGyro: Boolean, hasTilt: Boolean): MotionConfig {
        isMotionCompanionMode = true
        motionConfig = companionDefaultMotionConfig(hasGyro = hasGyro, hasTilt = hasTilt)
        return motionConfig
    }

    fun exitMotionCompanion(): MotionConfig {
        isMotionCompanionMode = false
        motionConfig = effectiveMotionConfigForLayout(
            layoutMotionStore.getEffective(activeLayout),
            activeLayout.orientation,
        )
        return motionConfig
    }

    fun selectActiveLayout(layout: LayoutDocument): MotionConfig {
        activeLayout = layout
        isMotionCompanionMode = false
        motionConfig = effectiveMotionConfigForLayout(
            layoutMotionStore.getEffective(layout),
            layout.orientation,
        )
        return motionConfig
    }

    fun updateConfig(next: MotionConfig): MotionConfig {
        motionConfig = next
        if (!isMotionCompanionMode) {
            layoutMotionStore.saveOverride(activeLayout.id, next)
        }
        return motionConfig
    }
}

internal fun effectiveMotionConfigForLayout(
    config: MotionConfig,
    orientation: LayoutOrientation,
): MotionConfig = if (orientation == LayoutOrientation.PORTRAIT && config.motionOutput == MotionOutput.DSU) {
    config.copy(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.OFF)
} else {
    config
}

internal fun motionConfigForOutputChange(
    current: MotionConfig,
    output: MotionOutput,
): MotionConfig {
    val nextGyroMode = if (output == MotionOutput.DSU && current.gyroMode == GyroMode.OFF) {
        GyroMode.ALWAYS
    } else {
        current.gyroMode
    }
    return current.copy(
        motionOutput = output,
        gyroMode = nextGyroMode,
    )
}
