package io.github.adyan5786.phantompad.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutOrientation
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.session.PhoneSessionState

enum class AutoDimTimeout(val seconds: Int, val label: String) {
    OFF(0, "Off"),
    SEC_30(30, "30 s"),
    SEC_60(60, "60 s"),
    MIN_2(120, "2 min"),
    ;

    val timeoutNs: Long get() = seconds * 1_000_000_000L

    companion object {
        fun fromSeconds(seconds: Int): AutoDimTimeout =
            entries.firstOrNull { it.seconds == seconds } ?: OFF
    }
}

sealed interface PlayBackAction {
    data object CloseDrawer : PlayBackAction
    data object WakeDim : PlayBackAction
    data object ShowHint : PlayBackAction
}

internal const val DIM_SCREEN_BRIGHTNESS: Float = 0.05f
internal const val BRIGHTNESS_OVERRIDE_NONE_VALUE: Float = -1f
internal const val DRAWER_FADE_MS: Int = 150
internal const val PREF_OLED_BURN_IN_PROTECTION: String = "oled_burn_in_protection"
internal const val PREF_AUTO_DIM_TIMEOUT_SEC: String = "auto_dim_timeout_sec"

internal fun targetScreenBrightness(isDimmed: Boolean): Float =
    if (isDimmed) DIM_SCREEN_BRIGHTNESS else BRIGHTNESS_OVERRIDE_NONE_VALUE

internal fun effectiveAutoDimTimeout(
    userTimeout: AutoDimTimeout,
    userExplicitlySet: Boolean,
    isMotionCompanion: Boolean,
): AutoDimTimeout = if (isMotionCompanion && userTimeout == AutoDimTimeout.OFF) {
    AutoDimTimeout.SEC_30
} else {
    userTimeout
}

class ScreenDimController(
    private val applyBrightness: (Float) -> Unit,
) {
    var isDimmed: Boolean = false
        private set

    fun setDimmed(dimmed: Boolean) {
        if (isDimmed != dimmed) {
            isDimmed = dimmed
        }
        applyBrightness(targetScreenBrightness(isDimmed))
    }

    fun wake() {
        if (isDimmed) {
            isDimmed = false
            applyBrightness(BRIGHTNESS_OVERRIDE_NONE_VALUE)
        }
    }

    fun restoreSystemBrightness() {
        isDimmed = false
        applyBrightness(BRIGHTNESS_OVERRIDE_NONE_VALUE)
    }

    fun onPauseOrStop() = restoreSystemBrightness()

    fun onDisconnect() = restoreSystemBrightness()

    fun onDispose() = restoreSystemBrightness()
}

data class PlayScreenOverlayState(
    val drawerOpen: Boolean = false,
    val isDimmed: Boolean = false,
    val lastActivityNs: Long = 0L,
) {
    fun openDrawer(nowNs: Long, onResetInputs: () -> Unit): PlayScreenOverlayState {
        onResetInputs()
        return copy(drawerOpen = true, isDimmed = false, lastActivityNs = nowNs)
    }

    fun closeDrawer(nowNs: Long): PlayScreenOverlayState =
        copy(drawerOpen = false, lastActivityNs = nowNs)

    fun dimFromDrawer(nowNs: Long): PlayScreenOverlayState =
        copy(drawerOpen = false, isDimmed = true, lastActivityNs = nowNs)

    fun wakeFromDim(nowNs: Long): PlayScreenOverlayState =
        copy(isDimmed = false, lastActivityNs = nowNs)

    fun recordActivity(nowNs: Long): PlayScreenOverlayState =
        if (isDimmed) this else copy(lastActivityNs = nowNs)

    fun onTickIdle(nowNs: Long, timeout: AutoDimTimeout, isActive: Boolean): PlayScreenOverlayState {
        if (!isActive || drawerOpen || isDimmed || timeout == AutoDimTimeout.OFF) return this
        val elapsedNs = nowNs - lastActivityNs
        return if (elapsedNs >= timeout.timeoutNs) {
            copy(isDimmed = true)
        } else {
            this
        }
    }

    fun onBackPressed(nowNs: Long): Pair<PlayScreenOverlayState, PlayBackAction> = when {
        drawerOpen -> copy(drawerOpen = false, lastActivityNs = nowNs) to PlayBackAction.CloseDrawer
        isDimmed -> copy(isDimmed = false, lastActivityNs = nowNs) to PlayBackAction.WakeDim
        else -> this to PlayBackAction.ShowHint
    }

    fun selectLayout(
        layoutId: String,
        currentLayoutId: String,
        onResetInputs: () -> Unit,
        onApplyLayout: (String) -> Unit,
    ): PlayScreenOverlayState {
        if (layoutId != currentLayoutId) {
            onResetInputs()
            onApplyLayout(layoutId)
        }
        return this
    }
}

internal fun resolveDrawerStatus(
    devLinkSelected: Boolean,
    sessionState: PhoneSessionState,
): Pair<String, Color> = when {
    devLinkSelected || sessionState == PhoneSessionState.Active -> "Connected" to DesignColors.Success
    sessionState == PhoneSessionState.Weak -> "Connection weak" to DesignColors.Warning
    sessionState == PhoneSessionState.Reconnecting -> "Reconnecting" to DesignColors.Warning
    sessionState == PhoneSessionState.Idle -> "Paused" to DesignColors.TextSecondary
    sessionState == PhoneSessionState.Suspended -> "Suspended" to DesignColors.Warning
    sessionState == PhoneSessionState.Connecting -> "Connecting" to DesignColors.TextSecondary
    else -> "Not connected" to DesignColors.ErrorText
}

