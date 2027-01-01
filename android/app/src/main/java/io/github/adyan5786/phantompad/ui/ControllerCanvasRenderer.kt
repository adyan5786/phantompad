package io.github.adyan5786.phantompad.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import io.github.adyan5786.phantompad.core.input.CircleZone
import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.input.SliderAxis
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.StickWidget
import io.github.adyan5786.phantompad.core.input.TouchpadWidget
import io.github.adyan5786.phantompad.core.input.TriggerMode
import io.github.adyan5786.phantompad.core.input.TriggerSpec
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.input.TriggerWidget
import io.github.adyan5786.phantompad.core.input.WidgetColorRole
import io.github.adyan5786.phantompad.core.input.WidgetVisual
import io.github.adyan5786.phantompad.core.input.WidgetVisualKind
import io.github.adyan5786.phantompad.core.pad.PadButtons
import kotlin.math.min

object DesignColors {
    val Bg = Color(0xFF101112)
    val ControllerBg = Color(0xFF000000)
    val HudBg = Color(0x990A0A0B)
    val Surface = Color(0xFF17181A)
    val SurfaceRaised = Color(0xFF1F2124)
    val Outline = Color(0xFF2C2E32)
    val Accent = Color(0xFFDC2626)
    val OnAccent = Color(0xFFFFFFFF)
    val TextPrimary = Color(0xFFEDEBE6)
    val TextSecondary = Color(0xFFA29F98)
    val TextMuted = Color(0xFF85827C)
    val Success = Color(0xFF86C58A)
    val Warning = Color(0xFFE3AD45)
    val ErrorText = Color(0xFFFF8A84)

    val AbxyA = Color(0xFF43A047)
    val AbxyB = Color(0xFFE53935)
    val AbxyX = Color(0xFF1E88E5)
    val AbxyY = Color(0xFFFDD835)
    val Magenta = Color(0xFFEC407A)
    val Indigo = Color(0xFF5C6BC0)
}

class CanvasDrawResources(densityPx: Float) {
    val cornerRadiusPx: Float = 12f * densityPx
    val dpadArmCornerPx: Float = 6f * densityPx
    val iconStrokeWidthPx: Float = (2.2f * densityPx).coerceAtLeast(2f)
    val iconPath: Path = Path()
    val triggerClipPath: android.graphics.Path = android.graphics.Path()
    val triggerClipRect: android.graphics.RectF = android.graphics.RectF()
    val outlineStroke: Stroke = Stroke(width = (1f * densityPx).coerceAtLeast(1f))
    val activeOutlineStroke: Stroke = Stroke(width = (2f * densityPx).coerceAtLeast(2f))
    val deadzoneStroke: Stroke = Stroke(width = (1f * densityPx).coerceAtLeast(1f))
    val hitboxStroke: Stroke = Stroke(
        width = (1.5f * densityPx).coerceAtLeast(1.5f),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * densityPx, 4f * densityPx), 0f),
    )

    val labelPaint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DesignColors.TextPrimary.toArgb()
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    val activeLabelPaint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DesignColors.OnAccent.toArgb()
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
}

