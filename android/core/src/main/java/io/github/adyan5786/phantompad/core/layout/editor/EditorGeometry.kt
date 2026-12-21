package io.github.adyan5786.phantompad.core.layout.editor

import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.NormalizedRect
import kotlin.math.max
import kotlin.math.round

enum class AlignmentKind {
    LEFT,
    RIGHT,
    TOP,
    BOTTOM,
    CENTER_HORIZONTAL,
    CENTER_VERTICAL,
}

enum class DistributionAxis {
    HORIZONTAL,
    VERTICAL,
}

object EditorGeometry {
    private const val BOUNDS_EPSILON: Float = 1e-5f

    fun snapValue(v: Float, step: Float?): Float {
        if (!v.isFinite() || step == null || !step.isFinite() || step <= 0f) return v
        return (round(v.toDouble() / step.toDouble()) * step.toDouble()).toFloat() + 0f
    }

    fun snapRect(
        rect: NormalizedRect,
        step: Float?,
        minWidth: Float = LayoutValidator.MIN_WIDGET_SIZE,
        minHeight: Float = LayoutValidator.MIN_WIDGET_SIZE,
        clampToCanvas: Boolean = true,
    ): NormalizedRect {
        val effMinW = effectiveMin(minWidth)
        val effMinH = effectiveMin(minHeight)
        val snapped = if (step != null && step.isFinite() && step > 0f) {
            NormalizedRect(
                x = snapValue(rect.x, step),
                y = snapValue(rect.y, step),
                w = snapValue(rect.w, step).let { if (it.isFinite()) max(it, effMinW) else it },
                h = snapValue(rect.h, step).let { if (it.isFinite()) max(it, effMinH) else it },
            )
        } else {
            rect
        }
        return if (clampToCanvas) clampRectToCanvas(snapped, effMinW, effMinH) else snapped
    }

    fun clampRectToCanvas(
        rect: NormalizedRect,
        minWidth: Float = LayoutValidator.MIN_WIDGET_SIZE,
        minHeight: Float = LayoutValidator.MIN_WIDGET_SIZE,
    ): NormalizedRect {
        val effMinW = effectiveMin(minWidth)
        val effMinH = effectiveMin(minHeight)
        val w = if (rect.w.isFinite()) rect.w.coerceIn(effMinW, 1f) else effMinW
        val h = if (rect.h.isFinite()) rect.h.coerceIn(effMinH, 1f) else effMinH
        val x = if (rect.x.isFinite()) rect.x.coerceIn(0f, 1f - w) else 0f
        val y = if (rect.y.isFinite()) rect.y.coerceIn(0f, 1f - h) else 0f
        return NormalizedRect(x = x, y = y, w = w, h = h)
    }

    fun isRectWithinCanvas(
        rect: NormalizedRect,
        minWidth: Float = LayoutValidator.MIN_WIDGET_SIZE,
        minHeight: Float = LayoutValidator.MIN_WIDGET_SIZE,
    ): Boolean {
        val effMinW = effectiveMin(minWidth)
        val effMinH = effectiveMin(minHeight)
        if (!rect.x.isFinite() || !rect.y.isFinite() || !rect.w.isFinite() || !rect.h.isFinite()) return false
        if (rect.x < 0f || rect.y < 0f || rect.x > 1f || rect.y > 1f) return false
        if (rect.w < effMinW || rect.w > 1f || rect.h < effMinH || rect.h > 1f) return false
        return rect.x + rect.w <= 1f + BOUNDS_EPSILON && rect.y + rect.h <= 1f + BOUNDS_EPSILON
    }

