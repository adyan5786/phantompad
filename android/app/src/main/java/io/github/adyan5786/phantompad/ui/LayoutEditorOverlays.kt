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
import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickSpec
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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

const val EDITOR_GRID_STEP: Float = 0.025f
const val EDITOR_HANDLE_TOUCH_DP: Float = 48f
const val EDITOR_MIN_EDGE_HANDLE_WIDTH_DP: Float = 100f
const val EDITOR_MIN_EDGE_HANDLE_HEIGHT_DP: Float = 72f
const val EDITOR_HANDLE_OUTSET_DP: Float = 6f
private const val INNER_MOVE_FRACTION: Float = 0.56f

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
    val centerlineStrokeWidthPx: Float = (gridStrokeWidthPx * 1.75f).coerceAtLeast(1.75f)
    val centerTickLenPx: Float = (8f * densityPx).coerceAtLeast(6f)
    val selectionStroke: Stroke = Stroke(
        width = (2f * densityPx).coerceAtLeast(2f),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * densityPx, 4f * densityPx), 0f),
    )
    val touchZoneStroke: Stroke = Stroke(
        width = (1.5f * densityPx).coerceAtLeast(1.5f),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * densityPx, 4f * densityPx), 0f),
    )
    val handleRadiusPx: Float = (5.5f * densityPx).coerceAtLeast(5f)
    val touchZoneHandleHalfPx: Float = (5.5f * densityPx).coerceAtLeast(5f)
    val handleOutsetPx: Float = EDITOR_HANDLE_OUTSET_DP * densityPx
    val minEdgeHandleWidthPx: Float = EDITOR_MIN_EDGE_HANDLE_WIDTH_DP * densityPx
    val minEdgeHandleHeightPx: Float = EDITOR_MIN_EDGE_HANDLE_HEIGHT_DP * densityPx
    val handleTouchRadiusPx: Float = (EDITOR_HANDLE_TOUCH_DP * 0.5f) * densityPx
    val handleOutlineStroke: Stroke = Stroke(width = (1.5f * densityPx).coerceAtLeast(1.5f))
    val gridColor: Color = Color(0x2EEDEBE6)
    val centerlineColor: Color = Color(0x52EDEBE6)
    val selectionColor: Color = DesignColors.Accent
    val touchZoneColor: Color = DesignColors.Warning
    val handleFillColor: Color = DesignColors.TextPrimary
    val handleBorderColor: Color = DesignColors.Accent
}

fun handlePositionsForRect(
    rect: RectZone,
    safeBounds: RectZone? = null,
    outsetPx: Float = 0f,
    minEdgeWidthPx: Float = 0f,
    minEdgeHeightPx: Float = 0f,
    handleRadiusPx: Float = 0f,
): List<HandlePosition> {
    val l = rect.left - outsetPx
    val r = rect.right + outsetPx
    val t = rect.top - outsetPx
    val b = rect.bottom + outsetPx
    val cx = (rect.left + rect.right) * 0.5f
    val cy = (rect.top + rect.bottom) * 0.5f

    fun clampX(x: Float): Float =
        if (safeBounds != null && safeBounds.width > handleRadiusPx * 2f) {
            x.coerceIn(safeBounds.left + handleRadiusPx, safeBounds.right - handleRadiusPx)
        } else {
            x
        }

    fun clampY(y: Float): Float =
        if (safeBounds != null && safeBounds.height > handleRadiusPx * 2f) {
            y.coerceIn(safeBounds.top + handleRadiusPx, safeBounds.bottom - handleRadiusPx)
        } else {
            y
        }

    val result = ArrayList<HandlePosition>(8)
    result.add(HandlePosition(ResizeHandle.TOP_LEFT, clampX(l), clampY(t)))
    if (rect.width >= minEdgeWidthPx) {
        result.add(HandlePosition(ResizeHandle.TOP, clampX(cx), clampY(t)))
    }
    result.add(HandlePosition(ResizeHandle.TOP_RIGHT, clampX(r), clampY(t)))
    if (rect.height >= minEdgeHeightPx) {
        result.add(HandlePosition(ResizeHandle.RIGHT, clampX(r), clampY(cy)))
    }
    result.add(HandlePosition(ResizeHandle.BOTTOM_RIGHT, clampX(r), clampY(b)))
    if (rect.width >= minEdgeWidthPx) {
        result.add(HandlePosition(ResizeHandle.BOTTOM, clampX(cx), clampY(b)))
    }
    result.add(HandlePosition(ResizeHandle.BOTTOM_LEFT, clampX(l), clampY(b)))
    if (rect.height >= minEdgeHeightPx) {
        result.add(HandlePosition(ResizeHandle.LEFT, clampX(l), clampY(cy)))
    }
    return result
}