fun DrawScope.drawControllerWidgets(
    layout: ControllerWidgetLayout,
    processor: MultiTouchProcessor,
    resources: CanvasDrawResources,
    showHitboxes: Boolean,
    isTiltActive: Boolean = processor.isTiltActive,
) {
    drawRect(color = DesignColors.ControllerBg)
    val visuals = layout.visuals
    val widgets = layout.widgets
    val buttons = processor.buttons

    for (i in visuals.indices) {
        val v = visuals[i]
        when (v.kind) {
            WidgetVisualKind.BUTTON_RECT,
            WidgetVisualKind.TRIGGER,
            -> {
                val r = v.shape as? RectZone ?: continue
                val isTrigger = v.kind == WidgetVisualKind.TRIGGER
                val triggerSpec = if (isTrigger) (widgets.getOrNull(i) as? TriggerWidget)?.spec else null
                val isSliderTrigger = triggerSpec?.mode == TriggerMode.SLIDER
                val locked = isTrigger && processor.isTriggerLocked(i)
                val liveTriggerValue = if (isTrigger) processor.triggerValue(i) else 0
                val pressed = if (isTrigger) {
                    if (isSliderTrigger) {
                        liveTriggerValue > 0
                    } else {
                        locked || liveTriggerValue > 0 ||
                            (v.triggerTarget == TriggerTarget.LEFT && processor.leftTrigger > 0) ||
                            (v.triggerTarget == TriggerTarget.RIGHT && processor.rightTrigger > 0)
                    }
                } else {
                    (v.isTiltControl && isTiltActive) ||
                        (v.buttonMask != PadButtons.NONE && (buttons and v.buttonMask) != 0) ||
                        processor.isWidgetPressed(i)
                }
                val maxLabelSizePx = if (isTrigger) {
                    computeTriggerGroupTextSizePx(visuals, r, resources.labelPaint)
                } else {
                    0f
                }
                val colorRole = if (v.isTiltControl) {
                    if (isTiltActive) WidgetColorRole.ACCENT else WidgetColorRole.NEUTRAL
                } else {
                    processor.widgetColorRole(v)
                }
                val label = if (v.isTiltControl) {
                    if (isTiltActive) "TILT ON" else "TILT OFF"
                } else {
                    processor.widgetDisplayLabel(v)
                }
                drawFlatRectWidget(
                    rect = r,
                    label = label,
                    iconId = v.iconId,
                    role = colorRole,
                    pressed = pressed,
                    opacity = v.opacity,
                    res = resources,
                    maxTextSizePx = maxLabelSizePx,
                    locked = locked,
                    triggerSpec = triggerSpec,
                    triggerValue = liveTriggerValue,
                )
            }

            WidgetVisualKind.BUTTON_ROUND -> {
                val c = v.shape as? CircleZone ?: continue
                val pressed = (v.isTiltControl && isTiltActive) ||
                    (v.buttonMask != PadButtons.NONE && (buttons and v.buttonMask) != 0) ||
                    processor.isWidgetPressed(i)
                val colorRole = if (v.isTiltControl) {
                    if (isTiltActive) WidgetColorRole.ACCENT else WidgetColorRole.NEUTRAL
                } else {
                    processor.widgetColorRole(v)
                }
                val label = if (v.isTiltControl) {
                    if (isTiltActive) "TILT ON" else "TILT OFF"
                } else {
                    processor.widgetDisplayLabel(v)
                }
                drawFlatRoundButton(c, label, v.iconId, colorRole, pressed, v.opacity, resources)
            }

            WidgetVisualKind.STICK -> {
                val c = v.shape as? CircleZone ?: continue
                val isLeft = v.stickTarget == StickTarget.LEFT
                val engaged = if (isLeft) processor.leftStickEngaged else processor.rightStickEngaged
                val baseX = if (isLeft) processor.leftStickBaseX else processor.rightStickBaseX
                val baseY = if (isLeft) processor.leftStickBaseY else processor.rightStickBaseY
                val axisX = if (isLeft) processor.leftX else processor.rightX
                val axisY = if (isLeft) processor.leftY else processor.rightY
                val dz = (widgets.getOrNull(i) as? StickWidget)?.spec?.deadzone ?: 0.10f
                drawFlatStick(baseX, baseY, c.radius, dz, axisX, axisY, engaged, v.label, v.colorRole, v.opacity, resources)
            }

            WidgetVisualKind.DPAD_CROSS -> {
                val c = v.shape as? CircleZone ?: continue
                drawFlatDpad(c.cx, c.cy, c.radius, buttons, v.opacity, resources)
            }

            WidgetVisualKind.TOUCHPAD -> {
                val r = v.shape as? RectZone ?: continue
                val pressed = processor.isWidgetPressed(i)
                drawFlatTouchpad(r, v.label, pressed, v.opacity, resources)
            }
        }
    }

    if (showHitboxes) {
        for (i in widgets.indices) {
            when (val hit = widgets[i].hitShape) {
                is RectZone -> drawRect(
                    color = DesignColors.Warning,
                    topLeft = Offset(hit.left, hit.top),
                    size = Size(hit.width, hit.height),
                    style = resources.hitboxStroke,
                )
                is CircleZone -> drawCircle(
                    color = DesignColors.Warning,
                    radius = hit.radius,
                    center = Offset(hit.cx, hit.cy),
                    style = resources.hitboxStroke,
                )
            }
        }
    }
}

