package io.github.adyan5786.phantompad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.InputWidget
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.input.WidgetVisual
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutTransform
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.NormalizedRect
import io.github.adyan5786.phantompad.core.layout.WidgetType
import io.github.adyan5786.phantompad.core.layout.editor.EditorGeometry
import io.github.adyan5786.phantompad.core.layout.editor.WidgetDefaults
import io.github.adyan5786.phantompad.core.layout.editor.rect
import io.github.adyan5786.phantompad.core.pad.LayoutId
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

const val EDITOR_GRID_STEP: Float = 0.025f
const val EDITOR_HANDLE_TOUCH_DP: Float = 48f

enum class ResizeHandle {
    TOP_LEFT,
    TOP,
    TOP_RIGHT,
    RIGHT,
    BOTTOM_RIGHT,
    BOTTOM,
    BOTTOM_LEFT,
    LEFT,
}

data class HandlePosition(
    val handle: ResizeHandle,
    val x: Float,
    val y: Float,
)

class EditorOverlayResources(densityPx: Float) {
    val gridStrokeWidthPx: Float = (1f * densityPx).coerceAtLeast(1f)
    val selectionStroke: Stroke = Stroke(
        width = (2f * densityPx).coerceAtLeast(2f),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * densityPx, 4f * densityPx), 0f),
    )
    val handleRadiusPx: Float = (5.5f * densityPx).coerceAtLeast(5f)
    val handleTouchRadiusPx: Float = (EDITOR_HANDLE_TOUCH_DP * 0.5f) * densityPx
    val handleOutlineStroke: Stroke = Stroke(width = (1.5f * densityPx).coerceAtLeast(1.5f))
    val gridColor: Color = Color(0x2EEDEBE6)
    val selectionColor: Color = DesignColors.Accent
    val handleFillColor: Color = DesignColors.TextPrimary
    val handleBorderColor: Color = DesignColors.Accent
}

fun handlePositionsForRect(rect: RectZone): List<HandlePosition> {
    val cx = (rect.left + rect.right) * 0.5f
    val cy = (rect.top + rect.bottom) * 0.5f
    return listOf(
        HandlePosition(ResizeHandle.TOP_LEFT, rect.left, rect.top),
        HandlePosition(ResizeHandle.TOP, cx, rect.top),
        HandlePosition(ResizeHandle.TOP_RIGHT, rect.right, rect.top),
        HandlePosition(ResizeHandle.RIGHT, rect.right, cy),
        HandlePosition(ResizeHandle.BOTTOM_RIGHT, rect.right, rect.bottom),
        HandlePosition(ResizeHandle.BOTTOM, cx, rect.bottom),
        HandlePosition(ResizeHandle.BOTTOM_LEFT, rect.left, rect.bottom),
        HandlePosition(ResizeHandle.LEFT, rect.left, cy),
    )
}

fun hitTestResizeHandle(
    px: Float,
    py: Float,
    widgetRect: RectZone,
    touchRadiusPx: Float,
): ResizeHandle? {
    val positions = handlePositionsForRect(widgetRect)
    var best: ResizeHandle? = null
    var bestDist = touchRadiusPx
    for (i in positions.indices) {
        val hp = positions[i]
        val d = hypot(px - hp.x, py - hp.y)
        if (d <= bestDist) {
            bestDist = d
            best = hp.handle
        }
    }
    return best
}

fun hitTestWidget(
    px: Float,
    py: Float,
    doc: LayoutDocument,
    safeBounds: RectZone,
): LayoutWidget? {
    for (i in doc.widgets.lastIndex downTo 0) {
        val w = doc.widgets[i]
        val r = LayoutTransform.normalizedRectToPixels(w.x, w.y, w.w, w.h, safeBounds)
        if (px >= r.left && px <= r.right && py >= r.top && py <= r.bottom) {
            return w
        }
    }
    return null
}

/**
 * Builds an editor-only [ControllerWidgetLayout] without `:core`'s `clampSevereOverlap`
 * push-away pass, so drawn widget rects always match raw `LayoutTransform.normalizedRectToPixels`
 * (the exact same coordinate space used by hit-testing, the selection outline, and resize handles).
 */
