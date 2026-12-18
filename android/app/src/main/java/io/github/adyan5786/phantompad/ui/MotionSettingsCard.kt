package io.github.adyan5786.phantompad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.adyan5786.phantompad.core.motion.GyroBias
import io.github.adyan5786.phantompad.core.motion.GyroCalibrationResult
import io.github.adyan5786.phantompad.core.motion.GyroDriftCheckResult
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.motion.PhoneMotionCoordinator
import io.github.adyan5786.phantompad.ui.theme.GeistMonoFamily
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MotionSettingsCard(
    motionConfig: MotionConfig,
    savedBias: GyroBias?,
    calibrationResult: GyroCalibrationResult,
    driftCheckResult: GyroDriftCheckResult,
    hasGyroSensor: Boolean,
    hasTiltSensor: Boolean,
    onMotionOutputChange: (MotionOutput) -> Unit,
    onGyroModeChange: (GyroMode) -> Unit,
    onSensitivityChange: (Float) -> Unit,
    onTiltEnabledChange: (Boolean) -> Unit,
    onTiltRangeChange: (Float) -> Unit,
    onRecenterMotion: () -> Unit,
    onStartCalibration: () -> Unit,
    onCancelCalibration: () -> Unit,
    onClearCalibration: () -> Unit,
    onStartDriftCheck: () -> Unit,
    onCancelDriftCheck: () -> Unit,
    enabled: Boolean,
) {
    val chipsColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = DesignColors.Accent,
        selectedLabelColor = DesignColors.OnAccent,
        containerColor = DesignColors.SurfaceRaised,
        labelColor = DesignColors.TextPrimary,
    )
    val sliderColors = SliderDefaults.colors(
        thumbColor = DesignColors.Accent,
        activeTrackColor = DesignColors.Accent,
        inactiveTrackColor = DesignColors.Outline,
    )
    val isCalibrating = calibrationResult is GyroCalibrationResult.Running
    val isCheckingDrift = driftCheckResult is GyroDriftCheckResult.Running

    FlatCard {
        Text(
            text = "Motion",
            style = MaterialTheme.typography.titleMedium,
            color = DesignColors.TextPrimary,
        )
        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Send motion to",
            style = MaterialTheme.typography.bodyMedium,
            color = DesignColors.TextSecondary,
        )
        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilterChip(
                selected = motionConfig.motionOutput == MotionOutput.STICK,
                onClick = { onMotionOutputChange(MotionOutput.STICK) },
                enabled = enabled,
                colors = chipsColors,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                label = { Text("Controller sticks") },
            )
            FilterChip(
                selected = motionConfig.motionOutput == MotionOutput.DSU,
                onClick = { onMotionOutputChange(MotionOutput.DSU) },
                enabled = enabled && hasGyroSensor,
                colors = chipsColors,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                label = { Text("Emulators (DSU)") },
            )
        }
        if (motionConfig.motionOutput == MotionOutput.DSU) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Hold the phone with the USB port on the right.",
                style = MaterialTheme.typography.bodySmall,
                color = DesignColors.TextMuted,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = gyroSectionTitle(motionConfig.motionOutput),
            style = MaterialTheme.typography.bodyMedium,
            color = DesignColors.TextSecondary,
        )
        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            gyroModesFor(motionConfig.motionOutput).forEach { mode ->
                FilterChip(
                    selected = motionConfig.gyroMode == mode,
                    onClick = { onGyroModeChange(mode) },
                    enabled = enabled && (mode == GyroMode.OFF || hasGyroSensor),
                    colors = chipsColors,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    label = { Text(gyroModeLabel(mode, motionConfig.motionOutput)) },
                )
            }
        }
        if (!hasGyroSensor) {
            Text(
                text = "Gyroscope not available on this device.",
                style = MaterialTheme.typography.bodySmall,
                color = DesignColors.TextMuted,
            )
        }

        if (showStickMotionControls(motionConfig.motionOutput)) {
            Spacer(modifier = Modifier.height(8.dp))
            val sensPct = (motionConfig.sensitivityX * 100f).roundToInt()
            Text(
                text = "Gyro sensitivity: $sensPct%",
                style = MaterialTheme.typography.titleMedium,
                color = DesignColors.TextPrimary,
            )
            Slider(
                value = motionConfig.sensitivityX.coerceIn(
                    PhoneMotionCoordinator.MIN_SENSITIVITY,
                    PhoneMotionCoordinator.MAX_SENSITIVITY,
                ),
                onValueChange = { raw ->
                    val snapped = (raw * 20f).roundToInt() / 20f
                    onSensitivityChange(snapped)
                },
                valueRange = PhoneMotionCoordinator.MIN_SENSITIVITY..PhoneMotionCoordinator.MAX_SENSITIVITY,
                enabled = enabled && hasGyroSensor,
                colors = sliderColors,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Tilt steering",
                    style = MaterialTheme.typography.titleMedium,
                    color = DesignColors.TextPrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !motionConfig.tiltEnabled,
                        onClick = { onTiltEnabledChange(false) },
                        enabled = enabled,
                        colors = chipsColors,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        label = { Text("Off") },
                    )
                    FilterChip(
                        selected = motionConfig.tiltEnabled,
                        onClick = { onTiltEnabledChange(true) },
                        enabled = enabled && hasTiltSensor,
                        colors = chipsColors,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        label = { Text("On") },
                    )
                }
            }
            if (!hasTiltSensor) {
                Text(
                    text = "Tilt sensor not available on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = DesignColors.TextMuted,
                )
            }
            if (motionConfig.tiltEnabled) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Tilt range: ${motionConfig.tiltRangeDegrees.roundToInt()}°",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DesignColors.TextPrimary,
                )
                Slider(
                    value = motionConfig.tiltRangeDegrees.coerceIn(
                        MotionConfig.MIN_TILT_RANGE_DEGREES,
                        MotionConfig.MAX_TILT_RANGE_DEGREES,
                    ),
                    onValueChange = { onTiltRangeChange(it.roundToInt().toFloat()) },
                    valueRange = MotionConfig.MIN_TILT_RANGE_DEGREES..MotionConfig.MAX_TILT_RANGE_DEGREES,
                    enabled = enabled && hasTiltSensor,
                    colors = sliderColors,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Calibration",
            style = MaterialTheme.typography.titleMedium,
            color = DesignColors.TextPrimary,
        )
        Spacer(modifier = Modifier.height(4.dp))
        val biasText = if (savedBias != null) {
            String.format(
                Locale.US,
                "Saved bias: %.4f, %.4f, %.4f rad/s",
                savedBias.bx,
                savedBias.by,
                savedBias.bz,
            )
        } else {
            "No gyro bias saved for this device."
        }
        Text(
            text = biasText,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = GeistMonoFamily),
            color = DesignColors.TextSecondary,
        )

        calibrationStatusLine(calibrationResult)?.let { (msg, color) ->
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = color,
            )
        }
        if (calibrationResult is GyroCalibrationResult.Running) {
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { calibrationResult.progress },
                color = DesignColors.Accent,
                trackColor = DesignColors.Outline,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        driftStatusLine(driftCheckResult)?.let { (msg, color) ->
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = color,
            )
        }
        if (driftCheckResult is GyroDriftCheckResult.Running) {
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { driftCheckResult.progress },
                color = DesignColors.Accent,
                trackColor = DesignColors.Outline,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = if (isCalibrating) onCancelCalibration else onStartCalibration,
                enabled = enabled && hasGyroSensor && !isCheckingDrift,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, DesignColors.Outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(if (isCalibrating) "Cancel calibration" else "Calibrate gyro")
            }

            OutlinedButton(
                onClick = if (isCheckingDrift) onCancelDriftCheck else onStartDriftCheck,
                enabled = enabled && hasGyroSensor && !isCalibrating,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, DesignColors.Outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(if (isCheckingDrift) "Cancel drift check" else "Drift check")
            }

            OutlinedButton(
                onClick = onRecenterMotion,
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, DesignColors.Outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text("Recenter")
            }

            if (savedBias != null && !isCalibrating && !isCheckingDrift) {
                OutlinedButton(
                    onClick = onClearCalibration,
                    enabled = enabled,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DesignColors.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.ErrorText),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Clear bias")
                }
            }
        }
    }
}

