package io.github.adyan5786.phantompad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.adyan5786.phantompad.core.layout.LayoutOrientation
import io.github.adyan5786.phantompad.core.motion.GyroBias
import io.github.adyan5786.phantompad.core.motion.GyroCalibrationResult
import io.github.adyan5786.phantompad.core.motion.GyroDriftCheckResult
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.motion.PhoneMotionCoordinator
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

enum class MotionUiMode {
    OFF,
    STICKS,
    NATIVE_DSU,
}

@Composable
fun MotionSettingsCard(
    motionConfig: MotionConfig,
    activeLayoutName: String = "",
    activeLayoutOrientation: LayoutOrientation = LayoutOrientation.LANDSCAPE,
    savedBias: GyroBias?,
    calibrationResult: GyroCalibrationResult,
    driftCheckResult: GyroDriftCheckResult,
    hasGyroSensor: Boolean,
    hasTiltSensor: Boolean,
    onMotionOff: (() -> Unit)? = null,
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
    var showResetConfirm by remember { mutableStateOf(false) }
    var sticksExpandedWhenIdle by remember(activeLayoutName) { mutableStateOf(false) }
    val derivedMode = motionUiModeFor(motionConfig, activeLayoutOrientation)
    val uiMode = if (derivedMode == MotionUiMode.OFF && sticksExpandedWhenIdle) {
        MotionUiMode.STICKS
    } else {
        derivedMode
    }
    val nativeDsuAllowed = isNativeDsuAllowed(activeLayoutOrientation)

    FlatCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Motion",
                style = MaterialTheme.typography.titleMedium,
                color = DesignColors.TextPrimary,
            )
            if (activeLayoutName.isNotBlank()) {
                Surface(
                    color = DesignColors.SurfaceRaised,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, DesignColors.Outline),
                ) {
                    Text(
                        text = activeLayoutName,
                        style = MaterialTheme.typography.labelSmall,
                        color = DesignColors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "Mode",
            style = MaterialTheme.typography.titleMedium,
            color = DesignColors.TextPrimary,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(MotionUiMode.OFF, MotionUiMode.STICKS, MotionUiMode.NATIVE_DSU).forEach { mode ->
                FilterChip(
                    selected = uiMode == mode,
                    onClick = {
                        when (mode) {
                            MotionUiMode.OFF -> {
                                sticksExpandedWhenIdle = false
                                if (onMotionOff != null) {
                                    onMotionOff()
                                } else {
                                    onGyroModeChange(GyroMode.OFF)
                                    onTiltEnabledChange(false)
                                }
                            }
                            MotionUiMode.STICKS -> {
                                sticksExpandedWhenIdle = true
                                onMotionOutputChange(MotionOutput.STICK)
                            }
                            MotionUiMode.NATIVE_DSU -> {
                                sticksExpandedWhenIdle = false
                                onMotionOutputChange(MotionOutput.DSU)
                            }
                        }
                    },
                    enabled = enabled && (mode != MotionUiMode.NATIVE_DSU || (hasGyroSensor && nativeDsuAllowed)),
                    colors = chipsColors,
                    modifier = Modifier
                        .weight(if (mode == MotionUiMode.NATIVE_DSU) 1.35f else 1f)
                        .fillMaxHeight()
                        .defaultMinSize(minHeight = 48.dp),
                    label = {
                        Text(
                            text = motionUiModeLabel(mode),
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))

        if (!nativeDsuAllowed) {
            Text(
                text = PORTRAIT_DSU_NOTE,
                style = MaterialTheme.typography.bodySmall,
                color = DesignColors.TextSecondary,
            )
            Spacer(modifier = Modifier.height(6.dp))
        }

        if (uiMode == MotionUiMode.OFF) {
            Text(
                text = "Motion sensors are off for this layout.",
                style = MaterialTheme.typography.bodySmall,
                color = DesignColors.TextSecondary,
            )
        } else {
            val activeOutput = if (uiMode == MotionUiMode.NATIVE_DSU) MotionOutput.DSU else MotionOutput.STICK
            Text(
                text = motionOutputDescription(activeOutput),
                style = MaterialTheme.typography.bodySmall,
                color = DesignColors.TextSecondary,
            )
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = gyroSectionTitle(activeOutput),
                style = MaterialTheme.typography.titleMedium,
                color = DesignColors.TextPrimary,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val modes = gyroModesFor(activeOutput)
                if (activeOutput == MotionOutput.DSU) {
                    modes.forEach { mode ->
                        FilterChip(
                            selected = motionConfig.gyroMode == mode,
                            onClick = { onGyroModeChange(mode) },
                            enabled = enabled && hasGyroSensor,
                            colors = chipsColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            label = {
                                Text(
                                    text = gyroModeLabel(mode, activeOutput),
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            },
                        )
                    }
                } else {
                    modes.chunked(2).forEach { rowModes ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowModes.forEach { mode ->
                                FilterChip(
                                    selected = motionConfig.gyroMode == mode,
                                    onClick = { onGyroModeChange(mode) },
                                    enabled = enabled && (mode == GyroMode.OFF || hasGyroSensor),
                                    colors = chipsColors,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .defaultMinSize(minHeight = 48.dp),
                                    label = {
                                        Text(
                                            text = gyroModeLabel(mode, activeOutput),
                                            textAlign = TextAlign.Center,
                                            maxLines = 2,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (!hasGyroSensor) {
                Text(
                    text = "Gyroscope not available on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = DesignColors.TextMuted,
                )
            }

            if (showStickMotionControls(activeOutput)) {
            if (showGyroSensitivitySlider(motionConfig)) {
                Spacer(modifier = Modifier.height(12.dp))
                val sensPct = (motionConfig.sensitivityX * 100f).roundToInt()
                Text(
                    text = "Gyro sensitivity: $sensPct%",
                    style = MaterialTheme.typography.titleMedium,
                    color = DesignColors.TextPrimary,
                )
                Spacer(modifier = Modifier.height(4.dp))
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
            }

            Spacer(modifier = Modifier.height(12.dp))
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
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Tilt range: ${motionConfig.tiltRangeDegrees.roundToInt()}°",
                    style = MaterialTheme.typography.titleMedium,
                    color = DesignColors.TextPrimary,
                )
                Spacer(modifier = Modifier.height(4.dp))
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

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Calibration",
            style = MaterialTheme.typography.titleMedium,
            color = DesignColors.TextPrimary,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = formatCalibrationStatus(savedBias),
            style = MaterialTheme.typography.bodySmall,
            color = if (savedBias != null) DesignColors.TextSecondary else DesignColors.TextMuted,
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
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(
                    onClick = if (isCalibrating) onCancelCalibration else onStartCalibration,
                    enabled = enabled && hasGyroSensor && !isCheckingDrift,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DesignColors.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(
                        text = if (isCalibrating) "Cancel calibration" else "Calibrate gyro",
                        textAlign = TextAlign.Center,
                    )
                }
                Text(
                    text = "Lay the phone flat and still for 3 seconds.",
                    style = MaterialTheme.typography.bodySmall,
                    color = DesignColors.TextMuted,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(
                    onClick = if (isCheckingDrift) onCancelDriftCheck else onStartDriftCheck,
                    enabled = enabled && hasGyroSensor && !isCalibrating,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DesignColors.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(
                        text = if (isCheckingDrift) "Cancel drift check" else "Drift check",
                        textAlign = TextAlign.Center,
                    )
                }
                Text(
                    text = "Keep it still for 60 seconds.",
                    style = MaterialTheme.typography.bodySmall,
                    color = DesignColors.TextMuted,
                )
            }

            if (showStickMotionControls(motionConfig.motionOutput)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = onRecenterMotion,
                        enabled = enabled,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, DesignColors.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(
                            text = "Recenter",
                            textAlign = TextAlign.Center,
                        )
                    }
                    Text(
                        text = "Use the current angle as neutral for tilt steering.",
                        style = MaterialTheme.typography.bodySmall,
                        color = DesignColors.TextMuted,
                    )
                }
            }

            if (savedBias != null && !isCalibrating && !isCheckingDrift) {
                OutlinedButton(
                    onClick = { showResetConfirm = true },
                    enabled = enabled,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DesignColors.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.ErrorText),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(
                        text = "Reset calibration",
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            containerColor = DesignColors.Surface,
            title = { Text("Reset calibration?") },
            text = {
                Text(
                    text = "This clears the saved gyro calibration for this device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DesignColors.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetConfirm = false
                        onClearCalibration()
                    },
                ) {
                    Text("Reset", color = DesignColors.ErrorText)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("Cancel", color = DesignColors.TextPrimary)
                }
            },
        )
    }
}

internal fun formatCalibrationStatus(
    savedBias: GyroBias?,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.US,
): String {
    if (savedBias == null) {
        return "Not calibrated: lay the phone still and tap Calibrate gyro"
    }
    if (savedBias.calibratedAtMs <= 0L) {
        return "Calibrated"
    }
    val dateStr = Instant.ofEpochMilli(savedBias.calibratedAtMs)
        .atZone(zoneId)
        .toLocalDate()
        .format(DateTimeFormatter.ofPattern("MMM d, yyyy", locale))
    return "Calibrated on $dateStr"
}

internal fun formatRawGyroBias(savedBias: GyroBias?): String =
    if (savedBias != null) {
        String.format(
            Locale.US,
            "Gyro bias: %.4f, %.4f, %.4f rad/s",
            savedBias.bx,
            savedBias.by,
            savedBias.bz,
        )
    } else {
        "Gyro bias: none"
    }

internal fun showStickMotionControls(motionOutput: MotionOutput): Boolean =
    motionOutput == MotionOutput.STICK

internal fun showGyroSensitivitySlider(motionConfig: MotionConfig): Boolean =
    showStickMotionControls(motionConfig.motionOutput) && motionConfig.gyroMode != GyroMode.OFF

internal fun motionOutputLabel(motionOutput: MotionOutput): String = when (motionOutput) {
    MotionOutput.STICK -> "Controller sticks"
    MotionOutput.DSU -> "Native motion (DSU / PS4)"
}

internal fun motionOutputDescription(motionOutput: MotionOutput): String = when (motionOutput) {
    MotionOutput.STICK -> "The phone's motion moves the right stick. Works in every game."
    MotionOutput.DSU -> "Sends real gyro to PC games (DualShock 4 mode) or emulators (DSU). Hold the phone with the USB port on the right."
}

internal fun gyroSectionTitle(motionOutput: MotionOutput): String = when (motionOutput) {
    MotionOutput.STICK -> "Gyro aim"
    MotionOutput.DSU -> "Motion streaming"
}

internal const val PORTRAIT_DSU_NOTE: String =
    "Native motion (DSU / PS4) requires a landscape layout. Portrait motion is planned for v1.5.0."

internal fun isNativeDsuAllowed(orientation: LayoutOrientation): Boolean =
    orientation != LayoutOrientation.PORTRAIT

internal fun motionUiModeFor(
    motionConfig: MotionConfig,
    activeLayoutOrientation: LayoutOrientation = LayoutOrientation.LANDSCAPE,
): MotionUiMode = when {
    motionConfig.motionOutput == MotionOutput.DSU && !isNativeDsuAllowed(activeLayoutOrientation) ->
        if (motionConfig.tiltEnabled) MotionUiMode.STICKS else MotionUiMode.OFF
    motionConfig.motionOutput == MotionOutput.DSU && motionConfig.gyroMode != GyroMode.OFF ->
        MotionUiMode.NATIVE_DSU
    motionConfig.gyroMode == GyroMode.OFF && !motionConfig.tiltEnabled ->
        MotionUiMode.OFF
    else ->
        MotionUiMode.STICKS
}

internal fun motionUiModeLabel(mode: MotionUiMode): String = when (mode) {
    MotionUiMode.OFF -> "Off"
    MotionUiMode.STICKS -> "Sticks"
    MotionUiMode.NATIVE_DSU -> "Native (DSU / PS4)"
}

internal fun gyroModesFor(motionOutput: MotionOutput): List<GyroMode> = when (motionOutput) {
    MotionOutput.STICK -> listOf(GyroMode.OFF, GyroMode.ALWAYS, GyroMode.TOGGLE, GyroMode.HOLD)
    MotionOutput.DSU -> listOf(GyroMode.ALWAYS, GyroMode.TOGGLE, GyroMode.HOLD)
}

internal fun gyroModeLabel(mode: GyroMode, @Suppress("UNUSED_PARAMETER") motionOutput: MotionOutput): String =
    when (mode) {
        GyroMode.OFF -> "Off"
        GyroMode.TOGGLE -> "Toggle with GYRO button"
        GyroMode.HOLD -> "Hold GYRO button"
        GyroMode.ALWAYS -> "Always"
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
