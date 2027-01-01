package io.github.adyan5786.phantompad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.motion.MotionPadPipeline
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal const val COMPANION_USB_RIGHT_HINT: String =
    "Hold phone landscape with USB port on the right"

internal fun motionCompanionModeLabel(config: MotionConfig): String = when {
    config.motionOutput == MotionOutput.DSU && config.gyroMode != GyroMode.OFF ->
        "Native motion (DSU / PS4)"
    config.motionOutput == MotionOutput.STICK && (config.gyroMode != GyroMode.OFF || config.tiltEnabled) ->
        "Controller sticks"
    else -> "Motion off"
}

internal fun isCompanionNativeDsu(config: MotionConfig): Boolean =
    config.motionOutput == MotionOutput.DSU && config.gyroMode != GyroMode.OFF

/**
 * Minimal pitch-black (#000000) OLED-friendly gyro/motion sensor companion view.
 * Suppresses all virtual pad controls so only neutral PadState + live motion is sent.
 */
@Composable
fun MotionCompanionContent(
    motionConfig: MotionConfig,
    motionPipeline: MotionPadPipeline?,
    statusLabel: String,
    statusColor: Color,
    linkLabel: String,
    isActive: Boolean,
    burnInShiftXPx: Float,
    burnInShiftYPx: Float,
    onRecenterMotion: () -> Unit,
    onDimScreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isNativeDsu = isCompanionNativeDsu(motionConfig)
    val modeLabel = motionCompanionModeLabel(motionConfig)
    val motionIsOff = modeLabel == "Motion off"

    var indicatorX by remember { mutableFloatStateOf(0f) }
    var indicatorY by remember { mutableFloatStateOf(0f) }

    // Low-frequency UI sample (~20 Hz) for subtle 2D orientation indicator only.
    LaunchedEffect(motionPipeline, motionConfig, isActive) {
        if (!isActive || motionPipeline == null || motionIsOff) {
            indicatorX = 0f
            indicatorY = 0f
            return@LaunchedEffect
        }
        while (true) {
            val nx: Float
            val ny: Float
            if (isNativeDsu) {
                var gx: Short = 0
                var gy: Short = 0
                var ax: Short = 0
                var ay: Short = 0
                motionPipeline.withLock {
                    gx = motionPipeline.outGyroZ
                    gy = motionPipeline.outGyroX
                    ax = motionPipeline.outAccelY
                    ay = motionPipeline.outAccelX
                }
                val gxf = gx.toFloat() / 32767f
                val gyf = gy.toFloat() / 32767f
                val axf = ax.toFloat() / 32767f
                val ayf = ay.toFloat() / 32767f
                nx = (axf * 0.65f + gxf * 1.4f).coerceIn(-1f, 1f)
                ny = (ayf * 0.65f + gyf * 1.4f).coerceIn(-1f, 1f)
            } else {
                var sx: Short = 0
                var sy: Short = 0
                motionPipeline.withLock {
                    sx = if (motionPipeline.outRightX != 0.toShort()) motionPipeline.outRightX else motionPipeline.outLeftX
                    sy = if (motionPipeline.outRightY != 0.toShort()) motionPipeline.outRightY else motionPipeline.outLeftY
                }
                nx = (sx.toFloat() / 32767f).coerceIn(-1f, 1f)
                ny = (-sy.toFloat() / 32767f).coerceIn(-1f, 1f)
            }
            indicatorX = nx
            indicatorY = ny
            delay(50L)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DesignColors.ControllerBg)
            .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 76.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(burnInShiftXPx.roundToInt(), burnInShiftYPx.roundToInt()) },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Motion Companion",
                    style = MaterialTheme.typography.titleLarge,
                    color = DesignColors.TextPrimary,
                )
                Text(
                    text = modeLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = DesignColors.TextSecondary,
                )
                if (isNativeDsu) {
                    Text(
                        text = COMPANION_USB_RIGHT_HINT,
                        style = MaterialTheme.typography.bodySmall,
                        color = DesignColors.TextMuted,
                        textAlign = TextAlign.Center,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 4.dp),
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
                    )
                }
            }

            // Subtle flat line-art 2D tilt/orientation indicator
            Canvas(
                modifier = Modifier.size(132.dp),
            ) {
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val radius = size.minDimension * 0.44f
                val strokePx = 1.5.dp.toPx()

                drawCircle(
                    color = DesignColors.Outline,
                    radius = radius,
                    center = Offset(cx, cy),
                    style = Stroke(width = strokePx),
                )
                drawLine(
                    color = DesignColors.Outline,
                    start = Offset(cx - radius * 0.72f, cy),
                    end = Offset(cx + radius * 0.72f, cy),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = DesignColors.Outline,
                    start = Offset(cx, cy - radius * 0.72f),
                    end = Offset(cx, cy + radius * 0.72f),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
                val dotRadius = 6.dp.toPx()
                val travel = radius - dotRadius - 6.dp.toPx()
                val dotCenter = Offset(
                    x = cx + indicatorX * travel,
                    y = cy + indicatorY * travel,
                )
                drawLine(
                    color = DesignColors.TextMuted,
                    start = Offset(cx, cy),
                    end = dotCenter,
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = if (motionIsOff) DesignColors.TextMuted else DesignColors.Accent,
                    radius = dotRadius,
                    center = dotCenter,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth(),
            ) {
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
                        .weight(1f)
                        .defaultMinSize(minHeight = 56.dp),
                ) {
                    Text("Recenter", style = MaterialTheme.typography.titleMedium)
                }
                OutlinedButton(
                    onClick = onDimScreen,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DesignColors.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = DesignColors.TextPrimary,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 56.dp),
                ) {
                    Text("Dim screen", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