@Composable
internal fun MenuLineIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(18.dp)) {
        val stroke = 2.dp.toPx()
        val left = size.width * 0.14f
        val right = size.width * 0.86f
        val ys = floatArrayOf(size.height * 0.25f, size.height * 0.50f, size.height * 0.75f)
        for (i in ys.indices) {
            val y = ys[i]
            drawLine(
                color = tint,
                start = Offset(left, y),
                end = Offset(right, y),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
fun QuickControlDrawer(
    visible: Boolean,
    pcName: String,
    linkLabel: String,
    statusLabel: String,
    statusColor: Color,
    allLayouts: List<LayoutDocument>,
    activeLayout: LayoutDocument,
    motionConfig: MotionConfig,
    hasGyroSensor: Boolean,
    isMotionCompanion: Boolean = false,
    onToggleMotionCompanion: (Boolean) -> Unit = {},
    onSelectLayout: (String) -> Unit,
    onSelectMotionUiMode: (MotionUiMode) -> Unit,
    onRecenterMotion: () -> Unit,
    onDimScreen: () -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = DRAWER_FADE_MS)),
        exit = fadeOut(animationSpec = tween(durationMillis = DRAWER_FADE_MS)),
        modifier = modifier,
    ) {
        val effectiveOrientation = if (isMotionCompanion) LayoutOrientation.LANDSCAPE else activeLayout.orientation
        val nativeDsuAllowed = isMotionCompanion || isNativeDsuAllowed(activeLayout.orientation)
        val uiMode = motionUiModeFor(motionConfig, effectiveOrientation)
        val motionIsOff = uiMode == MotionUiMode.OFF
        val chipColors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = DesignColors.Accent,
            selectedLabelColor = DesignColors.OnAccent,
            containerColor = DesignColors.SurfaceRaised,
            labelColor = DesignColors.TextPrimary,
            disabledContainerColor = DesignColors.SurfaceRaised,
            disabledLabelColor = DesignColors.TextMuted,
        )

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(DesignColors.ControllerBg.copy(alpha = 0.65f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .padding(16.dp),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .background(color = DesignColors.Surface, shape = RoundedCornerShape(12.dp))
                    .border(width = 1.dp, color = DesignColors.Outline, shape = RoundedCornerShape(12.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = pcName.ifBlank { "Connected PC" },
                            style = MaterialTheme.typography.titleMedium,
                            color = DesignColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(color = statusColor, shape = CircleShape),
                            )
                            Text(
                                text = "$statusLabel · $linkLabel",
                                style = MaterialTheme.typography.bodySmall,
                                color = DesignColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, DesignColors.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text("Close")
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = DesignColors.Outline)

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = onRecenterMotion,
                        enabled = !motionIsOff,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, DesignColors.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = DesignColors.TextPrimary,
                            disabledContentColor = DesignColors.TextMuted,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text("Recenter gyro & tilt")
                    }
                    if (motionIsOff) {
                        Text(
                            text = "Motion is off for this layout.",
                            style = MaterialTheme.typography.bodySmall,
                            color = DesignColors.TextMuted,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Mode",
                        style = MaterialTheme.typography.labelLarge,
                        color = DesignColors.TextSecondary,
                    )
                    FilterChip(
                        selected = isMotionCompanion,
                        onClick = { onToggleMotionCompanion(!isMotionCompanion) },
                        colors = chipColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                        label = {
                            Text(
                                text = if (isMotionCompanion) {
                                    "Motion Companion (Active — tap for controller)"
                                } else {
                                    "Motion Companion (gyro-only)"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Layout",
                        style = MaterialTheme.typography.labelLarge,
                        color = DesignColors.TextSecondary,
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(allLayouts, key = { it.id }) { doc ->
                            FilterChip(
                                selected = !isMotionCompanion && doc.id == activeLayout.id,
                                onClick = { onSelectLayout(doc.id) },
                                colors = chipColors,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                label = {
                                    Text(
                                        text = if (doc.orientation == LayoutOrientation.PORTRAIT) {
                                            "${doc.name} (P)"
                                        } else {
                                            doc.name
                                        },
                                        maxLines = 1,
                                    )
                                },
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Motion",
                        style = MaterialTheme.typography.labelLarge,
                        color = DesignColors.TextSecondary,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(MotionUiMode.OFF, MotionUiMode.STICKS, MotionUiMode.NATIVE_DSU).forEach { mode ->
                            val enabled = mode != MotionUiMode.NATIVE_DSU || (hasGyroSensor && nativeDsuAllowed)
                            FilterChip(
                                selected = uiMode == mode,
                                onClick = { onSelectMotionUiMode(mode) },
                                enabled = enabled,
                                colors = chipColors,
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
                    if (!nativeDsuAllowed) {
                        Text(
                            text = PORTRAIT_DSU_NOTE,
                            style = MaterialTheme.typography.bodySmall,
                            color = DesignColors.TextMuted,
                        )
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = DesignColors.Outline)

                OutlinedButton(
                    onClick = onDimScreen,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DesignColors.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Dim screen")
                }

                Button(
                    onClick = onDisconnect,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DesignColors.Accent,
                        contentColor = DesignColors.OnAccent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Disconnect")
                }
            }
        }
    }
}