fun hitTestResizeHandle(
    px: Float,
    py: Float,
    widgetRect: RectZone,
    touchRadiusPx: Float,
    safeBounds: RectZone? = null,
    outsetPx: Float = 0f,
    minEdgeWidthPx: Float = 0f,
    minEdgeHeightPx: Float = 0f,
    handleRadiusPx: Float = 0f,
): ResizeHandle? {
    val cx = (widgetRect.left + widgetRect.right) * 0.5f
    val cy = (widgetRect.top + widgetRect.bottom) * 0.5f
    val halfInnerW = widgetRect.width * INNER_MOVE_FRACTION * 0.5f
    val halfInnerH = widgetRect.height * INNER_MOVE_FRACTION * 0.5f
    if (abs(px - cx) <= halfInnerW && abs(py - cy) <= halfInnerH) {
        return null
    }

    val positions = handlePositionsForRect(
        rect = widgetRect,
        safeBounds = safeBounds,
        outsetPx = outsetPx,
        minEdgeWidthPx = minEdgeWidthPx,
        minEdgeHeightPx = minEdgeHeightPx,
        handleRadiusPx = handleRadiusPx,
    )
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
    if (best != null) {
        val insideWidget = px >= widgetRect.left && px <= widgetRect.right &&
            py >= widgetRect.top && py <= widgetRect.bottom
        if (insideWidget && hypot(px - cx, py - cy) < bestDist) {
            return null
        }
    }
    return best
}

fun stickTouchZonePixels(
    widget: LayoutWidget,
    safeBounds: RectZone,
): RectZone? {
    if (widget.type != WidgetType.STICK) return null
    if (safeBounds.width <= 0f || safeBounds.height <= 0f) return null
    val opts = widget.stickOptions ?: return null
    opts.touchZone?.let { tz ->
        return LayoutTransform.normalizedRectToPixels(tz.x, tz.y, tz.w, tz.h, safeBounds)
    }
    val baseRect = LayoutTransform.normalizedRectToPixels(widget.x, widget.y, widget.w, widget.h, safeBounds)
    val circle = LayoutTransform.inscribedCircle(baseRect, safeBounds)
    val raw = if (opts.originMode == StickOriginMode.FIXED) {
        StickSpec.fixedHitZone(circle.cx, circle.cy, circle.radius, safeBounds)
    } else {
        StickSpec.defaultTouchZone(circle.cx, circle.cy, circle.radius)
    }
    return RectZone(
        left = raw.left.coerceIn(safeBounds.left, safeBounds.right),
        top = raw.top.coerceIn(safeBounds.top, safeBounds.bottom),
        right = raw.right.coerceIn(safeBounds.left, safeBounds.right),
        bottom = raw.bottom.coerceIn(safeBounds.top, safeBounds.bottom),
    )
}

fun pixelRectToNormalized(rect: RectZone, safeBounds: RectZone): NormalizedRect {
    if (safeBounds.width <= 0f || safeBounds.height <= 0f) {
        return NormalizedRect(0f, 0f, LayoutValidator.MIN_WIDGET_SIZE, LayoutValidator.MIN_WIDGET_SIZE)
    }
    val x = (rect.left - safeBounds.left) / safeBounds.width
    val y = (rect.top - safeBounds.top) / safeBounds.height
    val w = rect.width / safeBounds.width
    val h = rect.height / safeBounds.height
    return EditorGeometry.clampRectToCanvas(NormalizedRect(x, y, w, h))
}

