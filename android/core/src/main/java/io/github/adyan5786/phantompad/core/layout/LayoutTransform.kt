package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.ButtonWidget
import io.github.adyan5786.phantompad.core.input.CanvasInsets
import io.github.adyan5786.phantompad.core.input.CircleZone
import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.DpadMath
import io.github.adyan5786.phantompad.core.input.DpadWidget
import io.github.adyan5786.phantompad.core.input.HitShape
import io.github.adyan5786.phantompad.core.input.InputWidget
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.input.SafeInsets
import io.github.adyan5786.phantompad.core.input.SliderAxis
import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickSpec
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.StickWidget
import io.github.adyan5786.phantompad.core.input.TouchpadWidget
import io.github.adyan5786.phantompad.core.input.TriggerSpec
import io.github.adyan5786.phantompad.core.input.TriggerWidget
import io.github.adyan5786.phantompad.core.input.WidgetColorRole
import io.github.adyan5786.phantompad.core.input.WidgetVisibilityCondition
import io.github.adyan5786.phantompad.core.input.WidgetVisual
import io.github.adyan5786.phantompad.core.input.WidgetVisualKind
import io.github.adyan5786.phantompad.core.input.combineChordMasks
import io.github.adyan5786.phantompad.core.motion.LandscapeRotation
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.pad.PadButtons
import kotlin.math.max
import kotlin.math.min

/**
 * Pure normalized-to-pixel coordinate transforms, clamping, and LayoutDocument binding.
 */
object LayoutTransform {
    private const val MIN_CLAMPED_SIZE_PX: Float = 1f
    const val HEAVY_OVERLAP_THRESHOLD: Float = 0.85f

    /**
     * Computes safe canvas bounds for either landscape rotation, taking per-side max of
     * display cutout, system gesture insets, and minimum padding.
     */
    fun safeBoundsForRotation(
        canvasWidth: Float,
        canvasHeight: Float,
        cutout: SafeInsets = SafeInsets.ZERO,
        systemGestures: SafeInsets = SafeInsets.ZERO,
        minPaddingPx: Float = 0f,
        rotation: LandscapeRotation = LandscapeRotation.ROTATION_90,
    ): RectZone {
        val rotCutout = when (rotation) {
            LandscapeRotation.ROTATION_90 -> cutout
            LandscapeRotation.ROTATION_270 -> SafeInsets(
                left = cutout.right,
                top = cutout.bottom,
                right = cutout.left,
                bottom = cutout.top,
            )
        }
        val rotGestures = when (rotation) {
            LandscapeRotation.ROTATION_90 -> systemGestures
            LandscapeRotation.ROTATION_270 -> SafeInsets(
                left = systemGestures.right,
                top = systemGestures.bottom,
                right = systemGestures.left,
                bottom = systemGestures.top,
            )
        }
        return CanvasInsets.computeSafeBounds(
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            cutout = rotCutout,
            systemGestures = rotGestures,
            minPaddingPx = minPaddingPx,
        )
    }

    /**
     * Pure normalized [0,1] -> pixel RectZone transform, clamped inside [safeBounds].
     * Handles NaN, Infinite, negative, and oversized inputs without throwing.
     */
    fun normalizedRectToPixels(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        safeBounds: RectZone,
    ): RectZone {
        if (safeBounds.width <= 0f || safeBounds.height <= 0f) {
            return RectZone(safeBounds.left, safeBounds.top, safeBounds.left, safeBounds.top)
        }
        val sx = if (x.isFinite()) x else 0f
        val sy = if (y.isFinite()) y else 0f
        val sw = if (w.isFinite() && w > 0f) w else 0f
        val sh = if (h.isFinite() && h > 0f) h else 0f

        val rawW = (sw * safeBounds.width).coerceIn(min(MIN_CLAMPED_SIZE_PX, safeBounds.width), safeBounds.width)
        val rawH = (sh * safeBounds.height).coerceIn(min(MIN_CLAMPED_SIZE_PX, safeBounds.height), safeBounds.height)

        val rawL = safeBounds.left + sx * safeBounds.width
        val rawT = safeBounds.top + sy * safeBounds.height
        val cl = rawL.coerceIn(safeBounds.left, safeBounds.right - rawW)
        val ct = rawT.coerceIn(safeBounds.top, safeBounds.bottom - rawH)
        return RectZone(cl, ct, cl + rawW, ct + rawH)
    }