private fun abxyColor(role: WidgetColorRole): Color = when (role) {
    WidgetColorRole.ABXY_A -> DesignColors.AbxyA
    WidgetColorRole.ABXY_B -> DesignColors.AbxyB
    WidgetColorRole.ABXY_X -> DesignColors.AbxyX
    WidgetColorRole.ABXY_Y -> DesignColors.AbxyY
    WidgetColorRole.MAGENTA -> DesignColors.Magenta
    WidgetColorRole.INDIGO -> DesignColors.Indigo
    else -> DesignColors.Accent
}

internal fun fitLabelTextSizePx(baseSizePx: Float, maxWidthPx: Float, measuredWidthPx: Float): Float =
    if (measuredWidthPx > maxWidthPx && measuredWidthPx > 0f && maxWidthPx > 0f) {
        baseSizePx * (maxWidthPx / measuredWidthPx)
    } else {
        baseSizePx
    }

internal fun sliderFillRect(rect: RectZone, axis: SliderAxis, value: Int): RectZone? {
    val clamped = value.coerceIn(0, 255)
    if (clamped == 0 || rect.width <= 0f || rect.height <= 0f) return null
    val frac = clamped.toFloat() / 255f
    return when (axis) {
        SliderAxis.HORIZONTAL_RIGHT -> RectZone(rect.left, rect.top, rect.left + rect.width * frac, rect.bottom)
        SliderAxis.HORIZONTAL_LEFT -> RectZone(rect.right - rect.width * frac, rect.top, rect.right, rect.bottom)
        SliderAxis.VERTICAL_DOWN -> RectZone(rect.left, rect.top, rect.right, rect.top + rect.height * frac)
        SliderAxis.VERTICAL_UP -> RectZone(rect.left, rect.bottom - rect.height * frac, rect.right, rect.bottom)
    }
}

private fun fittedRectLabelSizePx(rect: RectZone, label: String, paint: Paint): Float {
    val maxTextWidth = rect.width * 0.78f
    val baseSize = rect.height * 0.38f
    paint.textSize = baseSize
    return fitLabelTextSizePx(baseSize, maxTextWidth, paint.measureText(label))
}

private fun fittedRoundLabelSizePx(radius: Float, label: String, paint: Paint): Float {
    val maxTextWidth = radius * 1.56f
    val baseSize = radius * 0.85f
    paint.textSize = baseSize
    return fitLabelTextSizePx(baseSize, maxTextWidth, paint.measureText(label))
}

private fun computeTriggerGroupTextSizePx(
    visuals: Array<WidgetVisual>,
    targetRect: RectZone,
    paint: Paint,
): Float {
    var minSize = Float.MAX_VALUE
    var count = 0
    for (i in visuals.indices) {
        val other = visuals[i]
        if (other.kind != WidgetVisualKind.TRIGGER || other.label.isEmpty()) continue
        val or = other.shape as? RectZone ?: continue
        if (kotlin.math.abs(or.width - targetRect.width) <= 1f &&
            kotlin.math.abs(or.height - targetRect.height) <= 1f
        ) {
            val size = fittedRectLabelSizePx(or, other.label, paint)
            if (size < minSize) minSize = size
            count++
        }
    }
    return if (count >= 2 && minSize < Float.MAX_VALUE) minSize else 0f
}