fun hitTestStickTouchZoneHandle(
    px: Float,
    py: Float,
    zoneRect: RectZone,
    touchRadiusPx: Float,
    safeBounds: RectZone? = null,
    minEdgeWidthPx: Float = 0f,
    minEdgeHeightPx: Float = 0f,
    handleRadiusPx: Float = 0f,
): ResizeHandle? {
    val positions = handlePositionsForRect(
        rect = zoneRect,
        safeBounds = safeBounds,
        outsetPx = 0f,
        minEdgeWidthPx = minEdgeWidthPx,
        minEdgeHeightPx = minEdgeHeightPx,
        handleRadiusPx = handleRadiusPx,
    )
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
                if (abs(ix) != ring && abs(iy) != ring) continue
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
    showHitboxes: Boolean,
    gridStep: Float,
    resources: EditorOverlayResources,
) {
    if (safeBounds.width <= 0f || safeBounds.height <= 0f) return

    if (showGrid && gridStep > 0f) {
        var gx = gridStep
        while (gx < 1f - 1e-4f) {
            if (abs(gx - 0.5f) > 1e-4f) {
                val px = safeBounds.left + gx * safeBounds.width
                drawLine(
                    color = resources.gridColor,
                    start = Offset(px, safeBounds.top),
                    end = Offset(px, safeBounds.bottom),
                    strokeWidth = resources.gridStrokeWidthPx,
                )
            }
            gx += gridStep
        }
        var gy = gridStep
        while (gy < 1f - 1e-4f) {
            if (abs(gy - 0.5f) > 1e-4f) {
                val py = safeBounds.top + gy * safeBounds.height
                drawLine(
                    color = resources.gridColor,
                    start = Offset(safeBounds.left, py),
                    end = Offset(safeBounds.right, py),
                    strokeWidth = resources.gridStrokeWidthPx,
                )
            }
            gy += gridStep
        }
        val midX = safeBounds.left + safeBounds.width * 0.5f
        val midY = safeBounds.top + safeBounds.height * 0.5f
        val tick = resources.centerTickLenPx
        drawLine(
            color = resources.centerlineColor,
            start = Offset(midX, safeBounds.top),
            end = Offset(midX, safeBounds.bottom),
            strokeWidth = resources.centerlineStrokeWidthPx,
        )
        drawLine(
            color = resources.centerlineColor,
            start = Offset(safeBounds.left, midY),
            end = Offset(safeBounds.right, midY),
            strokeWidth = resources.centerlineStrokeWidthPx,
        )
        drawLine(resources.centerlineColor, Offset(midX, safeBounds.top), Offset(midX, safeBounds.top + tick), resources.centerlineStrokeWidthPx)
        drawLine(resources.centerlineColor, Offset(midX, safeBounds.bottom - tick), Offset(midX, safeBounds.bottom), resources.centerlineStrokeWidthPx)
        drawLine(resources.centerlineColor, Offset(safeBounds.left, midY), Offset(safeBounds.left + tick, midY), resources.centerlineStrokeWidthPx)
        drawLine(resources.centerlineColor, Offset(safeBounds.right - tick, midY), Offset(safeBounds.right, midY), resources.centerlineStrokeWidthPx)
    }

    val selected = doc.widgets.firstOrNull { it.id == selectedWidgetId } ?: return
    val rect = LayoutTransform.normalizedRectToPixels(selected.x, selected.y, selected.w, selected.h, safeBounds)

    if (showHitboxes && selected.type == WidgetType.STICK) {
        val zone = stickTouchZonePixels(selected, safeBounds)
        if (zone != null) {
            drawRect(
                color = resources.touchZoneColor,
                topLeft = Offset(zone.left, zone.top),
                size = Size(zone.width, zone.height),
                style = resources.touchZoneStroke,
            )
            val tzHandles = handlePositionsForRect(
                rect = zone,
                safeBounds = safeBounds,
                outsetPx = 0f,
                minEdgeWidthPx = resources.minEdgeHandleWidthPx,
                minEdgeHeightPx = resources.minEdgeHandleHeightPx,
                handleRadiusPx = resources.touchZoneHandleHalfPx,
            )
            val half = resources.touchZoneHandleHalfPx
            val sqSize = Size(half * 2f, half * 2f)
            for (i in tzHandles.indices) {
                val hp = tzHandles[i]
                val tl = Offset(hp.x - half, hp.y - half)
                drawRect(color = resources.touchZoneColor, topLeft = tl, size = sqSize)
                drawRect(color = DesignColors.ControllerBg, topLeft = tl, size = sqSize, style = resources.handleOutlineStroke)
            }
        }
    }

    drawRect(
        color = resources.selectionColor,
        topLeft = Offset(rect.left, rect.top),
        size = Size(rect.width, rect.height),
        style = resources.selectionStroke,
    )

    val handles = handlePositionsForRect(
        rect = rect,
        safeBounds = safeBounds,
        outsetPx = resources.handleOutsetPx,
        minEdgeWidthPx = resources.minEdgeHandleWidthPx,
        minEdgeHeightPx = resources.minEdgeHandleHeightPx,
        handleRadiusPx = resources.handleRadiusPx,
    )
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
