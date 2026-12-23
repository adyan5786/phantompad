package io.github.adyan5786.phantompad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class BannerTone {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

@Composable
fun TabTopHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = DesignColors.TextPrimary,
            )
            action?.invoke()
        }
        HorizontalDivider(thickness = 1.dp, color = DesignColors.Outline)
    }
}

@Composable
fun InlineAlertBox(
    tone: BannerTone,
    message: String,
    modifier: Modifier = Modifier,
) {
    val accentColor = when (tone) {
        BannerTone.INFO -> DesignColors.TextSecondary
        BannerTone.SUCCESS -> DesignColors.Success
        BannerTone.WARNING -> DesignColors.Warning
        BannerTone.ERROR -> DesignColors.ErrorText
    }
    val backgroundColor = when (tone) {
        BannerTone.INFO -> DesignColors.SurfaceRaised
        BannerTone.SUCCESS -> DesignColors.Success.copy(alpha = 0.10f)
        BannerTone.WARNING -> DesignColors.Warning.copy(alpha = 0.10f)
        BannerTone.ERROR -> DesignColors.ErrorText.copy(alpha = 0.10f)
    }
    val borderColor = when (tone) {
        BannerTone.INFO -> DesignColors.Outline
        BannerTone.SUCCESS -> DesignColors.Success.copy(alpha = 0.45f)
        BannerTone.WARNING -> DesignColors.Warning.copy(alpha = 0.45f)
        BannerTone.ERROR -> DesignColors.ErrorText.copy(alpha = 0.45f)
    }
    val textColor = when (tone) {
        BannerTone.ERROR -> DesignColors.ErrorText
        BannerTone.WARNING -> DesignColors.Warning
        BannerTone.SUCCESS -> DesignColors.Success
        BannerTone.INFO -> DesignColors.TextPrimary
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(backgroundColor, RoundedCornerShape(8.dp))
            .border(1.dp, borderColor, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = textColor,
        )
    }
}

@Composable
fun FlatCard(
    modifier: Modifier = Modifier,
    raised: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        color = if (raised) DesignColors.SurfaceRaised else DesignColors.Surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, DesignColors.Outline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            content = content,
        )
    }
}

@Composable
fun StatusBanner(
    tone: BannerTone,
    tag: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    val accentColor = when (tone) {
        BannerTone.INFO -> DesignColors.TextSecondary
        BannerTone.SUCCESS -> DesignColors.Success
        BannerTone.WARNING -> DesignColors.Warning
        BannerTone.ERROR -> DesignColors.ErrorText
    }
    val borderColor = when (tone) {
        BannerTone.INFO -> DesignColors.Outline
        BannerTone.SUCCESS -> DesignColors.Success.copy(alpha = 0.45f)
        BannerTone.WARNING -> DesignColors.Warning.copy(alpha = 0.45f)
        BannerTone.ERROR -> DesignColors.ErrorText.copy(alpha = 0.45f)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .background(DesignColors.Surface, RoundedCornerShape(12.dp))
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        when (tone) {
            BannerTone.WARNING -> WarningLineIcon(tint = accentColor)
            BannerTone.ERROR -> ErrorLineIcon(tint = accentColor)
            BannerTone.INFO, BannerTone.SUCCESS -> InfoLineIcon(tint = accentColor)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(
                modifier = Modifier
                    .background(DesignColors.SurfaceRaised, RoundedCornerShape(6.dp))
                    .border(1.dp, DesignColors.Outline, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = tag,
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                )
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = if (tone == BannerTone.ERROR) DesignColors.ErrorText else DesignColors.TextPrimary,
            )
        }
    }
}

