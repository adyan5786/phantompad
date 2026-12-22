package io.github.adyan5786.phantompad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

@Composable
internal fun BackArrowLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val s = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            moveTo(size.width * 0.78f, size.height * 0.50f)
            lineTo(size.width * 0.22f, size.height * 0.50f)
            moveTo(size.width * 0.46f, size.height * 0.26f)
            lineTo(size.width * 0.22f, size.height * 0.50f)
            lineTo(size.width * 0.46f, size.height * 0.74f)
        }
        drawPath(p, color = tint, style = s)
    }
}

@Composable
internal fun UndoLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val s = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            moveTo(size.width * 0.34f, size.height * 0.24f)
            lineTo(size.width * 0.16f, size.height * 0.42f)
            lineTo(size.width * 0.34f, size.height * 0.60f)
            moveTo(size.width * 0.18f, size.height * 0.42f)
            lineTo(size.width * 0.60f, size.height * 0.42f)
            quadraticTo(size.width * 0.84f, size.height * 0.42f, size.width * 0.84f, size.height * 0.62f)
            quadraticTo(size.width * 0.84f, size.height * 0.78f, size.width * 0.64f, size.height * 0.78f)
        }
        drawPath(p, color = tint, style = s)
    }
}

@Composable
internal fun RedoLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val s = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            moveTo(size.width * 0.66f, size.height * 0.24f)
            lineTo(size.width * 0.84f, size.height * 0.42f)
            lineTo(size.width * 0.66f, size.height * 0.60f)
            moveTo(size.width * 0.82f, size.height * 0.42f)
            lineTo(size.width * 0.40f, size.height * 0.42f)
            quadraticTo(size.width * 0.16f, size.height * 0.42f, size.width * 0.16f, size.height * 0.62f)
            quadraticTo(size.width * 0.16f, size.height * 0.78f, size.width * 0.36f, size.height * 0.78f)
        }
        drawPath(p, color = tint, style = s)
    }
}

@Composable
internal fun GridLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val sw = 1.6.dp.toPx()
        val inset = sw * 0.5f
        drawRect(
            color = tint,
            topLeft = Offset(inset, inset),
            size = Size(size.width - sw, size.height - sw),
            style = Stroke(width = sw),
        )
        drawLine(tint, Offset(size.width * 0.5f, inset), Offset(size.width * 0.5f, size.height - inset), strokeWidth = sw)
        drawLine(tint, Offset(inset, size.height * 0.5f), Offset(size.width - inset, size.height * 0.5f), strokeWidth = sw)
    }
}

@Composable
internal fun HitboxesLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val sw = 1.8.dp.toPx()
        val inset = sw * 0.6f
        val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5.dp.toPx()), 0f)
        drawRoundRect(
            color = tint,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2f, size.height - inset * 2f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = sw, cap = StrokeCap.Round, pathEffect = dash),
        )
        drawCircle(
            color = tint,
            radius = size.minDimension * 0.16f,
            center = Offset(size.width * 0.5f, size.height * 0.5f),
            style = Stroke(width = sw),
        )
    }
}

@Composable
internal fun PlusLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val sw = 2.dp.toPx()
        drawLine(tint, Offset(size.width * 0.5f, size.height * 0.18f), Offset(size.width * 0.5f, size.height * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.18f, size.height * 0.5f), Offset(size.width * 0.82f, size.height * 0.5f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

@Composable
internal fun PropertiesLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val sw = 1.8.dp.toPx()
        val r = 2.1.dp.toPx()
        val ys = floatArrayOf(0.26f, 0.50f, 0.74f)
        val knobs = floatArrayOf(0.36f, 0.68f, 0.44f)
        for (i in 0..2) {
            val y = size.height * ys[i]
            val kx = size.width * knobs[i]
            drawLine(tint, Offset(size.width * 0.14f, y), Offset(kx - r, y), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(tint, Offset(kx + r, y), Offset(size.width * 0.86f, y), strokeWidth = sw, cap = StrokeCap.Round)
            drawCircle(tint, radius = r, center = Offset(kx, y), style = Stroke(width = sw))
        }
    }
}

@Composable
internal fun DuplicateLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val sw = 1.8.dp.toPx()
        val s = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRect(tint, Offset(size.width * 0.34f, size.height * 0.34f), Size(size.width * 0.46f, size.height * 0.46f), style = s)
        val back = Path().apply {
            moveTo(size.width * 0.66f, size.height * 0.24f)
            lineTo(size.width * 0.22f, size.height * 0.24f)
            lineTo(size.width * 0.22f, size.height * 0.68f)
        }
        drawPath(back, color = tint, style = s)
    }
}

@Composable
internal fun DeleteLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val sw = 1.8.dp.toPx()
        val s = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(tint, Offset(size.width * 0.20f, size.height * 0.28f), Offset(size.width * 0.80f, size.height * 0.28f), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.40f, size.height * 0.18f), Offset(size.width * 0.60f, size.height * 0.18f), strokeWidth = sw, cap = StrokeCap.Round)
        val body = Path().apply {
            moveTo(size.width * 0.28f, size.height * 0.28f)
            lineTo(size.width * 0.32f, size.height * 0.82f)
            lineTo(size.width * 0.68f, size.height * 0.82f)
            lineTo(size.width * 0.72f, size.height * 0.28f)
        }
        drawPath(body, color = tint, style = s)
    }
}

@Composable
internal fun PlayLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val sw = 1.8.dp.toPx()
        val p = Path().apply {
            moveTo(size.width * 0.26f, size.height * 0.18f)
            lineTo(size.width * 0.82f, size.height * 0.50f)
            lineTo(size.width * 0.26f, size.height * 0.82f)
            close()
        }
        drawPath(p, color = tint, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun StopLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val inset = size.minDimension * 0.22f
        drawRoundRect(
            color = tint,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2f, size.height - inset * 2f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
        )
    }
}

@Composable
internal fun MoreVertLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val r = 1.8.dp.toPx()
        val cx = size.width * 0.5f
        drawCircle(tint, r, Offset(cx, size.height * 0.25f))
        drawCircle(tint, r, Offset(cx, size.height * 0.50f))
        drawCircle(tint, r, Offset(cx, size.height * 0.75f))
    }
}
