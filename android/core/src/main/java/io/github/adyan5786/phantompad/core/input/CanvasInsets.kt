package io.github.adyan5786.phantompad.core.input

import kotlin.math.max
import kotlin.math.min

data class SafeInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
) {
    companion object {
        val ZERO = SafeInsets()
    }
}

data class EdgeGuard(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
) {
    companion object {
        val ZERO = EdgeGuard()
    }
}

object CanvasInsets {
    private fun sanitize(v: Float): Float = if (v.isFinite() && v > 0f) v else 0f

    fun computeSafeBounds(
        canvasWidth: Float,
        canvasHeight: Float,
        cutout: SafeInsets = SafeInsets.ZERO,
        systemGestures: SafeInsets = SafeInsets.ZERO,
        minPaddingPx: Float = 0f,
    ): RectZone {
        if (!canvasWidth.isFinite() || !canvasHeight.isFinite() || canvasWidth <= 0f || canvasHeight <= 0f) {
            return RectZone(0f, 0f, 0f, 0f)
        }
        val minPad = sanitize(minPaddingPx)
        val padL = max(minPad, max(sanitize(cutout.left), sanitize(systemGestures.left)))
        val padT = max(minPad, max(sanitize(cutout.top), sanitize(systemGestures.top)))
        val padR = max(minPad, max(sanitize(cutout.right), sanitize(systemGestures.right)))
        val padB = max(minPad, max(sanitize(cutout.bottom), sanitize(systemGestures.bottom)))

        val left = min(padL, canvasWidth)
        val top = min(padT, canvasHeight)
        val right = max(left, canvasWidth - padR)
        val bottom = max(top, canvasHeight - padB)
        return RectZone(left = left, top = top, right = right, bottom = bottom)
    }

    fun computeEdgeGuard(
        cutout: SafeInsets = SafeInsets.ZERO,
        minEdgePx: Float = 0f,
    ): EdgeGuard {
        val minEdge = sanitize(minEdgePx)
        return EdgeGuard(
            left = max(minEdge, sanitize(cutout.left)),
            top = max(minEdge, sanitize(cutout.top)),
            right = max(minEdge, sanitize(cutout.right)),
            bottom = max(minEdge, sanitize(cutout.bottom)),
        )
    }

    fun isAccidentalEdgeTouch(
        x: Float,
        y: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        guard: EdgeGuard,
    ): Boolean {
        if (!x.isFinite() || !y.isFinite() || !canvasWidth.isFinite() || !canvasHeight.isFinite()) {
            return true
        }
        if (canvasWidth <= 0f || canvasHeight <= 0f) return true
        val left = sanitize(guard.left)
        val top = sanitize(guard.top)
        val right = canvasWidth - sanitize(guard.right)
        val bottom = canvasHeight - sanitize(guard.bottom)
        if (right <= left || bottom <= top) return true
        return x < left || x > right || y < top || y > bottom
    }
}