internal fun showStickMotionControls(motionOutput: MotionOutput): Boolean =
    motionOutput == MotionOutput.STICK

internal fun gyroSectionTitle(motionOutput: MotionOutput): String = when (motionOutput) {
    MotionOutput.STICK -> "Gyro aim"
    MotionOutput.DSU -> "Motion streaming"
}

internal fun gyroModesFor(motionOutput: MotionOutput): List<GyroMode> = when (motionOutput) {
    MotionOutput.STICK -> GyroMode.entries
    MotionOutput.DSU -> listOf(GyroMode.OFF, GyroMode.ALWAYS, GyroMode.TOGGLE, GyroMode.HOLD)
}

internal fun gyroModeLabel(mode: GyroMode, motionOutput: MotionOutput): String = when (motionOutput) {
    MotionOutput.STICK -> when (mode) {
        GyroMode.OFF -> "Off"
        GyroMode.TOGGLE -> "Toggle"
        GyroMode.HOLD -> "Hold"
        GyroMode.ALWAYS -> "Always"
    }
    MotionOutput.DSU -> when (mode) {
        GyroMode.OFF -> "Off"
        GyroMode.ALWAYS -> "Always"
        GyroMode.TOGGLE -> "Toggle with GYRO"
        GyroMode.HOLD -> "Hold GYRO"
    }
}