@Composable
fun ConnectLineIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(24.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        // Gamepad body outline + small signal arc
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.12f, h * 0.34f),
            size = Size(w * 0.76f, h * 0.46f),
            cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
            style = stroke,
        )
        // D-pad cross
        drawLine(tint, Offset(w * 0.25f, h * 0.57f), Offset(w * 0.41f, h * 0.57f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.33f, h * 0.49f), Offset(w * 0.33f, h * 0.65f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        // Two action dots
        drawCircle(tint, radius = 1.6.dp.toPx(), center = Offset(w * 0.64f, h * 0.53f))
        drawCircle(tint, radius = 1.6.dp.toPx(), center = Offset(w * 0.72f, h * 0.61f))
        // Signal arc above
        drawArc(
            color = tint,
            startAngle = 225f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(w * 0.30f, h * 0.10f),
            size = Size(w * 0.40f, h * 0.30f),
            style = stroke,
        )
    }
}

@Composable
fun LayoutsLineIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(24.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        val r = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        drawRoundRect(tint, Offset(w * 0.14f, h * 0.14f), Size(w * 0.30f, h * 0.30f), r, style = stroke)
        drawRoundRect(tint, Offset(w * 0.56f, h * 0.14f), Size(w * 0.30f, h * 0.30f), r, style = stroke)
        drawRoundRect(tint, Offset(w * 0.14f, h * 0.56f), Size(w * 0.30f, h * 0.30f), r, style = stroke)
        drawRoundRect(tint, Offset(w * 0.56f, h * 0.56f), Size(w * 0.30f, h * 0.30f), r, style = stroke)
    }
}

@Composable
fun SettingsLineIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(24.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val cx = size.width / 2f
        val cy = size.height / 2f
        drawCircle(tint, radius = size.minDimension * 0.16f, center = Offset(cx, cy), style = stroke)
        drawCircle(tint, radius = size.minDimension * 0.30f, center = Offset(cx, cy), style = stroke)
        val innerR = size.minDimension * 0.30f
        val outerR = size.minDimension * 0.42f
        for (i in 0 until 6) {
            val angle = (i * 60.0) * PI / 180.0
            val sx = cx + (innerR * cos(angle)).toFloat()
            val sy = cy + (innerR * sin(angle)).toFloat()
            val ex = cx + (outerR * cos(angle)).toFloat()
            val ey = cy + (outerR * sin(angle)).toFloat()
            drawLine(tint, Offset(sx, sy), Offset(ex, ey), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

@Composable
fun WarningLineIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(24.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.14f)
            lineTo(w * 0.88f, h * 0.84f)
            lineTo(w * 0.12f, h * 0.84f)
            close()
        }
        drawPath(path, color = tint, style = stroke)
        drawLine(tint, Offset(w * 0.50f, h * 0.40f), Offset(w * 0.50f, h * 0.60f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(tint, radius = 1.4.dp.toPx(), center = Offset(w * 0.50f, h * 0.72f))
    }
}

@Composable
fun ErrorLineIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(24.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        drawCircle(tint, radius = size.minDimension * 0.38f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
        drawLine(tint, Offset(w * 0.37f, h * 0.37f), Offset(w * 0.63f, h * 0.63f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.63f, h * 0.37f), Offset(w * 0.37f, h * 0.63f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    }
}

@Composable
fun InfoLineIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(24.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        drawCircle(tint, radius = size.minDimension * 0.38f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
        drawCircle(tint, radius = 1.4.dp.toPx(), center = Offset(w * 0.50f, h * 0.33f))
        drawLine(tint, Offset(w * 0.50f, h * 0.45f), Offset(w * 0.50f, h * 0.70f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    }
}

@Composable
fun ChevronLineIcon(
    tint: Color,
    expanded: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(24.dp)) {
        val w = size.width
        val h = size.height
        val sw = 2.dp.toPx()
        if (expanded) {
            drawLine(tint, Offset(w * 0.28f, h * 0.62f), Offset(w * 0.50f, h * 0.40f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(tint, Offset(w * 0.50f, h * 0.40f), Offset(w * 0.72f, h * 0.62f), strokeWidth = sw, cap = StrokeCap.Round)
        } else {
            drawLine(tint, Offset(w * 0.28f, h * 0.40f), Offset(w * 0.50f, h * 0.62f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(tint, Offset(w * 0.50f, h * 0.62f), Offset(w * 0.72f, h * 0.40f), strokeWidth = sw, cap = StrokeCap.Round)
        }
    }
}