    /**
     * Scales a normalized rect proportionally around its center by [scale],
     * clamping dimensions to `[LayoutValidator.MIN_WIDGET_SIZE, 1.0]` and position inside `[0.0, 1.0]`.
     */
    fun scaleNormalizedRect(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        scale: Float,
    ): NormalizedRect {
        val sx = if (x.isFinite()) x else 0f
        val sy = if (y.isFinite()) y else 0f
        val sw = if (w.isFinite() && w > 0f) w else LayoutValidator.MIN_WIDGET_SIZE
        val sh = if (h.isFinite() && h > 0f) h else LayoutValidator.MIN_WIDGET_SIZE
        val s = if (scale.isFinite()) {
            scale.coerceIn(LayoutDocument.MIN_CONTROL_SCALE, LayoutDocument.MAX_CONTROL_SCALE)
        } else {
            LayoutDocument.DEFAULT_CONTROL_SCALE
        }
        if (s == 1.0f) {
            val cw = sw.coerceIn(LayoutValidator.MIN_WIDGET_SIZE, 1f)
            val ch = sh.coerceIn(LayoutValidator.MIN_WIDGET_SIZE, 1f)
            val cx = sx.coerceIn(0f, (1f - cw).coerceAtLeast(0f))
            val cy = sy.coerceIn(0f, (1f - ch).coerceAtLeast(0f))
            return NormalizedRect(cx, cy, cw, ch)
        }
        val centerX = sx + sw * 0.5f
        val centerY = sy + sh * 0.5f
        val nw = (sw * s).coerceIn(LayoutValidator.MIN_WIDGET_SIZE, 1f)
        val nh = (sh * s).coerceIn(LayoutValidator.MIN_WIDGET_SIZE, 1f)
        val nx = (centerX - nw * 0.5f).coerceIn(0f, (1f - nw).coerceAtLeast(0f))
        val ny = (centerY - nh * 0.5f).coerceIn(0f, (1f - nh).coerceAtLeast(0f))
        return NormalizedRect(nx, ny, nw, nh)
    }

    /**
     * Horizontally mirrors a normalized rect (`x' = 1f - x - w`), clamped inside `[0.0, 1.0]`.
     */
    fun mirrorNormalizedRect(x: Float, y: Float, w: Float, h: Float): NormalizedRect {
        val cw = (if (w.isFinite()) w else LayoutValidator.MIN_WIDGET_SIZE).coerceIn(LayoutValidator.MIN_WIDGET_SIZE, 1f)
        val ch = (if (h.isFinite()) h else LayoutValidator.MIN_WIDGET_SIZE).coerceIn(LayoutValidator.MIN_WIDGET_SIZE, 1f)
        val mx = (if (x.isFinite()) 1f - x - cw else 0f).coerceIn(0f, (1f - cw).coerceAtLeast(0f))
        val my = (if (y.isFinite()) y else 0f).coerceIn(0f, (1f - ch).coerceAtLeast(0f))
        return NormalizedRect(mx, my, cw, ch)
    }

    fun mirrorMenuPosition(pos: NormalizedPoint?): NormalizedPoint? {
        if (pos == null) return null
        val mx = (if (pos.x.isFinite()) 1f - pos.x else 0.5f).coerceIn(0f, 1f)
        val my = (if (pos.y.isFinite()) pos.y else 0.5f).coerceIn(0f, 1f)
        return NormalizedPoint(mx, my)
    }

    /**
     * Mirrors a widget horizontally, flipping `HORIZONTAL_LEFT <-> HORIZONTAL_RIGHT` trigger slide axes
     * and any explicit stick `touchZone`, while preserving the widget's bound action.
     */
    fun mirrorWidget(widget: LayoutWidget): LayoutWidget {
        val mr = mirrorNormalizedRect(widget.x, widget.y, widget.w, widget.h)
        val mirroredTrigger = widget.triggerOptions?.let { opts ->
            val flippedAxis = when (opts.axis) {
                SliderAxis.HORIZONTAL_LEFT -> SliderAxis.HORIZONTAL_RIGHT
                SliderAxis.HORIZONTAL_RIGHT -> SliderAxis.HORIZONTAL_LEFT
                SliderAxis.VERTICAL_DOWN, SliderAxis.VERTICAL_UP -> opts.axis
            }
            if (flippedAxis == opts.axis) opts else opts.copy(axis = flippedAxis)
        }
        val mirroredStick = widget.stickOptions?.let { opts ->
            opts.touchZone?.let { tz ->
                opts.copy(touchZone = mirrorNormalizedRect(tz.x, tz.y, tz.w, tz.h))
            } ?: opts
        }
        return widget.copy(
            x = mr.x,
            y = mr.y,
            w = mr.w,
            h = mr.h,
            triggerOptions = mirroredTrigger,
            stickOptions = mirroredStick,
        )
    }