private fun calibrationStatusLine(result: GyroCalibrationResult): Pair<String, androidx.compose.ui.graphics.Color>? =
    when (result) {
        GyroCalibrationResult.Idle -> null
        is GyroCalibrationResult.Running -> {
            val sec = result.elapsedNs / 1_000_000_000f
            String.format(Locale.US, "Hold phone still... %.1f / 3.0 s", sec) to DesignColors.TextSecondary
        }
        is GyroCalibrationResult.Accepted ->
            "Calibration saved (${result.sampleCount} samples)." to DesignColors.Success
        is GyroCalibrationResult.Rejected -> {
            val reason = when (result.reason) {
                GyroCalibrationResult.RejectionReason.MOVEMENT_DETECTED ->
                    "Movement detected. Place phone flat and try again."
                GyroCalibrationResult.RejectionReason.EXCESSIVE_RATE ->
                    "Phone was moving too fast. Hold still and retry."
                GyroCalibrationResult.RejectionReason.NON_FINITE_SAMPLE ->
                    "Invalid sensor reading during calibration."
                GyroCalibrationResult.RejectionReason.INSUFFICIENT_SAMPLES ->
                    "Not enough gyro samples collected."
            }
            reason to DesignColors.ErrorText
        }
    }

private fun driftStatusLine(result: GyroDriftCheckResult): Pair<String, androidx.compose.ui.graphics.Color>? =
    when (result) {
        GyroDriftCheckResult.Idle -> null
        is GyroDriftCheckResult.Running -> {
            val sec = result.elapsedNs / 1_000_000_000f
            String.format(
                Locale.US,
                "Checking drift... %.0f / 60 s (max %.3f)",
                sec,
                result.maxObservedStickNorm,
            ) to DesignColors.TextSecondary
        }
        is GyroDriftCheckResult.Passed ->
            String.format(
                Locale.US,
                "Drift check passed (max %.4f, %d samples).",
                result.maxStickNorm,
                result.sampleCount,
            ) to DesignColors.Success
        is GyroDriftCheckResult.Failed -> {
            val msg = when (result.reason) {
                GyroDriftCheckResult.FailureReason.DRIFT_EXCEEDED ->
                    String.format(Locale.US, "Drift too high (%.4f). Recalibrate gyro.", result.maxStickNorm)
                GyroDriftCheckResult.FailureReason.MOVEMENT_DETECTED ->
                    "Movement detected. Keep phone still for 60 s."
                GyroDriftCheckResult.FailureReason.NON_FINITE_SAMPLE ->
                    "Invalid sensor sample during drift check."
                GyroDriftCheckResult.FailureReason.INSUFFICIENT_SAMPLES ->
                    "Not enough gyro samples for drift check."
            }
            msg to DesignColors.ErrorText
        }
    }
