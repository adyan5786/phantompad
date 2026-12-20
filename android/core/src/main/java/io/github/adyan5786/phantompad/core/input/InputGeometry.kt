package io.github.adyan5786.phantompad.core.input

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max

/**
 * Pure 2D hit-test shape with non-throwing NaN/degenerate handling.
 */
sealed interface HitShape {
    val area: Float
    fun contains(x: Float, y: Float): Boolean
}

data class RectZone(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) : HitShape {
    val width: Float
        get() = if (left.isFinite() && right.isFinite() && right > left) right - left else 0f

    val height: Float
        get() = if (top.isFinite() && bottom.isFinite() && bottom > top) bottom - top else 0f

    override val area: Float
        get() = width * height

    override fun contains(x: Float, y: Float): Boolean {
        if (!x.isFinite() || !y.isFinite()) return false
        if (!left.isFinite() || !top.isFinite() || !right.isFinite() || !bottom.isFinite()) return false
        if (right <= left || bottom <= top) return false
        return x >= left && x <= right && y >= top && y <= bottom
    }

    companion object {
        fun fromCenter(cx: Float, cy: Float, width: Float, height: Float): RectZone {
            val halfW = if (width.isFinite() && width > 0f) width * 0.5f else 0f
            val halfH = if (height.isFinite() && height > 0f) height * 0.5f else 0f
            return RectZone(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        }
    }
}

data class CircleZone(
    val cx: Float,
    val cy: Float,
    val radius: Float,
) : HitShape {
    private val validRadius: Float
        get() = if (radius.isFinite() && radius > 0f) radius else 0f

    override val area: Float
        get() {
            val r = validRadius
            return (PI.toFloat() * r * r)
        }

    override fun contains(x: Float, y: Float): Boolean {
        if (!x.isFinite() || !y.isFinite()) return false
        if (!cx.isFinite() || !cy.isFinite()) return false
        val r = validRadius
        if (r <= 0f) return false
        val dx = x - cx
        val dy = y - cy
        return dx * dx + dy * dy <= r * r
    }
}

/**
 * Pure, zero-allocation hit-testing with overlap priority:
 * smallest area wins (within 1e-5 relative eps), then highest zOrder, then highest index.
 */
object HitTesting {
    private const val AREA_REL_EPS = 1e-5f

    fun findWinningWidgetIndex(widgets: Array<InputWidget>, x: Float, y: Float): Int {
        if (!x.isFinite() || !y.isFinite()) return -1
        var bestIdx = -1
        var bestIsStick = false
        var bestArea = Float.POSITIVE_INFINITY
        var bestZ = Int.MIN_VALUE

        for (i in widgets.indices) {
            val w = widgets[i]
            if (!w.hitShape.contains(x, y)) continue
            val area = w.hitShape.area
            if (!area.isFinite() || area <= 0f) continue
            val isStick = w is StickWidget

            if (bestIdx < 0) {
                bestIdx = i
                bestIsStick = isStick
                bestArea = area
                bestZ = w.zOrder
            } else if (!isStick && bestIsStick) {
                // Non-stick widgets always take strict hit-test priority over stick zones.
                bestIdx = i
                bestIsStick = false
                bestArea = area
                bestZ = w.zOrder
            } else if (isStick && !bestIsStick) {
                continue
            } else {
                val scale = max(1f, max(area, bestArea))
                val eps = scale * AREA_REL_EPS
                if (area < bestArea - eps) {
                    bestIdx = i
                    bestIsStick = isStick
                    bestArea = area
                    bestZ = w.zOrder
                } else if (abs(area - bestArea) <= eps) {
                    if (w.zOrder > bestZ || (w.zOrder == bestZ && i > bestIdx)) {
                        bestIdx = i
                        bestIsStick = isStick
                        bestArea = area
                        bestZ = w.zOrder
                    }
                }
            }
        }
        return bestIdx
    }
}