private fun DrawScope.drawFlatRectWidget(
    rect: RectZone,
    label: String,
    iconId: String?,
    role: WidgetColorRole,
    pressed: Boolean,
    opacity: Float,
    res: CanvasDrawResources,
    maxTextSizePx: Float = 0f,
    locked: Boolean = false,
    triggerSpec: TriggerSpec? = null,
    triggerValue: Int = 0,
) {
    val alpha = opacity.coerceIn(0f, 1f)
    val accent = abxyColor(role)
    val isSlider = triggerSpec?.mode == TriggerMode.SLIDER
    val fillColor = if (pressed && !isSlider) accent else DesignColors.Surface
    val borderColor = if (role == WidgetColorRole.NEUTRAL && !pressed && !locked) DesignColors.Outline else accent
    val w = rect.width
    val h = rect.height
    val corner = min(res.cornerRadiusPx, min(w, h) * 0.4f)
    val cr = CornerRadius(corner, corner)
    drawRoundRect(
        color = if (alpha < 1f) fillColor.copy(alpha = fillColor.alpha * alpha) else fillColor,
        topLeft = Offset(rect.left, rect.top),
        size = Size(w, h),
        cornerRadius = cr,
    )
    if (isSlider && triggerValue > 0) {
        val fillFrac = (triggerValue.coerceIn(0, 255).toFloat() / 255f)
        val fillLeft: Float
        val fillTop: Float
        val fillW: Float
        val fillH: Float
        when (triggerSpec!!.axis) {
            SliderAxis.HORIZONTAL_RIGHT -> {
                fillLeft = rect.left
                fillTop = rect.top
                fillW = w * fillFrac
                fillH = h
            }
            SliderAxis.HORIZONTAL_LEFT -> {
                fillW = w * fillFrac
                fillH = h
                fillLeft = rect.right - fillW
                fillTop = rect.top
            }
            SliderAxis.VERTICAL_DOWN -> {
                fillLeft = rect.left
                fillTop = rect.top
                fillW = w
                fillH = h * fillFrac
            }
            SliderAxis.VERTICAL_UP -> {
                fillW = w
                fillH = h * fillFrac
                fillLeft = rect.left
                fillTop = rect.bottom - fillH
            }
        }
        val nc = drawContext.canvas.nativeCanvas
        res.triggerClipRect.set(rect.left, rect.top, rect.right, rect.bottom)
        res.triggerClipPath.rewind()
        res.triggerClipPath.addRoundRect(
            res.triggerClipRect,
            corner,
            corner,
            android.graphics.Path.Direction.CW,
        )
        nc.save()
        nc.clipPath(res.triggerClipPath)
        drawRect(
            color = if (alpha < 1f) accent.copy(alpha = accent.alpha * alpha) else accent,
            topLeft = Offset(fillLeft, fillTop),
            size = Size(fillW, fillH),
        )
        nc.restore()
    }
    drawRoundRect(
        color = if (alpha < 1f) borderColor.copy(alpha = borderColor.alpha * alpha) else borderColor,
        topLeft = Offset(rect.left, rect.top),
        size = Size(w, h),
        cornerRadius = cr,
        style = if (pressed || locked) res.activeOutlineStroke else res.outlineStroke,
    )
    if (locked) {
        val pipR = min(w, h) * 0.08f
        val pipInset = kotlin.math.max(pipR * 2.2f, corner * 0.45f + pipR)
        val pipColor = DesignColors.OnAccent.let { if (alpha < 1f) it.copy(alpha = it.alpha * alpha) else it }
        drawCircle(
            color = pipColor,
            radius = pipR,
            center = Offset(rect.right - pipInset, rect.top + pipInset),
        )
    }
    if (ControllerIcons.isVectorIcon(iconId)) {
        val iconColor = (if (pressed) DesignColors.OnAccent else DesignColors.TextPrimary)
            .let { if (alpha < 1f) it.copy(alpha = it.alpha * alpha) else it }
        ControllerIcons.drawIcon(
            scope = this,
            iconId = iconId!!,
            cx = (rect.left + rect.right) * 0.5f,
            cy = (rect.top + rect.bottom) * 0.5f,
            radiusPx = min(w, h) * 0.28f,
            color = iconColor,
            strokeWidthPx = res.iconStrokeWidthPx,
            reusablePath = res.iconPath,
        )
    } else if (label.isNotEmpty()) {
        val paint = if (pressed) res.activeLabelPaint else res.labelPaint
        val fittedSize = fittedRectLabelSizePx(rect, label, paint)
        val finalSize = if (maxTextSizePx > 0f && maxTextSizePx < fittedSize) maxTextSizePx else fittedSize
        drawCenteredLabel(
            text = label,
            cx = (rect.left + rect.right) * 0.5f,
            cy = (rect.top + rect.bottom) * 0.5f,
            textSizePx = finalSize,
            alpha = alpha,
            paint = paint,
        )
    }
}

