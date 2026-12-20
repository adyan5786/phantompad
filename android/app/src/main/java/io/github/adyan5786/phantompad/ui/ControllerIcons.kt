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
        }
    }
}