    fun mirrorWidgets(widgets: List<LayoutWidget>): List<LayoutWidget> =
        widgets.map(::mirrorWidget)

    /**
     * Mirrors a [LayoutDocument]'s widgets (and optional `landscapeVariant`) and `menuPosition` horizontally,
     * preserving all actions and bindings.
     */
    fun mirrorDocument(doc: LayoutDocument): LayoutDocument = doc.copy(
        widgets = mirrorWidgets(doc.widgets),
        menuPosition = mirrorMenuPosition(doc.menuPosition),
        landscapeVariant = doc.landscapeVariant?.let { lv ->
            lv.copy(
                widgets = mirrorWidgets(lv.widgets),
                menuPosition = mirrorMenuPosition(lv.menuPosition),
            )
        },
    )

    /**
     * Mirrors a pixel rect 180 degrees inside [bounds] (for switching between landscape orientations).
     */
    fun rotateRect180(rect: RectZone, bounds: RectZone): RectZone = RectZone(
        left = bounds.left + (bounds.right - rect.right),
        top = bounds.top + (bounds.bottom - rect.bottom),
        right = bounds.left + (bounds.right - rect.left),
        bottom = bounds.top + (bounds.bottom - rect.top),
    )

    /**
     * Draws a circle of the smaller dimension centered inside [rect], clamped to [safeBounds].
     */
    fun inscribedCircle(rect: RectZone, safeBounds: RectZone): CircleZone {
        val r = min(rect.width, rect.height) * 0.5f
        val maxR = min(safeBounds.width, safeBounds.height) * 0.5f
        val clampedR = r.coerceIn(0f, max(0f, maxR))
        val cx = ((rect.left + rect.right) * 0.5f).coerceIn(safeBounds.left + clampedR, safeBounds.right - clampedR)
        val cy = ((rect.top + rect.bottom) * 0.5f).coerceIn(safeBounds.top + clampedR, safeBounds.bottom - clampedR)
        return CircleZone(cx, cy, clampedR)
    }

    fun resolveColorRole(colorToken: String?): WidgetColorRole = when (colorToken) {
        "abxy_a" -> WidgetColorRole.ABXY_A
        "abxy_b" -> WidgetColorRole.ABXY_B
        "abxy_x" -> WidgetColorRole.ABXY_X
        "abxy_y" -> WidgetColorRole.ABXY_Y
        "magenta" -> WidgetColorRole.MAGENTA
        "indigo" -> WidgetColorRole.INDIGO
        "accent" -> WidgetColorRole.ACCENT
        else -> WidgetColorRole.NEUTRAL
    }

    fun isCircularButton(widget: LayoutWidget): Boolean =
        widget.iconId == "circle" ||
            widget.iconId == "round" ||
            widget.iconId?.startsWith("shape_") == true ||
            widget.iconId?.startsWith("letter_") == true ||
            widget.colorToken?.startsWith("abxy_") == true

    fun toVisibilityCondition(spec: WidgetVisibilitySpec?): WidgetVisibilityCondition? {
        if (spec == null) return null
        return WidgetVisibilityCondition(
            motionOutput = spec.motionOutput,
            gyroModes = spec.gyroModes,
            motionActive = spec.motionActive,
            tiltEnabled = spec.tiltEnabled,
        )
    }

