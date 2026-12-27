package io.github.adyan5786.phantompad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * Original minimal geometric vector icons drawn with zero per-frame allocations.
 * Supports shapes (cross, circle, square, triangle), arrows (up, down, left, right),
 * and delegates letters (letter_a/b/x/y) to text rendering.
 */
object ControllerIcons {
    const val SHAPE_CROSS: String = "shape_cross"
    const val SHAPE_CIRCLE: String = "shape_circle"
    const val SHAPE_SQUARE: String = "shape_square"
    const val SHAPE_TRIANGLE: String = "shape_triangle"

    const val ARROW_UP: String = "arrow_up"
    const val ARROW_DOWN: String = "arrow_down"
    const val ARROW_LEFT: String = "arrow_left"
    const val ARROW_RIGHT: String = "arrow_right"

    const val MEDIA_PREV: String = "media_prev"
    const val MEDIA_PLAY_PAUSE: String = "media_play_pause"
    const val MEDIA_NEXT: String = "media_next"
    const val VOL_DOWN: String = "vol_down"
    const val VOL_MUTE: String = "vol_mute"
    const val VOL_UP: String = "vol_up"

    const val LETTER_A: String = "letter_a"
    const val LETTER_B: String = "letter_b"
    const val LETTER_X: String = "letter_x"
    const val LETTER_Y: String = "letter_y"

    fun isVectorIcon(iconId: String?): Boolean = when (iconId) {
        SHAPE_CROSS,
        SHAPE_CIRCLE,
        SHAPE_SQUARE,
        SHAPE_TRIANGLE,
        ARROW_UP,
        ARROW_DOWN,
        ARROW_LEFT,
        ARROW_RIGHT,
        MEDIA_PREV,
        MEDIA_PLAY_PAUSE,
        MEDIA_NEXT,
        VOL_DOWN,
        VOL_MUTE,
        VOL_UP,
        -> true
        else -> false
    }