    fun alignWidgets(
        doc: LayoutDocument,
        widgetIds: List<String>,
        alignment: AlignmentKind,
    ): EditorCommand.Batch {
        val targets = resolveTargets(doc, widgetIds) ?: return missingIdBatch(doc, widgetIds)
        if (targets.isEmpty()) return EditorCommand.Batch(emptyList())

        val refLeft: Float
        val refRight: Float
        val refTop: Float
        val refBottom: Float
        if (targets.size == 1) {
            refLeft = 0f
            refRight = 1f
            refTop = 0f
            refBottom = 1f
        } else {
            refLeft = targets.minOf { it.x }
            refRight = targets.maxOf { it.x + it.w }
            refTop = targets.minOf { it.y }
            refBottom = targets.maxOf { it.y + it.h }
        }
        val refCenterX = (refLeft + refRight) * 0.5f
        val refCenterY = (refTop + refBottom) * 0.5f

        val moves = targets.map { w ->
            val maxW = (1f - w.w).coerceAtLeast(0f)
            val maxH = (1f - w.h).coerceAtLeast(0f)
            val nx = when (alignment) {
                AlignmentKind.LEFT -> refLeft
                AlignmentKind.RIGHT -> refRight - w.w
                AlignmentKind.CENTER_HORIZONTAL -> refCenterX - w.w * 0.5f
                AlignmentKind.TOP, AlignmentKind.BOTTOM, AlignmentKind.CENTER_VERTICAL -> w.x
            }.coerceIn(0f, maxW)
            val ny = when (alignment) {
                AlignmentKind.TOP -> refTop
                AlignmentKind.BOTTOM -> refBottom - w.h
                AlignmentKind.CENTER_VERTICAL -> refCenterY - w.h * 0.5f
                AlignmentKind.LEFT, AlignmentKind.RIGHT, AlignmentKind.CENTER_HORIZONTAL -> w.y
            }.coerceIn(0f, maxH)
            EditorCommand.MoveWidget(widgetId = w.id, x = nx, y = ny)
        }
        return EditorCommand.Batch(moves)
    }

    fun alignLeft(doc: LayoutDocument, widgetIds: List<String>): EditorCommand.Batch =
        alignWidgets(doc, widgetIds, AlignmentKind.LEFT)

    fun alignRight(doc: LayoutDocument, widgetIds: List<String>): EditorCommand.Batch =
        alignWidgets(doc, widgetIds, AlignmentKind.RIGHT)

    fun alignTop(doc: LayoutDocument, widgetIds: List<String>): EditorCommand.Batch =
        alignWidgets(doc, widgetIds, AlignmentKind.TOP)

    fun alignBottom(doc: LayoutDocument, widgetIds: List<String>): EditorCommand.Batch =
        alignWidgets(doc, widgetIds, AlignmentKind.BOTTOM)

    fun alignCenterHorizontal(doc: LayoutDocument, widgetIds: List<String>): EditorCommand.Batch =
        alignWidgets(doc, widgetIds, AlignmentKind.CENTER_HORIZONTAL)

    fun alignCenterVertical(doc: LayoutDocument, widgetIds: List<String>): EditorCommand.Batch =
        alignWidgets(doc, widgetIds, AlignmentKind.CENTER_VERTICAL)