private fun DrawScope.drawFlatRoundButton(
    circle: CircleZone,
    label: String,
    iconId: String?,
    role: WidgetColorRole,
    pressed: Boolean,
    opacity: Float,
    res: CanvasDrawResources,
) {
    val alpha = opacity.coerceIn(0f, 1f)
    val accent = abxyColor(role)
    val ringColor = if (role == WidgetColorRole.NEUTRAL && !pressed) {
        DesignColors.Outline
    } else {
        accent
    }
    val center = Offset(circle.cx, circle.cy)
    drawCircle(
        color = (if (pressed) accent else DesignColors.Surface).let { if (alpha < 1f) it.copy(alpha = it.alpha * alpha) else it },
        radius = circle.radius,
        center = center,
    )
    drawCircle(
        color = if (alpha < 1f) ringColor.copy(alpha = ringColor.alpha * alpha) else ringColor,
        radius = circle.radius,
        center = center,
        style = if (pressed) res.activeOutlineStroke else res.outlineStroke,
    )
    if (ControllerIcons.isVectorIcon(iconId)) {
        val iconColor = (if (pressed) DesignColors.OnAccent else DesignColors.TextPrimary)
            .let { if (alpha < 1f) it.copy(alpha = it.alpha * alpha) else it }
        ControllerIcons.drawIcon(
            scope = this,
            iconId = iconId!!,
            cx = circle.cx,
            cy = circle.cy,
            radiusPx = circle.radius * 0.42f,
            color = iconColor,
            strokeWidthPx = res.iconStrokeWidthPx,
            reusablePath = res.iconPath,
        )
    } else if (label.isNotEmpty()) {
        val paint = if (pressed) res.activeLabelPaint else res.labelPaint
        drawCenteredLabel(
            text = label,
            cx = circle.cx,
            cy = circle.cy,
            textSizePx = fittedRoundLabelSizePx(circle.radius, label, paint),
            alpha = alpha,
            paint = paint,
        )
    }
}

private fun DrawScope.drawFlatStick(
    baseCx: Float,
    baseCy: Float,
    radius: Float,
    deadzone: Float,
    axisX: Short,
    axisY: Short,
    engaged: Boolean,
    label: String,
    role: WidgetColorRole,
    opacity: Float,
    res: CanvasDrawResources,
) {
    val alpha = opacity.coerceIn(0f, 1f)
    val accent = abxyColor(role)
    val ringColor = if (role == WidgetColorRole.NEUTRAL && !engaged) DesignColors.Outline else accent
    val baseCenter = Offset(baseCx, baseCy)
    drawCircle(
        color = if (alpha < 1f) DesignColors.Surface.copy(alpha = alpha) else DesignColors.Surface,
        radius = radius,
        center = baseCenter,
    )
    drawCircle(
        color = if (alpha < 1f) ringColor.copy(alpha = ringColor.alpha * alpha) else ringColor,
        radius = radius,
        center = baseCenter,
        style = if (engaged) res.activeOutlineStroke else res.outlineStroke,
    )
    drawCircle(
        color = if (alpha < 1f) DesignColors.Outline.copy(alpha = alpha) else DesignColors.Outline,
        radius = radius * deadzone,
        center = baseCenter,
        style = res.deadzoneStroke,
    )

    val maxTravel = radius * 0.58f
    val knobX = baseCx + (axisX.toFloat() / Short.MAX_VALUE.toFloat()) * maxTravel
    val knobY = baseCy - (axisY.toFloat() / Short.MAX_VALUE.toFloat()) * maxTravel
    val knobR = radius * 0.42f
    val knobCenter = Offset(knobX, knobY)
    val knobFill = if (engaged) accent else DesignColors.SurfaceRaised
    val knobRing = if (role == WidgetColorRole.NEUTRAL && !engaged) DesignColors.Outline else accent
    drawCircle(
        color = if (alpha < 1f) knobFill.copy(alpha = knobFill.alpha * alpha) else knobFill,
        radius = knobR,
        center = knobCenter,
    )
    drawCircle(
        color = if (alpha < 1f) knobRing.copy(alpha = knobRing.alpha * alpha) else knobRing,
        radius = knobR,
        center = knobCenter,
        style = if (engaged) res.activeOutlineStroke else res.outlineStroke,
    )
    drawCenteredLabel(
        text = label,
        cx = knobX,
        cy = knobY,
        textSizePx = knobR * 0.65f,
        alpha = alpha,
        paint = if (engaged) res.activeLabelPaint else res.labelPaint,
    )
}

