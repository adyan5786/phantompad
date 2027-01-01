package io.github.adyan5786.phantompad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.adyan5786.phantompad.BuildConfig
import io.github.adyan5786.phantompad.core.layout.LayoutOrientation
import io.github.adyan5786.phantompad.core.motion.GyroBias
import io.github.adyan5786.phantompad.core.motion.GyroCalibrationResult
import io.github.adyan5786.phantompad.core.motion.GyroDriftCheckResult
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import io.github.adyan5786.phantompad.ui.theme.GeistMonoFamily
import kotlin.math.roundToInt

@Composable
fun SettingsTab(
    pressHapticsStrength: Int,
    onPressHapticsStrengthChange: (Int) -> Unit,
    rumbleStrength: Int = 70,
    onRumbleStrengthChange: (Int) -> Unit = {},
    refreshRateCapHz: Int,
    onRefreshRateCapChange: (Int) -> Unit,
    oledBurnInProtection: Boolean = true,
    onOledBurnInProtectionChange: (Boolean) -> Unit = {},
    autoDimTimeout: AutoDimTimeout = AutoDimTimeout.OFF,
    onAutoDimTimeoutChange: (AutoDimTimeout) -> Unit = {},
    motionConfig: MotionConfig = MotionConfig.OFF,
    activeLayoutName: String = "",
    activeLayoutOrientation: LayoutOrientation = LayoutOrientation.LANDSCAPE,
    savedBias: GyroBias? = null,
    calibrationResult: GyroCalibrationResult = GyroCalibrationResult.Idle,
    driftCheckResult: GyroDriftCheckResult = GyroDriftCheckResult.Idle,
    hasGyroSensor: Boolean = false,
    hasTiltSensor: Boolean = false,
    onMotionOff: () -> Unit = {},
    onMotionOutputChange: (MotionOutput) -> Unit = {},
    onGyroModeChange: (GyroMode) -> Unit = {},
    onSensitivityChange: (Float) -> Unit = {},
    onTiltEnabledChange: (Boolean) -> Unit = {},
    onTiltRangeChange: (Float) -> Unit = {},
    onRecenterMotion: () -> Unit = {},
    onStartCalibration: () -> Unit = {},
    onCancelCalibration: () -> Unit = {},
    onClearCalibration: () -> Unit = {},
    onStartDriftCheck: () -> Unit = {},
    onCancelDriftCheck: () -> Unit = {},
    pairedHosts: List<PairedHostRecord>,
    activeEndpoint: String = "",
    selectedHostId: String? = null,
    onSelectHost: (PairedHostRecord) -> Unit = {},
    onForgetHost: (String) -> Unit,
    devOptionsUnlocked: Boolean,
    onUnlockDevOptions: () -> Unit,
    onHideDevOptions: () -> Unit = {},
    showHitboxes: Boolean,
    onShowHitboxesChanged: (Boolean) -> Unit,
    showDevLinkOption: Boolean,
    devLinkSelected: Boolean,
    onDevLinkToggled: (Boolean) -> Unit,
    trafficClassEf: Boolean,
    onTrafficClassToggled: (Boolean) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    var unlockState by remember(devOptionsUnlocked) {
        mutableStateOf(DeveloperUnlockState(unlocked = devOptionsUnlocked))
    }
    var forgetConfirmation by remember { mutableStateOf(ForgetPcConfirmation()) }
    val activeHosts = pairedHosts.filter { !it.revoked }
    val activeHostId = remember(pairedHosts, activeEndpoint, selectedHostId) {
        resolvePrimaryPc(pairedHosts, activeEndpoint, selectedHostId).hostId
    }

    Column(
        modifier = modifier.fillMaxSize(),
    ) {
        TabTopHeader(title = "Settings")
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {

        FlatCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (pressHapticsStrength <= 0) "Press haptics: Off" else "Press haptics: $pressHapticsStrength%",
                    style = MaterialTheme.typography.titleMedium,
                    color = DesignColors.TextPrimary,
                )
                FilterChip(
                    selected = pressHapticsStrength <= 0,
                    onClick = { onPressHapticsStrengthChange(if (pressHapticsStrength <= 0) 50 else 0) },
                    enabled = enabled,
                    colors = chipColors(),
                    label = { Text("Off") },
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Slider(
                value = pressHapticsStrength.coerceIn(0, 100).toFloat(),
                onValueChange = { onPressHapticsStrengthChange(it.roundToInt().coerceIn(0, 100)) },
                valueRange = 0f..100f,
                enabled = enabled,
                colors = SliderDefaults.colors(
                    thumbColor = DesignColors.Accent,
                    activeTrackColor = DesignColors.Accent,
                    inactiveTrackColor = DesignColors.Outline,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (rumbleStrength <= 0) "Rumble strength: Off" else "Rumble strength: $rumbleStrength%",
                    style = MaterialTheme.typography.titleMedium,
                    color = DesignColors.TextPrimary,
                )
                FilterChip(
                    selected = rumbleStrength <= 0,
                    onClick = { onRumbleStrengthChange(if (rumbleStrength <= 0) 70 else 0) },
                    enabled = enabled,
                    colors = chipColors(),
                    label = { Text("Off") },
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Slider(
                value = rumbleStrength.coerceIn(0, 100).toFloat(),
                onValueChange = {
                    val rounded = it.roundToInt()
                    onRumbleStrengthChange(if (rounded < 5) 0 else rounded.coerceIn(10, 100))
                },
                valueRange = 0f..100f,
                enabled = enabled,
                colors = SliderDefaults.colors(
                    thumbColor = DesignColors.Accent,
                    activeTrackColor = DesignColors.Accent,
                    inactiveTrackColor = DesignColors.Outline,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        MotionSettingsCard(
            motionConfig = motionConfig,
            activeLayoutName = activeLayoutName,
            activeLayoutOrientation = activeLayoutOrientation,
            savedBias = savedBias,
            calibrationResult = calibrationResult,
            driftCheckResult = driftCheckResult,
            hasGyroSensor = hasGyroSensor,
            hasTiltSensor = hasTiltSensor,
            onMotionOff = onMotionOff,
            onMotionOutputChange = onMotionOutputChange,
            onGyroModeChange = onGyroModeChange,
            onSensitivityChange = onSensitivityChange,
            onTiltEnabledChange = onTiltEnabledChange,
            onTiltRangeChange = onTiltRangeChange,
            onRecenterMotion = onRecenterMotion,
            onStartCalibration = onStartCalibration,
            onCancelCalibration = onCancelCalibration,
            onClearCalibration = onClearCalibration,
            onStartDriftCheck = onStartDriftCheck,
            onCancelDriftCheck = onCancelDriftCheck,
            enabled = enabled,
        )

        FlatCard {
            Text(
                text = "Display",
                style = MaterialTheme.typography.titleMedium,
                color = DesignColors.TextPrimary,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Refresh rate",
                    style = MaterialTheme.typography.bodyLarge,
                    color = DesignColors.TextPrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = refreshRateCapHz == 60,
                        onClick = { onRefreshRateCapChange(60) },
                        enabled = enabled,
                        colors = chipColors(),
                        label = { Text("60 Hz") },
                    )
                    FilterChip(
                        selected = refreshRateCapHz == 0,
                        onClick = { onRefreshRateCapChange(0) },
                        enabled = enabled,
                        colors = chipColors(),
                        label = { Text("Native") },
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "60 Hz saves battery and heat. Native uses your screen's full refresh rate (e.g. 90/120 Hz) for smoother visuals.",
                style = MaterialTheme.typography.bodySmall,
                color = DesignColors.TextMuted,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "OLED burn-in protection",
                    style = MaterialTheme.typography.bodyLarge,
                    color = DesignColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !oledBurnInProtection,
                        onClick = { onOledBurnInProtectionChange(false) },
                        enabled = enabled,
                        colors = chipColors(),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        label = { Text("Off") },
                    )
                    FilterChip(
                        selected = oledBurnInProtection,
                        onClick = { onOledBurnInProtectionChange(true) },
                        enabled = enabled,
                        colors = chipColors(),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        label = { Text("On") },
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Subtly shifts controller edges by ±2 dp every minute during play.",
                style = MaterialTheme.typography.bodySmall,
                color = DesignColors.TextMuted,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Auto-dim screen when idle",
                style = MaterialTheme.typography.bodyLarge,
                color = DesignColors.TextPrimary,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AutoDimTimeout.entries.forEach { option ->
                    val selected = autoDimTimeout == option
                    val shape = RoundedCornerShape(8.dp)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(shape)
                            .background(
                                color = if (selected) DesignColors.Accent else DesignColors.SurfaceRaised,
                                shape = shape,
                            )
                            .then(
                                if (selected) {
                                    Modifier
                                } else {
                                    Modifier.border(
                                        width = 1.dp,
                                        color = DesignColors.Outline,
                                        shape = shape,
                                    )
                                },
                            )
                            .selectable(
                                selected = selected,
                                enabled = enabled,
                                role = Role.Tab,
                                onClick = { onAutoDimTimeoutChange(option) },
                            )
                            .padding(horizontal = 6.dp),
                    ) {
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) DesignColors.OnAccent else DesignColors.TextPrimary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Dims the screen while keeping the link active. Touch anywhere to wake.",
                style = MaterialTheme.typography.bodySmall,
                color = DesignColors.TextMuted,
            )
        }

        FlatCard {
            Text(
                text = "Paired PCs",
                style = MaterialTheme.typography.titleMedium,
                color = DesignColors.TextPrimary,
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (activeHosts.isEmpty()) {
                Text(
                    text = "No paired PCs yet. Go to Connect and tap Pair a new PC.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DesignColors.TextSecondary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    activeHosts.forEach { host ->
                        val isActive = host.hostId == activeHostId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable(enabled = enabled) { onSelectHost(host) },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = host.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = DesignColors.TextPrimary,
                                    )
                                    if (isActive) {
                                        Box(
                                            modifier = Modifier
                                                .background(DesignColors.SurfaceRaised, RoundedCornerShape(6.dp))
                                                .border(
                                                    1.dp,
                                                    DesignColors.Success.copy(alpha = 0.45f),
                                                    RoundedCornerShape(6.dp),
                                                )
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                text = "Active",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = DesignColors.Success,
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = formatHostConnectionInfo(host, activeEndpoint),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = GeistMonoFamily),
                                    color = DesignColors.TextSecondary,
                                )
                            }
                            OutlinedButton(
                                onClick = { forgetConfirmation = forgetConfirmation.requestForget(host) },
                                enabled = enabled,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, DesignColors.Outline),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.ErrorText),
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text("Forget")
                            }
                        }
                    }
                }
            }
        }

        if (unlockState.unlocked) {
            FlatCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Developer options",
                        style = MaterialTheme.typography.titleMedium,
                        color = DesignColors.TextPrimary,
                    )
                    TextButton(
                        onClick = {
                            unlockState = unlockState.lock()
                            onHideDevOptions()
                        },
                    ) {
                        Text("Hide", color = DesignColors.TextSecondary)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = showHitboxes,
                        onClick = { onShowHitboxesChanged(!showHitboxes) },
                        enabled = enabled,
                        colors = chipColors(),
                        label = { Text("Show hitboxes") },
                    )
                    FilterChip(
                        selected = trafficClassEf,
                        onClick = { onTrafficClassToggled(!trafficClassEf) },
                        enabled = enabled,
                        colors = chipColors(),
                        label = { Text(if (trafficClassEf) "Traffic: EF" else "Traffic: Off") },
                    )
                }
                if (showDevLinkOption) {
                    Spacer(modifier = Modifier.height(6.dp))
                    FilterChip(
                        selected = devLinkSelected,
                        onClick = { onDevLinkToggled(!devLinkSelected) },
                        enabled = enabled,
                        colors = chipColors(),
                        label = { Text("Dev Link (insecure)") },
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = formatRawGyroBias(savedBias),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = GeistMonoFamily),
                    color = DesignColors.TextSecondary,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    val next = unlockState.onVersionTap()
                    unlockState = next
                    if (next.unlocked && !devOptionsUnlocked) {
                        onUnlockDevOptions()
                    }
                }
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "PhantomPad ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = GeistMonoFamily),
                color = DesignColors.TextMuted,
            )
            Text(
                text = "Protocol v${ProtocolConstants.VERSION_1}",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = GeistMonoFamily),
                color = DesignColors.TextMuted,
            )
            unlockState.hintText()?.let { hint ->
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = DesignColors.TextSecondary,
                )
            }
        }
        }
    }

    forgetConfirmation.pendingHost?.let { pending ->
        AlertDialog(
            onDismissRequest = { forgetConfirmation = forgetConfirmation.dismiss() },
            containerColor = DesignColors.Surface,
            title = { Text("Forget ${pending.name}?") },
            text = {
                Text(
                    text = "You will need to pair this PC again before reconnecting.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DesignColors.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val (nextState, hostId) = forgetConfirmation.confirm()
                        forgetConfirmation = nextState
                        if (hostId != null) onForgetHost(hostId)
                    },
                ) {
                    Text("Forget", color = DesignColors.ErrorText)
                }
            },
            dismissButton = {
                TextButton(onClick = { forgetConfirmation = forgetConfirmation.dismiss() }) {
                    Text("Cancel", color = DesignColors.TextPrimary)
                }
            },
        )
    }
}

@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = DesignColors.Accent,
    selectedLabelColor = DesignColors.OnAccent,
    containerColor = DesignColors.SurfaceRaised,
    labelColor = DesignColors.TextPrimary,
)