    fun distributeWidgets(
        doc: LayoutDocument,
        widgetIds: List<String>,
        axis: DistributionAxis,
    ): EditorCommand.Batch {
        val targets = resolveTargets(doc, widgetIds) ?: return missingIdBatch(doc, widgetIds)
        if (targets.size < 3) return EditorCommand.Batch(emptyList())

        val horizontal = axis == DistributionAxis.HORIZONTAL
        val sorted = targets.sortedBy { if (horizontal) it.x + it.w * 0.5f else it.y + it.h * 0.5f }
        val minEdge = sorted.minOf { if (horizontal) it.x else it.y }
        val maxEdge = sorted.maxOf { if (horizontal) it.x + it.w else it.y + it.h }
        val span = maxEdge - minEdge
        val totalSize = sorted.sumOf { (if (horizontal) it.w else it.h).toDouble() }.toFloat()

        val moves = ArrayList<EditorCommand>(sorted.size)
        if (totalSize <= span) {
            val gap = (span - totalSize) / (sorted.size - 1)
            var cursor = minEdge
            for (w in sorted) {
                val maxPos = (1f - if (horizontal) w.w else w.h).coerceAtLeast(0f)
                val pos = cursor.coerceIn(0f, maxPos)
                moves.add(
                    if (horizontal) {
                        EditorCommand.MoveWidget(w.id, x = pos, y = w.y)
                    } else {
                        EditorCommand.MoveWidget(w.id, x = w.x, y = pos)
                    },
                )
                cursor += (if (horizontal) w.w else w.h) + gap
            }
        } else {
            val firstCenter = if (horizontal) sorted.first().let { it.x + it.w * 0.5f } else sorted.first().let { it.y + it.h * 0.5f }
            val lastCenter = if (horizontal) sorted.last().let { it.x + it.w * 0.5f } else sorted.last().let { it.y + it.h * 0.5f }
            val step = (lastCenter - firstCenter) / (sorted.size - 1)
            for (i in sorted.indices) {
                val w = sorted[i]
                val size = if (horizontal) w.w else w.h
                val center = firstCenter + step * i
                val pos = (center - size * 0.5f).coerceIn(0f, (1f - size).coerceAtLeast(0f))
                moves.add(
                    if (horizontal) {
                        EditorCommand.MoveWidget(w.id, x = pos, y = w.y)
                    } else {
                        EditorCommand.MoveWidget(w.id, x = w.x, y = pos)
                    },
                )
            }
        }
        return EditorCommand.Batch(moves)
    }

    fun distributeHorizontal(doc: LayoutDocument, widgetIds: List<String>): EditorCommand.Batch =
        distributeWidgets(doc, widgetIds, DistributionAxis.HORIZONTAL)

    fun distributeVertical(doc: LayoutDocument, widgetIds: List<String>): EditorCommand.Batch =
        distributeWidgets(doc, widgetIds, DistributionAxis.VERTICAL)

    private fun effectiveMin(value: Float): Float =
        if (value.isFinite()) max(value, LayoutValidator.MIN_WIDGET_SIZE).coerceAtMost(1f) else LayoutValidator.MIN_WIDGET_SIZE

    private fun resolveTargets(doc: LayoutDocument, widgetIds: List<String>): List<LayoutWidget>? {
        val byId = doc.widgets.associateBy { it.id }
        val seen = LinkedHashSet<String>(widgetIds.size)
        val out = ArrayList<LayoutWidget>(widgetIds.size)
        for (id in widgetIds) {
            if (!seen.add(id)) continue
            val widget = byId[id] ?: return null
            out.add(widget)
        }
        return out
    }

    private fun missingIdBatch(doc: LayoutDocument, widgetIds: List<String>): EditorCommand.Batch {
        val existing = doc.widgets.mapTo(HashSet()) { it.id }
        val missing = widgetIds.firstOrNull { it !in existing } ?: ""
        return EditorCommand.Batch(listOf(EditorCommand.MoveWidget(widgetId = missing, x = 0f, y = 0f)))
    }
}

fun snapValue(v: Float, step: Float?): Float = EditorGeometry.snapValue(v, step)

fun snapRect(
    rect: NormalizedRect,
    step: Float?,
    minWidth: Float = LayoutValidator.MIN_WIDGET_SIZE,
    minHeight: Float = LayoutValidator.MIN_WIDGET_SIZE,
    clampToCanvas: Boolean = true,
): NormalizedRect = EditorGeometry.snapRect(rect, step, minWidth, minHeight, clampToCanvas)

fun clampRectToCanvas(
    rect: NormalizedRect,
    minWidth: Float = LayoutValidator.MIN_WIDGET_SIZE,
    minHeight: Float = LayoutValidator.MIN_WIDGET_SIZE,
): NormalizedRect = EditorGeometry.clampRectToCanvas(rect, minWidth, minHeight)

fun isRectWithinCanvas(
    rect: NormalizedRect,
    minWidth: Float = LayoutValidator.MIN_WIDGET_SIZE,
    minHeight: Float = LayoutValidator.MIN_WIDGET_SIZE,
): Boolean = EditorGeometry.isRectWithinCanvas(rect, minWidth, minHeight)