private fun DrawScope.drawFlatDpad(
    cx: Float,
    cy: Float,
    radius: Float,
    buttons: Int,
    opacity: Float,
    res: CanvasDrawResources,
) {
    val alpha = opacity.coerceIn(0f, 1f)
    val center = Offset(cx, cy)
    drawCircle(color = if (alpha < 1f) DesignColors.Surface.copy(alpha = alpha) else DesignColors.Surface, radius = radius, center = center)
    drawCircle(color = if (alpha < 1f) DesignColors.Outline.copy(alpha = alpha) else DesignColors.Outline, radius = radius, center = center, style = res.outlineStroke)

    val armLen = radius * 0.62f
    val armWidth = radius * 0.44f
    val innerOffset = radius * 0.24f
    val cr = CornerRadius(res.dpadArmCornerPx, res.dpadArmCornerPx)
    val arrowSize = min(armLen, armWidth) * 0.68f

    drawDpadArm(
        left = cx - armWidth * 0.5f,
        top = cy - innerOffset - armLen,
        width = armWidth,
        height = armLen,
        cornerRadius = cr,
        pressed = (buttons and PadButtons.D_UP) != 0,
        arrow = "▲",
        arrowSizePx = arrowSize,
        alpha = alpha,
        res = res,
    )
    drawDpadArm(
        left = cx - armWidth * 0.5f,
        top = cy + innerOffset,
        width = armWidth,
        height = armLen,
        cornerRadius = cr,
        pressed = (buttons and PadButtons.D_DOWN) != 0,
        arrow = "▼",
        arrowSizePx = arrowSize,
        alpha = alpha,
        res = res,
    )
    drawDpadArm(
        left = cx - innerOffset - armLen,
        top = cy - armWidth * 0.5f,
        width = armLen,
        height = armWidth,
        cornerRadius = cr,
        pressed = (buttons and PadButtons.D_LEFT) != 0,
        arrow = "◀",
        arrowSizePx = arrowSize,
        alpha = alpha,
        res = res,
    )
    drawDpadArm(
        left = cx + innerOffset,
        top = cy - armWidth * 0.5f,
        width = armLen,
        height = armWidth,
        cornerRadius = cr,
        pressed = (buttons and PadButtons.D_RIGHT) != 0,
        arrow = "▶",
        arrowSizePx = arrowSize,
        alpha = alpha,
        res = res,
    )
}

private fun DrawScope.drawDpadArm(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cornerRadius: CornerRadius,
    pressed: Boolean,
    arrow: String,
    arrowSizePx: Float,
    alpha: Float,
    res: CanvasDrawResources,
) {
    val topLeft = Offset(left, top)
    val armSize = Size(width, height)
    drawRoundRect(
        color = (if (pressed) DesignColors.Accent else DesignColors.SurfaceRaised).let { if (alpha < 1f) it.copy(alpha = it.alpha * alpha) else it },
        topLeft = topLeft,
        size = armSize,
        cornerRadius = cornerRadius,
    )
    drawRoundRect(
        color = (if (pressed) DesignColors.Accent else DesignColors.Outline).let { if (alpha < 1f) it.copy(alpha = it.alpha * alpha) else it },
        topLeft = topLeft,
        size = armSize,
        cornerRadius = cornerRadius,
        style = if (pressed) res.activeOutlineStroke else res.outlineStroke,
    )
    drawCenteredLabel(
        text = arrow,
        cx = left + width * 0.5f,
        cy = top + height * 0.5f,
        textSizePx = arrowSizePx,
        alpha = alpha,
        paint = if (pressed) res.activeLabelPaint else res.labelPaint,
    )
}