    fun drawIcon(
        scope: DrawScope,
        iconId: String,
        cx: Float,
        cy: Float,
        radiusPx: Float,
        color: Color,
        strokeWidthPx: Float,
        reusablePath: Path,
    ) {
        val stroke = Stroke(
            width = strokeWidthPx.coerceAtLeast(2f),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        when (iconId) {
            SHAPE_CROSS -> {
                scope.drawLine(color, Offset(cx - radiusPx, cy - radiusPx), Offset(cx + radiusPx, cy + radiusPx), strokeWidth = stroke.width, cap = StrokeCap.Round)
                scope.drawLine(color, Offset(cx + radiusPx, cy - radiusPx), Offset(cx - radiusPx, cy + radiusPx), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            SHAPE_CIRCLE -> {
                scope.drawCircle(color = color, radius = radiusPx, center = Offset(cx, cy), style = stroke)
            }
            SHAPE_SQUARE -> {
                val side = radiusPx * 1.75f
                scope.drawRect(
                    color = color,
                    topLeft = Offset(cx - side * 0.5f, cy - side * 0.5f),
                    size = Size(side, side),
                    style = stroke,
                )
            }
            SHAPE_TRIANGLE -> {
                reusablePath.reset()
                reusablePath.moveTo(cx, cy - radiusPx)
                reusablePath.lineTo(cx + radiusPx, cy + radiusPx * 0.85f)
                reusablePath.lineTo(cx - radiusPx, cy + radiusPx * 0.85f)
                reusablePath.close()
                scope.drawPath(path = reusablePath, color = color, style = stroke)
            }
            ARROW_UP -> {
                reusablePath.reset()
                reusablePath.moveTo(cx, cy - radiusPx)
                reusablePath.lineTo(cx + radiusPx * 0.9f, cy + radiusPx * 0.7f)
                reusablePath.lineTo(cx - radiusPx * 0.9f, cy + radiusPx * 0.7f)
                reusablePath.close()
                scope.drawPath(path = reusablePath, color = color)
            }
            ARROW_DOWN -> {
                reusablePath.reset()
                reusablePath.moveTo(cx, cy + radiusPx)
                reusablePath.lineTo(cx + radiusPx * 0.9f, cy - radiusPx * 0.7f)
                reusablePath.lineTo(cx - radiusPx * 0.9f, cy - radiusPx * 0.7f)
                reusablePath.close()
                scope.drawPath(path = reusablePath, color = color)
            }
            ARROW_LEFT -> {
                reusablePath.reset()
                reusablePath.moveTo(cx - radiusPx, cy)
                reusablePath.lineTo(cx + radiusPx * 0.7f, cy - radiusPx * 0.9f)
                reusablePath.lineTo(cx + radiusPx * 0.7f, cy + radiusPx * 0.9f)
                reusablePath.close()
                scope.drawPath(path = reusablePath, color = color)
            }
            ARROW_RIGHT -> {
                reusablePath.reset()
                reusablePath.moveTo(cx + radiusPx, cy)
                reusablePath.lineTo(cx - radiusPx * 0.7f, cy - radiusPx * 0.9f)
                reusablePath.lineTo(cx - radiusPx * 0.7f, cy + radiusPx * 0.9f)
                reusablePath.close()
                scope.drawPath(path = reusablePath, color = color)
            }
            MEDIA_PREV -> {
                val r = radiusPx
                scope.drawLine(color, Offset(cx - r * 0.75f, cy - r * 0.7f), Offset(cx - r * 0.75f, cy + r * 0.7f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                reusablePath.reset()
                reusablePath.moveTo(cx - r * 0.3f, cy)
                reusablePath.lineTo(cx + r * 0.65f, cy - r * 0.65f)
                reusablePath.lineTo(cx + r * 0.65f, cy + r * 0.65f)
                reusablePath.close()
                scope.drawPath(path = reusablePath, color = color, style = stroke)
            }
            MEDIA_PLAY_PAUSE -> {
                val r = radiusPx
                reusablePath.reset()
                reusablePath.moveTo(cx - r * 0.85f, cy - r * 0.65f)
                reusablePath.lineTo(cx + r * 0.05f, cy)
                reusablePath.lineTo(cx - r * 0.85f, cy + r * 0.65f)
                reusablePath.close()
                scope.drawPath(path = reusablePath, color = color, style = stroke)
                scope.drawLine(color, Offset(cx + r * 0.42f, cy - r * 0.6f), Offset(cx + r * 0.42f, cy + r * 0.6f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                scope.drawLine(color, Offset(cx + r * 0.82f, cy - r * 0.6f), Offset(cx + r * 0.82f, cy + r * 0.6f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            MEDIA_NEXT -> {
                val r = radiusPx
                reusablePath.reset()
                reusablePath.moveTo(cx + r * 0.3f, cy)
                reusablePath.lineTo(cx - r * 0.65f, cy - r * 0.65f)
                reusablePath.lineTo(cx - r * 0.65f, cy + r * 0.65f)
                reusablePath.close()
                scope.drawPath(path = reusablePath, color = color, style = stroke)
                scope.drawLine(color, Offset(cx + r * 0.75f, cy - r * 0.7f), Offset(cx + r * 0.75f, cy + r * 0.7f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            VOL_DOWN -> {
                drawSpeakerBody(scope, cx - radiusPx * 0.25f, cy, radiusPx, color, stroke, reusablePath)
                scope.drawLine(color, Offset(cx + radiusPx * 0.4f, cy), Offset(cx + radiusPx * 0.9f, cy), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            VOL_MUTE -> {
                drawSpeakerBody(scope, cx - radiusPx * 0.25f, cy, radiusPx, color, stroke, reusablePath)
                val xL = cx + radiusPx * 0.38f
                val xR = cx + radiusPx * 0.9f
                val yHalf = radiusPx * 0.28f
                scope.drawLine(color, Offset(xL, cy - yHalf), Offset(xR, cy + yHalf), strokeWidth = stroke.width, cap = StrokeCap.Round)
                scope.drawLine(color, Offset(xR, cy - yHalf), Offset(xL, cy + yHalf), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            VOL_UP -> {
                drawSpeakerBody(scope, cx - radiusPx * 0.25f, cy, radiusPx, color, stroke, reusablePath)
                val pCx = cx + radiusPx * 0.65f
                val pR = radiusPx * 0.26f
                scope.drawLine(color, Offset(pCx - pR, cy), Offset(pCx + pR, cy), strokeWidth = stroke.width, cap = StrokeCap.Round)
                scope.drawLine(color, Offset(pCx, cy - pR), Offset(pCx, cy + pR), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
        }
    }

    private fun drawSpeakerBody(
        scope: DrawScope,
        cx: Float,
        cy: Float,
        radiusPx: Float,
        color: Color,
        stroke: Stroke,
        reusablePath: Path,
    ) {
        val r = radiusPx
        reusablePath.reset()
        reusablePath.moveTo(cx - r * 0.55f, cy - r * 0.3f)
        reusablePath.lineTo(cx - r * 0.2f, cy - r * 0.3f)
        reusablePath.lineTo(cx + r * 0.25f, cy - r * 0.65f)
        reusablePath.lineTo(cx + r * 0.25f, cy + r * 0.65f)
        reusablePath.lineTo(cx - r * 0.2f, cy + r * 0.3f)
        reusablePath.lineTo(cx - r * 0.55f, cy + r * 0.3f)
        reusablePath.close()
        scope.drawPath(path = reusablePath, color = color, style = stroke)
    }
}