    fun buildFromDocument(
        doc: LayoutDocument,
        safeBounds: RectZone,
        defaultHitPadPx: Float = 0f,
    ): ControllerWidgetLayout {
        val layoutId = if (doc.id == BuiltinLayouts.XBOX_ID) LayoutId.XBOX else LayoutId.WIDE
        if (safeBounds.width <= 0f || safeBounds.height <= 0f) {
            return ControllerWidgetLayout(
                layoutId = layoutId,
                safeBounds = safeBounds,
                hitPadPx = 0f,
                widgets = emptyArray(),
                visuals = emptyArray(),
            )
        }

        val fallbackPad = if (defaultHitPadPx.isFinite() && defaultHitPadPx > 0f) defaultHitPadPx else 0f
        val controlScale = if (doc.controlScale.isFinite()) {
            doc.controlScale.coerceIn(LayoutDocument.MIN_CONTROL_SCALE, LayoutDocument.MAX_CONTROL_SCALE)
        } else {
            LayoutDocument.DEFAULT_CONTROL_SCALE
        }
        val minDim = min(safeBounds.width, safeBounds.height)
        val widgets = ArrayList<InputWidget>(doc.widgets.size)
        val visuals = ArrayList<WidgetVisual>(doc.widgets.size)
        var nextId = 1

        for (i in doc.widgets.indices) {
            val lw = doc.widgets[i]
            val scaledRect = scaleNormalizedRect(lw.x, lw.y, lw.w, lw.h, controlScale)
            val rect = normalizedRectToPixels(scaledRect.x, scaledRect.y, scaledRect.w, scaledRect.h, safeBounds)
            val hitPad = if (lw.hitPadding.isFinite() && lw.hitPadding > 0f) {
                lw.hitPadding * minDim
            } else {
                fallbackPad
            }
            val opacity = if (lw.opacity.isFinite()) lw.opacity.coerceIn(0f, 1f) else 1f
            val visCond = toVisibilityCondition(lw.visibleWhen)
            val colorRole = resolveColorRole(lw.colorToken)
            val zOrder = i

            when (lw.type) {
                WidgetType.STICK -> {
                    val opts = lw.stickOptions ?: continue
                    val target = opts.target ?: continue
                    val circle = inscribedCircle(rect, safeBounds)
                    val travelR = if (opts.travelRadius.isFinite() && opts.travelRadius > 0f) {
                        (opts.travelRadius * minDim).coerceAtLeast(1f)
                    } else {
                        circle.radius
                    }
                    val deadzone = if (opts.deadzone.isFinite()) opts.deadzone.coerceIn(0f, 0.98f) else 0.10f
                    val touchZone: RectZone = opts.touchZone?.let { tz ->
                        val scaledTz = scaleNormalizedRect(tz.x, tz.y, tz.w, tz.h, controlScale)
                        normalizedRectToPixels(scaledTz.x, scaledTz.y, scaledTz.w, scaledTz.h, safeBounds)
                    } ?: if (opts.originMode == StickOriginMode.FIXED) {
                        StickSpec.fixedHitZone(circle.cx, circle.cy, circle.radius, safeBounds)
                    } else {
                        StickSpec.defaultTouchZone(circle.cx, circle.cy, circle.radius)
                    }
                    val stickHitShape: HitShape = touchZone
                    val spec = StickSpec(
                        baseCx = circle.cx,
                        baseCy = circle.cy,
                        baseRadius = circle.radius,
                        touchZone = touchZone,
                        originMode = opts.originMode,
                        travelRadius = travelR,
                        deadzone = deadzone,
                        curve = opts.curve.toResponseCurve(),
                        deadzoneShape = opts.deadzoneShape,
                        outerDeadzone = if (opts.outerDeadzone.isFinite()) opts.outerDeadzone.coerceIn(0f, 0.5f) else 0f,
                    )
                    val id = nextId++
                    widgets.add(StickWidget(id = id, zOrder = zOrder, target = target, spec = spec, hitShape = stickHitShape))
                    visuals.add(
                        WidgetVisual(
                            widgetId = id,
                            kind = WidgetVisualKind.STICK,
                            shape = circle,
                            label = lw.label,
                            colorRole = colorRole,
                            stickTarget = target,
                            visibleWhen = visCond,
                            opacity = opacity,
                        ),
                    )
                }

                WidgetType.TRIGGER -> {
                    val action = lw.action as? LayoutAction.Trigger ?: continue
                    val opts = lw.triggerOptions
                    val id = nextId++
                    val spec = TriggerSpec(
                        target = action.target,
                        mode = opts?.mode ?: io.github.adyan5786.phantompad.core.input.TriggerMode.BUTTON,
                        axis = opts?.axis ?: io.github.adyan5786.phantompad.core.input.SliderAxis.VERTICAL_DOWN,
                        deadzone = opts?.deadzone ?: 0f,
                        sticky = opts?.sticky ?: false,
                        hairTriggerThreshold = opts?.hairTriggerThreshold ?: 1.0f,
                    )
                    widgets.add(TriggerWidget(id = id, zOrder = zOrder, hitShape = padRect(rect, hitPad), spec = spec))
                    visuals.add(
                        WidgetVisual(
                            widgetId = id,
                            kind = WidgetVisualKind.TRIGGER,
                            shape = rect,
                            label = lw.label,
                            colorRole = colorRole,
                            triggerTarget = action.target,
                            visibleWhen = visCond,
                            opacity = opacity,
                        ),
                    )
                }

                WidgetType.DPAD -> {
                    val circle = inscribedCircle(rect, safeBounds)
                    val opts = lw.dpadOptions
                    val dzRatio = opts?.deadzoneRatio ?: DpadOptions.DEFAULT_DEADZONE_RATIO
                    val id = nextId++
                    widgets.add(
                        DpadWidget(
                            id = id,
                            zOrder = zOrder,
                            hitShape = padCircle(circle, hitPad),
                            cx = circle.cx,
                            cy = circle.cy,
                            deadzoneRadius = circle.radius * dzRatio,
                            angularHysteresisDeg = opts?.angularHysteresisDeg ?: DpadMath.DEFAULT_ANGULAR_HYSTERESIS_DEG,
                            radialHysteresisRatio = opts?.radialHysteresisRatio ?: DpadMath.DEFAULT_RADIAL_HYSTERESIS_RATIO,
                        ),
                    )
                    visuals.add(
                        WidgetVisual(
                            widgetId = id,
                            kind = WidgetVisualKind.DPAD_CROSS,
                            shape = circle,
                            label = lw.label,
                            colorRole = colorRole,
                            visibleWhen = visCond,
                            opacity = opacity,
                        ),
                    )
                }

                WidgetType.TOUCHPAD -> {
                    val opts = lw.touchpadOptions
                    val sens = opts?.sensitivity?.takeIf { it.isFinite() && it > 0f }
                        ?: TouchpadOptions.DEFAULT_SENSITIVITY
                    val id = nextId++
                    widgets.add(
                        TouchpadWidget(
                            id = id,
                            zOrder = zOrder,
                            hitShape = padRect(rect, hitPad),
                            sensitivity = sens,
                            tapToClick = opts?.tapToClick ?: true,
                            twoFingerScroll = opts?.twoFingerScroll ?: true,
                            invertScroll = opts?.invertScroll ?: false,
                        ),
                    )
                    visuals.add(
                        WidgetVisual(
                            widgetId = id,
                            kind = WidgetVisualKind.TOUCHPAD,
                            shape = rect,
                            label = lw.label,
                            iconId = lw.iconId,
                            colorRole = colorRole,
                            visibleWhen = visCond,
                            opacity = opacity,
                        ),
                    )
                }

                WidgetType.BUTTON -> {
                    var buttonMask = PadButtons.NONE
                    var isGyroControl = false
                    var isTiltControl = false
                    var isRecenterControl = false
                    var pcKeyCode = 0
                    var pcKeyModifiers = 0
                    var mouseButtonMask = 0
                    var mouseMoveDx = 0f
                    var mouseMoveDy = 0f

                    when (val action = lw.action) {
                        is LayoutAction.GamepadButton -> {
                            buttonMask = action.button.mask
                            if (action.chord.isNotEmpty()) {
                                val chordMasks = IntArray(action.chord.size + 1)
                                chordMasks[0] = action.button.mask
                                for (k in action.chord.indices) {
                                    chordMasks[k + 1] = action.chord[k].mask
                                }
                                buttonMask = combineChordMasks(*chordMasks)
                            }
                        }
                        LayoutAction.MotionSwitch -> isGyroControl = true
                        LayoutAction.TiltSwitch -> isTiltControl = true
                        LayoutAction.Recenter -> isRecenterControl = true
                        is LayoutAction.Key -> {
                            val resolved = PcActionAllowlist.resolveKeyCode(action.keyCode)
                            if (resolved != null) {
                                pcKeyCode = resolved.code
                                pcKeyModifiers = PcActionAllowlist.resolveModifiersMask(action.modifiers)
                            }
                        }
                        is LayoutAction.MouseButton -> {
                            mouseButtonMask = PcActionAllowlist.resolveMouseButtonMask(action.button)
                        }
                        is LayoutAction.MouseMove -> {
                            if (action.dx.isFinite() && action.dy.isFinite()) {
                                mouseMoveDx = action.dx
                                mouseMoveDy = action.dy
                            }
                        }
                        is LayoutAction.Macro -> buttonMask = PadButtons.NONE // Ignored until F9
                        is LayoutAction.GamepadAxis,
                        is LayoutAction.Trigger,
                        null,
                        -> buttonMask = PadButtons.NONE
                    }

                    val isToggle = lw.buttonOptions?.mode == ButtonInputMode.TOGGLE
                    val isRound = isCircularButton(lw)
                    val shape: HitShape = if (isRound) inscribedCircle(rect, safeBounds) else rect
                    val hitShape: HitShape = when (shape) {
                        is CircleZone -> padCircle(shape, hitPad)
                        is RectZone -> padRect(shape, hitPad)
                    }
                    val id = nextId++
                    widgets.add(
                        ButtonWidget(
                            id = id,
                            zOrder = zOrder,
                            hitShape = hitShape,
                            buttonMask = buttonMask,
                            isGyroControl = isGyroControl,
                            isTiltControl = isTiltControl,
                            isRecenterControl = isRecenterControl,
                            isToggle = isToggle,
                            visibleWhen = visCond,
                            pcKeyCode = pcKeyCode,
                            pcKeyModifiers = pcKeyModifiers,
                            mouseButtonMask = mouseButtonMask,
                            mouseMoveDx = mouseMoveDx,
                            mouseMoveDy = mouseMoveDy,
                        ),
                    )
                    visuals.add(
                        WidgetVisual(
                            widgetId = id,
                            kind = if (isRound) WidgetVisualKind.BUTTON_ROUND else WidgetVisualKind.BUTTON_RECT,
                            shape = shape,
                            label = lw.label,
                            iconId = lw.iconId,
                            colorRole = colorRole,
                            buttonMask = buttonMask,
                            isGyroControl = isGyroControl,
                            isTiltControl = isTiltControl,
                            isRecenterControl = isRecenterControl,
                            visibleWhen = visCond,
                            opacity = opacity,
                        ),
                    )
                }
            }
        }

        return ControllerWidgetLayout(
            layoutId = layoutId,
            safeBounds = safeBounds,
            hitPadPx = fallbackPad,
            widgets = widgets.toTypedArray(),
            visuals = visuals.toTypedArray(),
        )
    }