private fun DrawScope.drawFlatTouchpad(
    rect: RectZone,
    label: String,
    pressed: Boolean,
    opacity: Float,
    res: CanvasDrawResources,
) {
    val alpha = opacity.coerceIn(0f, 1f)
    val fillColor = DesignColors.Surface.let { if (alpha < 1f) it.copy(alpha = it.alpha * alpha) else it }
    val borderColor = (if (pressed) DesignColors.Accent else DesignColors.Outline)
        .let { if (alpha < 1f) it.copy(alpha = it.alpha * alpha) else it }
    val markColor = DesignColors.Outline.let { if (alpha < 1f) it.copy(alpha = it.alpha * alpha) else it }
    val w = rect.width
    val h = rect.height
    val corner = min(res.cornerRadiusPx, min(w, h) * 0.25f)
    val cr = CornerRadius(corner, corner)
    val topLeft = Offset(rect.left, rect.top)
    val sz = Size(w, h)

    drawRoundRect(color = fillColor, topLeft = topLeft, size = sz, cornerRadius = cr)
    drawRoundRect(
        color = borderColor,
        topLeft = topLeft,
        size = sz,
        cornerRadius = cr,
        style = if (pressed) res.activeOutlineStroke else res.outlineStroke,
    )

    val stripWidth = w * TouchpadWidget.SCROLL_STRIP_WIDTH_FRACTION
    val stripLeft = rect.right - stripWidth
    val mainMidX = (rect.left + stripLeft) * 0.5f

    // Subtle flat corner ticks, right-edge scroll strip divider + ticks, and bottom divider
    val inset = min(w, h) * 0.08f
    val tickLen = min(w, h) * 0.12f
    val sw = res.outlineStroke.width
    drawLine(markColor, Offset(rect.left + inset, rect.top + inset), Offset(rect.left + inset + tickLen, rect.top + inset), sw)
    drawLine(markColor, Offset(rect.left + inset, rect.top + inset), Offset(rect.left + inset, rect.top + inset + tickLen), sw)
    drawLine(markColor, Offset(stripLeft - inset * 0.5f, rect.top + inset), Offset(stripLeft - inset * 0.5f - tickLen, rect.top + inset), sw)
    drawLine(markColor, Offset(stripLeft - inset * 0.5f, rect.top + inset), Offset(stripLeft - inset * 0.5f, rect.top + inset + tickLen), sw)
    drawLine(markColor, Offset(rect.left + inset, rect.bottom - inset), Offset(rect.left + inset + tickLen, rect.bottom - inset), sw)
    drawLine(markColor, Offset(rect.left + inset, rect.bottom - inset), Offset(rect.left + inset, rect.bottom - inset - tickLen), sw)
    drawLine(markColor, Offset(stripLeft - inset * 0.5f, rect.bottom - inset), Offset(stripLeft - inset * 0.5f - tickLen, rect.bottom - inset), sw)
    drawLine(markColor, Offset(stripLeft - inset * 0.5f, rect.bottom - inset), Offset(stripLeft - inset * 0.5f, rect.bottom - inset - tickLen), sw)

    // Right-edge vertical scroll strip divider and subtle tick marks
    drawLine(markColor, Offset(stripLeft, rect.top + inset * 0.5f), Offset(stripLeft, rect.bottom - inset * 0.5f), sw)
    val stripCenterX = (stripLeft + rect.right) * 0.5f
    val stripTickHalf = stripWidth * 0.18f
    val stripTop = rect.top + inset
    val stripBottom = rect.bottom - inset
    val stripSpan = stripBottom - stripTop
    for (t in 0 until 5) {
        val ty = stripTop + stripSpan * (t + 0.5f) / 5f
        drawLine(
            markColor,
            Offset(stripCenterX - stripTickHalf, ty),
            Offset(stripCenterX + stripTickHalf, ty),
            sw,
        )
    }

    if (label.isNotEmpty()) {
        val paint = res.labelPaint
        val prevColor = paint.color
        paint.color = DesignColors.TextMuted.toArgb()
        val textSize = (min(w, h) * 0.12f).coerceAtLeast(10f)
        drawCenteredLabel(
            text = label,
            cx = mainMidX,
            cy = (rect.top + rect.bottom) * 0.5f,
            textSizePx = textSize,
            alpha = alpha,
            paint = paint,
        )
        paint.color = prevColor
    }
}

private fun DrawScope.drawCenteredLabel(
    text: String,
    cx: Float,
    cy: Float,
    textSizePx: Float,
    alpha: Float,
    paint: Paint,
) {
    val prevAlpha = paint.alpha
    if (alpha < 1f) {
        paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
    }
    paint.textSize = textSizePx
    val yOffset = -(paint.descent() + paint.ascent()) * 0.5f
    drawContext.canvas.nativeCanvas.drawText(text, cx, cy + yOffset, paint)
    if (alpha < 1f) {
        paint.alpha = prevAlpha
    }
}