fun buildEditorWidgetLayout(
    doc: LayoutDocument,
    safeBounds: RectZone,
): ControllerWidgetLayout {
    val layoutId = if (doc.id == BuiltinLayouts.XBOX_ID) LayoutId.XBOX else LayoutId.WIDE
    if (safeBounds.width <= 0f || safeBounds.height <= 0f || doc.widgets.isEmpty()) {
        return ControllerWidgetLayout(
            layoutId = layoutId,
            safeBounds = safeBounds,
            hitPadPx = 0f,
            widgets = emptyArray(),
            visuals = emptyArray(),
        )
    }
    val widgets = ArrayList<InputWidget>(doc.widgets.size)
    val visuals = ArrayList<WidgetVisual>(doc.widgets.size)
    for (i in doc.widgets.indices) {
        val singleDoc = doc.copy(widgets = listOf(doc.widgets[i]))
        val built = LayoutTransform.buildFromDocument(singleDoc, safeBounds, defaultHitPadPx = 0f)
        if (built.widgets.isNotEmpty() && built.visuals.isNotEmpty()) {
            widgets.add(built.widgets[0])
            visuals.add(built.visuals[0])
        }
    }
    return ControllerWidgetLayout(
        layoutId = layoutId,
        safeBounds = safeBounds,
        hitPadPx = 0f,
        widgets = widgets.toTypedArray(),
        visuals = visuals.toTypedArray(),
    )
}

fun computeResizedRect(
    startRect: NormalizedRect,
    handle: ResizeHandle,
    dxNorm: Float,
    dyNorm: Float,
    gridStep: Float? = null,
): NormalizedRect {
    val minSize = LayoutValidator.MIN_WIDGET_SIZE
    var left = startRect.x
    var top = startRect.y
    var right = startRect.x + startRect.w
    var bottom = startRect.y + startRect.h

    when (handle) {
        ResizeHandle.TOP_LEFT -> {
            left = (left + dxNorm).coerceIn(0f, right - minSize)
            top = (top + dyNorm).coerceIn(0f, bottom - minSize)
        }
        ResizeHandle.TOP -> {
            top = (top + dyNorm).coerceIn(0f, bottom - minSize)
        }
        ResizeHandle.TOP_RIGHT -> {
            right = (right + dxNorm).coerceIn(left + minSize, 1f)
            top = (top + dyNorm).coerceIn(0f, bottom - minSize)
        }
        ResizeHandle.RIGHT -> {
            right = (right + dxNorm).coerceIn(left + minSize, 1f)
        }
        ResizeHandle.BOTTOM_RIGHT -> {
            right = (right + dxNorm).coerceIn(left + minSize, 1f)
            bottom = (bottom + dyNorm).coerceIn(top + minSize, 1f)
        }
        ResizeHandle.BOTTOM -> {
            bottom = (bottom + dyNorm).coerceIn(top + minSize, 1f)
        }
        ResizeHandle.BOTTOM_LEFT -> {
            left = (left + dxNorm).coerceIn(0f, right - minSize)
            bottom = (bottom + dyNorm).coerceIn(top + minSize, 1f)
        }
        ResizeHandle.LEFT -> {
            left = (left + dxNorm).coerceIn(0f, right - minSize)
        }
    }

    if (gridStep != null && gridStep.isFinite() && gridStep > 0f) {
        when (handle) {
            ResizeHandle.TOP_LEFT -> {
                left = EditorGeometry.snapValue(left, gridStep).coerceIn(0f, right - minSize)
                top = EditorGeometry.snapValue(top, gridStep).coerceIn(0f, bottom - minSize)
            }
            ResizeHandle.TOP -> {
                top = EditorGeometry.snapValue(top, gridStep).coerceIn(0f, bottom - minSize)
            }
            ResizeHandle.TOP_RIGHT -> {
                right = EditorGeometry.snapValue(right, gridStep).coerceIn(left + minSize, 1f)
                top = EditorGeometry.snapValue(top, gridStep).coerceIn(0f, bottom - minSize)
            }
            ResizeHandle.RIGHT -> {
                right = EditorGeometry.snapValue(right, gridStep).coerceIn(left + minSize, 1f)
            }
            ResizeHandle.BOTTOM_RIGHT -> {
                right = EditorGeometry.snapValue(right, gridStep).coerceIn(left + minSize, 1f)
                bottom = EditorGeometry.snapValue(bottom, gridStep).coerceIn(top + minSize, 1f)
            }
            ResizeHandle.BOTTOM -> {
                bottom = EditorGeometry.snapValue(bottom, gridStep).coerceIn(top + minSize, 1f)
            }
            ResizeHandle.BOTTOM_LEFT -> {
                left = EditorGeometry.snapValue(left, gridStep).coerceIn(0f, right - minSize)
                bottom = EditorGeometry.snapValue(bottom, gridStep).coerceIn(top + minSize, 1f)
            }
            ResizeHandle.LEFT -> {
                left = EditorGeometry.snapValue(left, gridStep).coerceIn(0f, right - minSize)
            }
        }
    }

    return EditorGeometry.clampRectToCanvas(
        NormalizedRect(x = left, y = top, w = right - left, h = bottom - top),
        minWidth = minSize,
        minHeight = minSize,
    )
}