    fun isHeavilyOverlapped(widget: LayoutWidget, widgets: List<LayoutWidget>): Boolean {
        val wArea = rectArea(widget.x, widget.y, widget.w, widget.h)
        if (wArea <= 0f) return false
        for (i in widgets.indices) {
            val other = widgets[i]
            if (other.id == widget.id) continue
            val inter = intersectionArea(
                widget.x, widget.y, widget.w, widget.h,
                other.x, other.y, other.w, other.h,
            )
            if (inter / wArea > HEAVY_OVERLAP_THRESHOLD) {
                return true
            }
        }
        return false
    }

    fun heavilyOverlappingWidgetIds(widgets: List<LayoutWidget>): Set<String> {
        if (widgets.size < 2) return emptySet()
        val result = HashSet<String>()
        for (i in widgets.indices) {
            val w = widgets[i]
            if (isHeavilyOverlapped(w, widgets)) {
                result.add(w.id)
            }
        }
        return result
    }

    private fun padRect(r: RectZone, pad: Float): RectZone =
        RectZone(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad)

    private fun padCircle(c: CircleZone, pad: Float): CircleZone =
        CircleZone(c.cx, c.cy, c.radius + pad)

    private fun rectArea(x: Float, y: Float, w: Float, h: Float): Float {
        if (!x.isFinite() || !y.isFinite() || !w.isFinite() || !h.isFinite()) return 0f
        if (w <= 0f || h <= 0f) return 0f
        return w * h
    }

    private fun intersectionArea(
        ax: Float,
        ay: Float,
        aw: Float,
        ah: Float,
        bx: Float,
        by: Float,
        bw: Float,
        bh: Float,
    ): Float {
        if (rectArea(ax, ay, aw, ah) <= 0f || rectArea(bx, by, bw, bh) <= 0f) return 0f
        val ix = min(ax + aw, bx + bw) - max(ax, bx)
        val iy = min(ay + ah, by + bh) - max(ay, by)
        return if (ix > 0f && iy > 0f) ix * iy else 0f
    }
}