fun findFreePlacementRect(
    doc: LayoutDocument,
    type: WidgetType,
    gridStep: Float? = null,
): NormalizedRect {
    val probe = WidgetDefaults.createDefaultWidget(doc, type)
    val defaultRect = probe?.rect() ?: NormalizedRect(0.44f, 0.42f, 0.12f, 0.16f)
    val w = defaultRect.w
    val h = defaultRect.h
    val centerX = (1f - w) * 0.5f
    val centerY = (1f - h) * 0.5f

    val candidates = mutableListOf<NormalizedRect>()
    candidates += EditorGeometry.clampRectToCanvas(NormalizedRect(centerX, centerY, w, h))

    val stepX = max(EDITOR_GRID_STEP, min(w * 0.6f, 0.08f))
    val stepY = max(EDITOR_GRID_STEP, min(h * 0.6f, 0.08f))
    for (ring in 1..10) {
        val ox = ring * stepX
        val oy = ring * stepY
        for (ix in -ring..ring) {
            for (iy in -ring..ring) {
                if (kotlin.math.abs(ix) != ring && kotlin.math.abs(iy) != ring) continue
                val rawX = centerX + ix * stepX
                val rawY = centerY + iy * stepY
                val candidate = NormalizedRect(
                    x = EditorGeometry.snapValue(rawX, gridStep).coerceIn(0f, (1f - w).coerceAtLeast(0f)),
                    y = EditorGeometry.snapValue(rawY, gridStep).coerceIn(0f, (1f - h).coerceAtLeast(0f)),
                    w = w,
                    h = h,
                )
                candidates += EditorGeometry.clampRectToCanvas(candidate)
            }
        }
        if (ox > 0.5f && oy > 0.5f) break
    }

    val existing = doc.widgets.map { it.rect() }
    for (candidate in candidates) {
        if (existing.none { rectsOverlap(candidate, it) }) {
            return candidate
        }
    }
    return EditorGeometry.clampRectToCanvas(
        NormalizedRect(
            x = EditorGeometry.snapValue(centerX, gridStep),
            y = EditorGeometry.snapValue(centerY, gridStep),
            w = w,
            h = h,
        ),
    )
}

private fun rectsOverlap(a: NormalizedRect, b: NormalizedRect): Boolean {
    val ix = min(a.x + a.w, b.x + b.w) - max(a.x, b.x)
    val iy = min(a.y + a.h, b.y + b.h) - max(a.y, b.y)
    return ix > 0.002f && iy > 0.002f
}

fun DrawScope.drawEditorOverlays(
    doc: LayoutDocument,
    selectedWidgetId: String?,
    safeBounds: RectZone,
    showGrid: Boolean,
    gridStep: Float,
    resources: EditorOverlayResources,
) {
    if (safeBounds.width <= 0f || safeBounds.height <= 0f) return

    if (showGrid && gridStep > 0f) {
        var gx = gridStep
        while (gx < 1f - 1e-4f) {
            val px = safeBounds.left + gx * safeBounds.width
            drawLine(
                color = resources.gridColor,
                start = Offset(px, safeBounds.top),
                end = Offset(px, safeBounds.bottom),
                strokeWidth = resources.gridStrokeWidthPx,
            )
            gx += gridStep
        }
        var gy = gridStep
        while (gy < 1f - 1e-4f) {
            val py = safeBounds.top + gy * safeBounds.height
            drawLine(
                color = resources.gridColor,
                start = Offset(safeBounds.left, py),
                end = Offset(safeBounds.right, py),
                strokeWidth = resources.gridStrokeWidthPx,
            )
            gy += gridStep
        }
    }

    val selected = doc.widgets.firstOrNull { it.id == selectedWidgetId } ?: return
    val rect = LayoutTransform.normalizedRectToPixels(selected.x, selected.y, selected.w, selected.h, safeBounds)
    drawRect(
        color = resources.selectionColor,
        topLeft = Offset(rect.left, rect.top),
        size = Size(rect.width, rect.height),
        style = resources.selectionStroke,
    )

    val handles = handlePositionsForRect(rect)
    for (i in handles.indices) {
        val hp = handles[i]
        val center = Offset(hp.x, hp.y)
        drawCircle(
            color = resources.handleFillColor,
            radius = resources.handleRadiusPx,
            center = center,
        )
        drawCircle(
            color = resources.handleBorderColor,
            radius = resources.handleRadiusPx,
            center = center,
            style = resources.handleOutlineStroke,
        )
    }
}
