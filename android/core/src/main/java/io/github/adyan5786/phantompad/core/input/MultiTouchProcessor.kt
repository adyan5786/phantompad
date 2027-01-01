package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.GyroStickMapper
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.motion.TiltOutputAxis
import io.github.adyan5786.phantompad.core.motion.TiltSteerMapper
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.PadState
import io.github.adyan5786.phantompad.core.protocol.MouseButtons
import io.github.adyan5786.phantompad.core.time.IClock
import kotlin.math.abs
import kotlin.math.max

enum class PointerAction {
    DOWN,
    MOVE,
    UP,
    CANCEL,
}

data class PointerEvent(
    val action: PointerAction,
    val pointerId: Long,
    val x: Float = 0f,
    val y: Float = 0f,
)

/**
 * Pure, zero-allocation multi-touch processor with strict pointer ownership:
 * - Hit-test occurs only on DOWN (including NO_WIDGET background misses).
 * - Overlap priority: smallest hit-area wins, then highest zOrder.
 * - Primary-pointer lock per stick and per D-pad.
 * - Per-D-pad 8-way hysteresis state.
 * - Chord support via multi-bit ButtonWidget masks and simultaneous button presses.
 */
class MultiTouchProcessor(
    private val widgets: Array<InputWidget>,
    private val gyroMapper: GyroStickMapper? = null,
    private val tiltMapper: TiltSteerMapper? = null,
    private val pcInputSink: PcInputSink? = null,
    private val clock: IClock? = null,
    hardwareBindings: List<HardwareKeyBinding> = emptyList(),
) {
    private val hardwareKeyMapper = HardwareKeyMapper(hardwareBindings)
    private val pointerIds = LongArray(MAX_POINTERS)
    private val pointerActive = BooleanArray(MAX_POINTERS)
    private val pointerWidgetIdx = IntArray(MAX_POINTERS) { NO_WIDGET }
    private val pointerDownX = FloatArray(MAX_POINTERS)
    private val pointerDownY = FloatArray(MAX_POINTERS)
    private val pointerCurX = FloatArray(MAX_POINTERS)
    private val pointerCurY = FloatArray(MAX_POINTERS)

    private val dpadPrevMasks = IntArray(widgets.size)
    private val toggleStates = BooleanArray(widgets.size)
    private val widgetKeyHeld = BooleanArray(widgets.size)
    private val prevWidgetPressed = BooleanArray(widgets.size)
    private val prevTriggerLocked = BooleanArray(widgets.size)
    private val prevTriggerValues = IntArray(widgets.size)
    private val stickyTriggerValues = IntArray(widgets.size)
    private val currentTriggerValues = IntArray(widgets.size)
    private val stickyTriggerWasLockedOnDown = BooleanArray(widgets.size)
    private val stickyTriggerMoved = BooleanArray(widgets.size)

    private val tpPrimarySlot = IntArray(widgets.size) { -1 }
    private val tpSecondarySlot = IntArray(widgets.size) { -1 }
    private val tpFracX = FloatArray(widgets.size)
    private val tpFracY = FloatArray(widgets.size)
    private val tpFracScrollX = FloatArray(widgets.size)
    private val tpFracScrollY = FloatArray(widgets.size)
    private val tpLastMidX = FloatArray(widgets.size)
    private val tpLastMidY = FloatArray(widgets.size)
    private val tpTwoFingerStartMidX = FloatArray(widgets.size)
    private val tpTwoFingerStartMidY = FloatArray(widgets.size)
    private val tpMoved = BooleanArray(widgets.size)
    private val tpWasTwoFinger = BooleanArray(widgets.size)
    private val tpTwoFingerMoved = BooleanArray(widgets.size)
    private val tpScrollStripActive = BooleanArray(widgets.size)
    private val tpLastTapUpNs = LongArray(widgets.size)
    private val tpPendingSingleTap = BooleanArray(widgets.size)
    private val tpDragLatched = BooleanArray(widgets.size)

    val hasPendingTap: Boolean
        get() {
            for (i in tpPendingSingleTap.indices) {
                if (tpPendingSingleTap[i]) return true
            }
            return false
        }

    fun flushPendingTaps(nowNs: Long = clock?.nowNs() ?: 0L): Boolean {
        if (clock == null && nowNs == 0L) return false
        var emitted = false
        for (i in tpPendingSingleTap.indices) {
            if (!tpPendingSingleTap[i]) continue
            if (nowNs - tpLastTapUpNs[i] >= DOUBLE_TAP_WINDOW_NS) {
                tpPendingSingleTap[i] = false
                tpLastTapUpNs[i] = 0L
                pcInputSink?.onMouseTap(MouseButtons.LEFT)
                emitted = true
            }
        }
        return emitted
    }

    var heldMouseButtons: Int = MouseButtons.NONE
        private set

    var buttons: Int = PadButtons.NONE
        private set
    var leftX: Short = 0
        private set
    var leftY: Short = 0
        private set
    var rightX: Short = 0
        private set
    var rightY: Short = 0
        private set
    var leftTrigger: Int = 0
        private set
    var rightTrigger: Int = 0
        private set

    var touchLeftX: Short = 0
        private set
    var touchLeftY: Short = 0
        private set
    var touchRightX: Short = 0
        private set
    var touchRightY: Short = 0
        private set

    var leftStickEngaged: Boolean = false
        private set
    var leftStickBaseX: Float = findDefaultStickBase(StickTarget.LEFT, isX = true)
        private set
    var leftStickBaseY: Float = findDefaultStickBase(StickTarget.LEFT, isX = false)
        private set
    var rightStickEngaged: Boolean = false
        private set
    var rightStickBaseX: Float = findDefaultStickBase(StickTarget.RIGHT, isX = true)
        private set
    var rightStickBaseY: Float = findDefaultStickBase(StickTarget.RIGHT, isX = false)
        private set
    var visualStateVersion: Int = 0
        private set
    private var lastGyroActive: Boolean = gyroMapper?.isGyroEnabled == true
    private var lastTiltActive: Boolean = tiltMapper?.isTiltEnabled == true
    private var lastRecenterHeld: Boolean = false
    private val leftStickSampleCache = StickSample(0, 0, 0f, 0f, false)
    private val rightStickSampleCache = StickSample(0, 0, 0f, 0f, false)

    init {
        if (gyroMapper != null) {
            gyroMapper.hasGyroWidget = widgets.any { it is ButtonWidget && it.isGyroControl }
        }
        if (tiltMapper != null) {
            var foundTilt = false
            var anyToggle = false
            for (i in widgets.indices) {
                val w = widgets[i]
                if (w is ButtonWidget && w.isTiltControl) {
                    foundTilt = true
                    if (w.isToggle) anyToggle = true
                }
            }
            tiltMapper.hasTiltWidget = foundTilt
            tiltMapper.tiltSwitchIsToggle = if (foundTilt) anyToggle else true
            tiltMapper.resetSwitchState()
            lastTiltActive = tiltMapper.isTiltEnabled
        }
    }

    val isGyroActive: Boolean
        get() = gyroMapper?.isGyroEnabled == true

    val isTiltActive: Boolean
        get() = tiltMapper?.isTiltEnabled == true

    fun gyroVisualLook(): GyroVisualLook = when {
        gyroMapper == null || gyroMapper.config.gyroMode == GyroMode.OFF -> GyroVisualLook.DISABLED
        gyroMapper.isGyroEnabled -> GyroVisualLook.ON
        else -> GyroVisualLook.OFF
    }

    fun widgetColorRole(visual: WidgetVisual): WidgetColorRole =
        when {
            visual.isGyroControl -> if (gyroVisualLook() == GyroVisualLook.ON) WidgetColorRole.ACCENT else WidgetColorRole.NEUTRAL
            visual.isTiltControl -> if (isTiltActive) WidgetColorRole.ACCENT else WidgetColorRole.NEUTRAL
            else -> visual.colorRole
        }

    fun widgetDisplayLabel(visual: WidgetVisual): String =
        when {
            visual.isGyroControl -> {
                val isDsu = gyroMapper?.config?.motionOutput == MotionOutput.DSU
                when (gyroVisualLook()) {
                    GyroVisualLook.ON -> if (isDsu) "MOTION ON" else "GYRO ON"
                    GyroVisualLook.OFF -> if (isDsu) "MOTION OFF" else "GYRO OFF"
                    GyroVisualLook.DISABLED -> visual.label
                }
            }
            visual.isTiltControl -> if (isTiltActive) "TILT ON" else "TILT OFF"
            else -> visual.label
        }

    fun syncGyroState(): Boolean = recomputeState()

    fun isWidgetPressed(widgetIdx: Int): Boolean {
        if (widgetIdx !in widgets.indices) return false
        val w = widgets[widgetIdx]
        if (w is ButtonWidget && w.isGyroControl && gyroMapper != null) {
            return gyroMapper.isGyroEnabled
        }
        if (w is ButtonWidget && w.isTiltControl && tiltMapper != null) {
            return tiltMapper.isTiltEnabled
        }
        if (w is ButtonWidget && w.isToggle) {
            return toggleStates[widgetIdx]
        }
        if (w is TriggerWidget && w.spec.sticky && stickyTriggerValues[widgetIdx] > 0) {
            return true
        }
        return findPrimarySlotForWidget(widgetIdx) >= 0
    }

    fun isTriggerLocked(widgetIdx: Int): Boolean {
        if (widgetIdx !in widgets.indices) return false
        val w = widgets[widgetIdx] as? TriggerWidget ?: return false
        if (!w.spec.sticky || stickyTriggerValues[widgetIdx] <= 0) return false
        return if (w.spec.mode == TriggerMode.SLIDER) {
            findPrimarySlotForWidget(widgetIdx) < 0
        } else {
            true
        }
    }

    fun stickyTriggerValue(widgetIdx: Int): Int {
        if (widgetIdx !in widgets.indices) return 0
        return stickyTriggerValues[widgetIdx]
    }

    fun triggerValue(widgetIdx: Int): Int {
        if (widgetIdx !in currentTriggerValues.indices) return 0
        return currentTriggerValues[widgetIdx]
    }

    private fun findDefaultStickBase(target: StickTarget, isX: Boolean): Float {
        for (i in widgets.indices) {
            val w = widgets[i]
            if (w is StickWidget && w.target == target) {
                return if (isX) w.spec.baseCx else w.spec.baseCy
            }
        }
        return 0f
    }

    fun ownerWidgetId(pointerId: Long): Int {
        val slot = findSlot(pointerId)
        if (slot < 0) return NO_WIDGET
        val idx = pointerWidgetIdx[slot]
        return if (idx in widgets.indices) widgets[idx].id else NO_WIDGET
    }

    fun onPointerDown(pointerId: Long, x: Float, y: Float): Boolean {
        if (!x.isFinite() || !y.isFinite()) return false
        var slot = findSlot(pointerId)
        if (slot < 0) {
            slot = findFreeSlot()
            if (slot < 0) return false
        }
        val widgetIdx = HitTesting.findWinningWidgetIndex(widgets, x, y)
        val btn = if (widgetIdx >= 0) widgets[widgetIdx] as? ButtonWidget else null
        val isGyroCtrl = btn?.isGyroControl == true
        val isTiltCtrl = btn?.isTiltControl == true
        val isRecenterCtrl = btn?.isRecenterControl == true
        val wasGyroHeld = if (isGyroCtrl) isAnyGyroControlHeld() else false
        val wasTiltHeld = if (isTiltCtrl) isAnyTiltControlHeld() else false
        pointerIds[slot] = pointerId
        pointerActive[slot] = true
        pointerWidgetIdx[slot] = widgetIdx
        pointerDownX[slot] = x
        pointerDownY[slot] = y
        pointerCurX[slot] = x
        pointerCurY[slot] = y
        if (widgetIdx < 0) return false
        val widget = widgets[widgetIdx]
        if (widget is TouchpadWidget) {
            handleTouchpadDown(widgetIdx, widget, slot, x, y)
            return false
        }
        if (widget is TriggerWidget && widget.spec.sticky) {
            if (widget.spec.mode == TriggerMode.BUTTON) {
                stickyTriggerValues[widgetIdx] = if (stickyTriggerValues[widgetIdx] > 0) 0 else 255
            } else {
                val computed = TriggerMath.compute(
                    spec = widget.spec,
                    x = x,
                    y = y,
                    zone = widget.hitShape,
                    pressed = true,
                )
                if (computed == 0) {
                    stickyTriggerValues[widgetIdx] = 0
                    stickyTriggerWasLockedOnDown[widgetIdx] = false
                } else {
                    stickyTriggerWasLockedOnDown[widgetIdx] = stickyTriggerValues[widgetIdx] > 0
                }
                stickyTriggerMoved[widgetIdx] = false
            }
        }
        if (btn?.isToggle == true && !isGyroCtrl && !isTiltCtrl && !isRecenterCtrl) {
            toggleStates[widgetIdx] = !toggleStates[widgetIdx]
            if (btn.pcKeyCode != 0) {
                val nowDown = toggleStates[widgetIdx]
                widgetKeyHeld[widgetIdx] = nowDown
                pcInputSink?.onKeyEvent(btn.pcKeyCode, btn.pcKeyModifiers, nowDown)
            }
        } else if (btn != null && btn.pcKeyCode != 0 && !widgetKeyHeld[widgetIdx]) {
            widgetKeyHeld[widgetIdx] = true
            pcInputSink?.onKeyEvent(btn.pcKeyCode, btn.pcKeyModifiers, true)
        }
        if (btn != null && (btn.mouseMoveDx != 0f || btn.mouseMoveDy != 0f)) {
            pcInputSink?.onMouseDelta(btn.mouseMoveDx.toInt(), btn.mouseMoveDy.toInt(), 0, 0, heldMouseButtons)
        }
        if (isGyroCtrl && !wasGyroHeld && gyroMapper?.config?.gyroMode == GyroMode.TOGGLE) {
            gyroMapper.onTogglePressed()
        }
        if (isTiltCtrl && !wasTiltHeld && tiltMapper?.hasTiltWidget == true && tiltMapper.tiltSwitchIsToggle) {
            tiltMapper.onTogglePressed()
        }
        if (isRecenterCtrl) {
            gyroMapper?.recenter()
            tiltMapper?.recenterHold()
        }
        return recomputeState()
    }

    fun onPointerMove(pointerId: Long, x: Float, y: Float): Boolean {
        if (!x.isFinite() || !y.isFinite()) return false
        val slot = findSlot(pointerId)
        if (slot < 0) return false
        val widgetIdx = pointerWidgetIdx[slot]
        if (widgetIdx < 0) return false
        val prevX = pointerCurX[slot]
        val prevY = pointerCurY[slot]
        if (prevX == x && prevY == y) return false
        pointerCurX[slot] = x
        pointerCurY[slot] = y
        val widget = widgets[widgetIdx]
        if (widget is ButtonWidget) return false
        if (widget is TouchpadWidget) {
            handleTouchpadMove(widgetIdx, widget, slot, prevX, prevY, x, y)
            return false
        }
        if (widget is TriggerWidget && widget.spec.sticky && widget.spec.mode == TriggerMode.SLIDER) {
            if (!stickyTriggerMoved[widgetIdx] &&
                (abs(x - pointerDownX[slot]) > TAP_SLOP_PX || abs(y - pointerDownY[slot]) > TAP_SLOP_PX)
            ) {
                stickyTriggerMoved[widgetIdx] = true
            }
        }
        return recomputeState()
    }

    fun onPointerUp(pointerId: Long): Boolean {
        val slot = findSlot(pointerId)
        if (slot < 0) return false
        val widgetIdx = pointerWidgetIdx[slot]
        val wasOwned = widgetIdx >= 0
        pointerActive[slot] = false
        pointerWidgetIdx[slot] = NO_WIDGET
        if (!wasOwned) return false
        val widget = widgets[widgetIdx]
        if (widget is TouchpadWidget) {
            handleTouchpadUp(widgetIdx, widget, slot)
            return false
        }
        if (widget is TriggerWidget && widget.spec.sticky && widget.spec.mode == TriggerMode.SLIDER) {
            if (findPrimarySlotForWidget(widgetIdx) < 0) {
                val computed = TriggerMath.compute(
                    spec = widget.spec,
                    x = pointerCurX[slot],
                    y = pointerCurY[slot],
                    zone = widget.hitShape,
                    pressed = true,
                )
                val rawProg = sliderNormalizedProgress(
                    x = pointerCurX[slot],
                    y = pointerCurY[slot],
                    zone = widget.hitShape,
                    axis = widget.spec.axis,
                )
                val startEdgeClearZone = max(widget.spec.deadzone, STICKY_START_EDGE_CLEAR_FRAC)
                if ((stickyTriggerWasLockedOnDown[widgetIdx] && !stickyTriggerMoved[widgetIdx]) ||
                    computed == 0 ||
                    (stickyTriggerWasLockedOnDown[widgetIdx] && rawProg <= startEdgeClearZone)
                ) {
                    stickyTriggerValues[widgetIdx] = 0
                } else {
                    stickyTriggerValues[widgetIdx] = computed
                }
                stickyTriggerWasLockedOnDown[widgetIdx] = false
                stickyTriggerMoved[widgetIdx] = false
            }
        }
        if (widget is ButtonWidget && !widget.isToggle && widget.pcKeyCode != 0) {
            if (widgetKeyHeld[widgetIdx] && findPrimarySlotForWidget(widgetIdx) < 0) {
                widgetKeyHeld[widgetIdx] = false
                pcInputSink?.onKeyEvent(widget.pcKeyCode, widget.pcKeyModifiers, false)
            }
        }
        return recomputeState()
    }

    fun hasHardwareBinding(androidKeyCode: Int): Boolean =
        hardwareKeyMapper.hasBinding(androidKeyCode)

    fun onHardwareKeyDown(androidKeyCode: Int): Boolean {
        if (!hardwareKeyMapper.onKeyDown(androidKeyCode, pcInputSink)) return false
        return recomputeState()
    }

    fun onHardwareKeyUp(androidKeyCode: Int): Boolean {
        if (!hardwareKeyMapper.onKeyUp(androidKeyCode, pcInputSink)) return false
        return recomputeState()
    }

    fun resetAll(): Boolean {
        var anyActive = false
        for (i in 0 until MAX_POINTERS) {
            if (pointerActive[i]) {
                pointerActive[i] = false
                pointerWidgetIdx[i] = NO_WIDGET
                anyActive = true
            }
        }
        for (i in dpadPrevMasks.indices) {
            dpadPrevMasks[i] = PadButtons.NONE
            tpPrimarySlot[i] = -1
            tpSecondarySlot[i] = -1
            tpFracX[i] = 0f
            tpFracY[i] = 0f
            tpFracScrollX[i] = 0f
            tpFracScrollY[i] = 0f
            tpMoved[i] = false
            tpWasTwoFinger[i] = false
            tpTwoFingerMoved[i] = false
            tpScrollStripActive[i] = false
            tpLastTapUpNs[i] = 0L
            tpPendingSingleTap[i] = false
            if (tpDragLatched[i]) {
                tpDragLatched[i] = false
                anyActive = true
            }
            if (stickyTriggerValues[i] != 0) {
                stickyTriggerValues[i] = 0
                anyActive = true
            }
            currentTriggerValues[i] = 0
            stickyTriggerWasLockedOnDown[i] = false
            stickyTriggerMoved[i] = false
        }
        var anyPcHeld = heldMouseButtons != MouseButtons.NONE
        for (i in widgetKeyHeld.indices) {
            if (widgetKeyHeld[i]) {
                widgetKeyHeld[i] = false
                anyPcHeld = true
            }
            val btn = widgets[i] as? ButtonWidget
            if (btn != null && btn.isToggle && toggleStates[i]) {
                toggleStates[i] = false
                anyActive = true
                if (btn.pcKeyCode != 0 || btn.mouseButtonMask != 0) {
                    anyPcHeld = true
                }
            }
        }
        val hwResetFlags = hardwareKeyMapper.resetAll()
        if ((hwResetFlags and HardwareKeyMapper.RESET_ANY_HELD) != 0) {
            anyActive = true
        }
        if ((hwResetFlags and HardwareKeyMapper.RESET_ANY_PC_HELD) != 0) {
            anyPcHeld = true
        }
        if (anyPcHeld) {
            heldMouseButtons = MouseButtons.NONE
            pcInputSink?.onReleaseAll()
        }
        val prevTiltActive = tiltMapper?.isTiltEnabled == true
        tiltMapper?.resetSwitchState()
        val tiltResetChanged = prevTiltActive != (tiltMapper?.isTiltEnabled == true)
        return if (anyActive || anyPcHeld || tiltResetChanged) recomputeState() else false
    }

    fun snapshotPadState(): PadState = PadState(
        buttons = buttons,
        leftX = leftX,
        leftY = leftY,
        rightX = rightX,
        rightY = rightY,
        leftTrigger = leftTrigger,
        rightTrigger = rightTrigger,
    )

    fun stickSample(target: StickTarget): StickSample? {
        var stickSpec: StickSpec? = null
        var stickIdx = -1
        for (i in widgets.indices) {
            val w = widgets[i]
            if (w is StickWidget && w.target == target) {
                stickSpec = w.spec
                stickIdx = i
                break
            }
        }
        val spec = stickSpec ?: return null
        val slot = findPrimarySlotForWidget(stickIdx)
        val cache = if (target == StickTarget.LEFT) leftStickSampleCache else rightStickSampleCache
        return if (slot < 0) {
            StickMath.computeSampleInto(spec, 0f, 0f, 0f, 0f, engaged = false, out = cache)
        } else {
            StickMath.computeSampleInto(
                spec = spec,
                downX = pointerDownX[slot],
                downY = pointerDownY[slot],
                currentX = pointerCurX[slot],
                currentY = pointerCurY[slot],
                engaged = true,
                out = cache,
            )
        }
    }

    private fun findSlot(pointerId: Long): Int {
        for (i in 0 until MAX_POINTERS) {
            if (pointerActive[i] && pointerIds[i] == pointerId) return i
        }
        return -1
    }

    private fun findFreeSlot(): Int {
        for (i in 0 until MAX_POINTERS) {
            if (!pointerActive[i]) return i
        }
        return -1
    }

    private fun findPrimarySlotForWidget(widgetIdx: Int): Int {
        for (i in 0 until MAX_POINTERS) {
            if (pointerActive[i] && pointerWidgetIdx[i] == widgetIdx) return i
        }
        return -1
    }

    private fun isAnyGyroControlHeld(): Boolean {
        for (s in 0 until MAX_POINTERS) {
            if (!pointerActive[s]) continue
            val idx = pointerWidgetIdx[s]
            if (idx in widgets.indices && (widgets[idx] as? ButtonWidget)?.isGyroControl == true) {
                return true
            }
        }
        return false
    }

    private fun isAnyTiltControlHeld(): Boolean {
        for (s in 0 until MAX_POINTERS) {
            if (!pointerActive[s]) continue
            val idx = pointerWidgetIdx[s]
            if (idx in widgets.indices && (widgets[idx] as? ButtonWidget)?.isTiltControl == true) {
                return true
            }
        }
        return false
    }

    private fun isAnyRecenterControlHeld(): Boolean {
        for (s in 0 until MAX_POINTERS) {
            if (!pointerActive[s]) continue
            val idx = pointerWidgetIdx[s]
            if (idx in widgets.indices && (widgets[idx] as? ButtonWidget)?.isRecenterControl == true) {
                return true
            }
        }
        return false
    }

    private fun handleTouchpadDown(widgetIdx: Int, tp: TouchpadWidget, slot: Int, x: Float, y: Float) {
        val primary = tpPrimarySlot[widgetIdx]
        if (primary < 0) {
            tpPrimarySlot[widgetIdx] = slot
            tpSecondarySlot[widgetIdx] = -1
            tpFracX[widgetIdx] = 0f
            tpFracY[widgetIdx] = 0f
            tpFracScrollX[widgetIdx] = 0f
            tpFracScrollY[widgetIdx] = 0f
            tpMoved[widgetIdx] = false
            tpWasTwoFinger[widgetIdx] = false
            tpTwoFingerMoved[widgetIdx] = false
            val stripLeft = tp.hitShape.right - tp.hitShape.width * TouchpadWidget.SCROLL_STRIP_WIDTH_FRACTION
            val inStrip = x >= stripLeft
            tpScrollStripActive[widgetIdx] = inStrip
            val lastTapNs = tpLastTapUpNs[widgetIdx]
            val nowNs = if (!inStrip && lastTapNs != 0L) clock?.nowNs() ?: 0L else 0L
            if (!inStrip && tp.tapToClick && lastTapNs != 0L && nowNs != 0L &&
                nowNs - lastTapNs in 0L..DOUBLE_TAP_WINDOW_NS
            ) {
                tpLastTapUpNs[widgetIdx] = 0L
                tpPendingSingleTap[widgetIdx] = false
                tpDragLatched[widgetIdx] = true
                recomputeState()
            } else {
                if (nowNs != 0L && nowNs - lastTapNs > DOUBLE_TAP_WINDOW_NS) {
                    if (tpPendingSingleTap[widgetIdx]) {
                        tpPendingSingleTap[widgetIdx] = false
                        pcInputSink?.onMouseTap(MouseButtons.LEFT)
                    }
                    tpLastTapUpNs[widgetIdx] = 0L
                }
                prevWidgetPressed[widgetIdx] = true
                visualStateVersion++
            }
        } else if (tpSecondarySlot[widgetIdx] < 0 && primary != slot) {
            tpSecondarySlot[widgetIdx] = slot
            tpWasTwoFinger[widgetIdx] = true
            tpMoved[widgetIdx] = true
            tpTwoFingerMoved[widgetIdx] = false
            tpScrollStripActive[widgetIdx] = false
            tpFracScrollX[widgetIdx] = 0f
            tpFracScrollY[widgetIdx] = 0f
            val midX = (pointerCurX[primary] + x) * 0.5f
            val midY = (pointerCurY[primary] + y) * 0.5f
            tpLastMidX[widgetIdx] = midX
            tpLastMidY[widgetIdx] = midY
            tpTwoFingerStartMidX[widgetIdx] = midX
            tpTwoFingerStartMidY[widgetIdx] = midY
        }
    }

    private fun handleTouchpadMove(
        widgetIdx: Int,
        tp: TouchpadWidget,
        slot: Int,
        prevX: Float,
        prevY: Float,
        x: Float,
        y: Float,
    ) {
        val primary = tpPrimarySlot[widgetIdx]
        val secondary = tpSecondarySlot[widgetIdx]
        if (primary >= 0 && secondary >= 0) {
            val midX = (pointerCurX[primary] + pointerCurX[secondary]) * 0.5f
            val midY = (pointerCurY[primary] + pointerCurY[secondary]) * 0.5f
            if (!tpTwoFingerMoved[widgetIdx] &&
                (abs(midX - tpTwoFingerStartMidX[widgetIdx]) > TAP_SLOP_PX ||
                    abs(midY - tpTwoFingerStartMidY[widgetIdx]) > TAP_SLOP_PX)
            ) {
                tpTwoFingerMoved[widgetIdx] = true
            }
            if (!tp.twoFingerScroll) {
                tpLastMidX[widgetIdx] = midX
                tpLastMidY[widgetIdx] = midY
                return
            }
            val rawDx = midX - tpLastMidX[widgetIdx]
            val rawDy = midY - tpLastMidY[widgetIdx]
            tpLastMidX[widgetIdx] = midX
            tpLastMidY[widgetIdx] = midY
            val sign = if (tp.invertScroll) -1f else 1f
            val scale = tp.sensitivity * sign
            tpFracScrollX[widgetIdx] += rawDx * scale
            tpFracScrollY[widgetIdx] += rawDy * scale
            val ix = tpFracScrollX[widgetIdx].toInt()
            val iy = tpFracScrollY[widgetIdx].toInt()
            if (ix != 0 || iy != 0) {
                tpFracScrollX[widgetIdx] -= ix
                tpFracScrollY[widgetIdx] -= iy
                pcInputSink?.onMouseDelta(0, 0, ix, iy, heldMouseButtons)
            }
            return
        }
        if (slot != primary) return
        if (!tpMoved[widgetIdx]) {
            if (abs(x - pointerDownX[slot]) > TAP_SLOP_PX || abs(y - pointerDownY[slot]) > TAP_SLOP_PX) {
                tpMoved[widgetIdx] = true
            }
        }
        if (tpScrollStripActive[widgetIdx]) {
            val sign = if (tp.invertScroll) -1f else 1f
            tpFracScrollY[widgetIdx] += (y - prevY) * tp.sensitivity * sign
            val iy = tpFracScrollY[widgetIdx].toInt()
            if (iy != 0) {
                tpFracScrollY[widgetIdx] -= iy
                pcInputSink?.onMouseDelta(0, 0, 0, iy, heldMouseButtons)
            }
            return
        }
        tpFracX[widgetIdx] += (x - prevX) * tp.sensitivity
        tpFracY[widgetIdx] += (y - prevY) * tp.sensitivity
        val ix = tpFracX[widgetIdx].toInt()
        val iy = tpFracY[widgetIdx].toInt()
        if (ix != 0 || iy != 0) {
            tpFracX[widgetIdx] -= ix
            tpFracY[widgetIdx] -= iy
            pcInputSink?.onMouseDelta(ix, iy, 0, 0, heldMouseButtons)
        }
    }

    private fun handleTouchpadUp(widgetIdx: Int, tp: TouchpadWidget, slot: Int) {
        val primary = tpPrimarySlot[widgetIdx]
        val secondary = tpSecondarySlot[widgetIdx]
        if (slot == primary) {
            if (secondary >= 0) {
                tpPrimarySlot[widgetIdx] = secondary
                tpSecondarySlot[widgetIdx] = -1
                tpFracX[widgetIdx] = 0f
                tpFracY[widgetIdx] = 0f
                return
            }
            tpPrimarySlot[widgetIdx] = -1
        } else if (slot == secondary) {
            tpSecondarySlot[widgetIdx] = -1
            return
        } else {
            return
        }
        val wasDragLatched = tpDragLatched[widgetIdx]
        if (wasDragLatched) {
            tpDragLatched[widgetIdx] = false
            tpLastTapUpNs[widgetIdx] = 0L
            tpPendingSingleTap[widgetIdx] = false
            recomputeState()
        } else if (tp.tapToClick && tpWasTwoFinger[widgetIdx] && !tpTwoFingerMoved[widgetIdx]) {
            tpLastTapUpNs[widgetIdx] = 0L
            tpPendingSingleTap[widgetIdx] = false
            pcInputSink?.onMouseTap(MouseButtons.RIGHT)
        } else if (tp.tapToClick && !tpScrollStripActive[widgetIdx] && !tpMoved[widgetIdx] && !tpWasTwoFinger[widgetIdx]) {
            val c = clock
            if (c != null) {
                tpLastTapUpNs[widgetIdx] = c.nowNs()
                tpPendingSingleTap[widgetIdx] = true
            } else {
                tpLastTapUpNs[widgetIdx] = 0L
                tpPendingSingleTap[widgetIdx] = false
                pcInputSink?.onMouseTap(MouseButtons.LEFT)
            }
        } else {
            tpLastTapUpNs[widgetIdx] = 0L
            tpPendingSingleTap[widgetIdx] = false
        }
        tpFracX[widgetIdx] = 0f
        tpFracY[widgetIdx] = 0f
        tpFracScrollX[widgetIdx] = 0f
        tpFracScrollY[widgetIdx] = 0f
        tpMoved[widgetIdx] = false
        tpWasTwoFinger[widgetIdx] = false
        tpTwoFingerMoved[widgetIdx] = false
        tpScrollStripActive[widgetIdx] = false
        prevWidgetPressed[widgetIdx] = false
        visualStateVersion++
    }

    private fun recomputeState(): Boolean {
        var newButtons = PadButtons.NONE
        var newMouseButtons = MouseButtons.NONE
        var newLeftPacked = 0L
        var newRightPacked = 0L
        var hasLeftStick = false
        var hasRightStick = false
        var newLeftBaseX = findDefaultStickBase(StickTarget.LEFT, isX = true)
        var newLeftBaseY = findDefaultStickBase(StickTarget.LEFT, isX = false)
        var newRightBaseX = findDefaultStickBase(StickTarget.RIGHT, isX = true)
        var newRightBaseY = findDefaultStickBase(StickTarget.RIGHT, isX = false)
        var newLt = 0
        var newRt = 0

        for (i in widgets.indices) {
            currentTriggerValues[i] = 0
            val w = widgets[i]
            if (w is TouchpadWidget && tpDragLatched[i]) {
                newMouseButtons = newMouseButtons or MouseButtons.LEFT
            } else if (w is ButtonWidget && w.isToggle && toggleStates[i]) {
                newButtons = newButtons or (w.buttonMask and PadButtons.ALL_VALID)
                newMouseButtons = newMouseButtons or w.mouseButtonMask
            } else if (w is TriggerWidget && w.spec.sticky && stickyTriggerValues[i] > 0) {
                if (w.spec.mode == TriggerMode.BUTTON || findPrimarySlotForWidget(i) < 0) {
                    currentTriggerValues[i] = stickyTriggerValues[i]
                    if (w.spec.target == TriggerTarget.LEFT) {
                        newLt = max(newLt, stickyTriggerValues[i])
                    } else {
                        newRt = max(newRt, stickyTriggerValues[i])
                    }
                }
            } else if (w is DpadWidget) {
                var activeSlot = -1
                for (s in 0 until MAX_POINTERS) {
                    if (pointerActive[s] && pointerWidgetIdx[s] == i) {
                        activeSlot = s
                        break
                    }
                }
                if (activeSlot < 0) {
                    dpadPrevMasks[i] = PadButtons.NONE
                }
            }
        }

        for (s in 0 until MAX_POINTERS) {
            if (!pointerActive[s]) continue
            val widgetIdx = pointerWidgetIdx[s]
            if (widgetIdx !in widgets.indices) continue
            when (val w = widgets[widgetIdx]) {
                is ButtonWidget -> {
                    newButtons = newButtons or (w.buttonMask and PadButtons.ALL_VALID)
                    newMouseButtons = newMouseButtons or w.mouseButtonMask
                }
                is TouchpadWidget -> Unit
                is StickWidget -> {
                    if (w.target == StickTarget.LEFT && !hasLeftStick) {
                        hasLeftStick = true
                        newLeftBaseX = StickMath.visualBaseX(w.spec, pointerDownX[s], engaged = true)
                        newLeftBaseY = StickMath.visualBaseY(w.spec, pointerDownY[s], engaged = true)
                        newLeftPacked = StickMath.computePacked(
                            w.spec,
                            pointerDownX[s],
                            pointerDownY[s],
                            pointerCurX[s],
                            pointerCurY[s],
                        )
                    } else if (w.target == StickTarget.RIGHT && !hasRightStick) {
                        hasRightStick = true
                        newRightBaseX = StickMath.visualBaseX(w.spec, pointerDownX[s], engaged = true)
                        newRightBaseY = StickMath.visualBaseY(w.spec, pointerDownY[s], engaged = true)
                        newRightPacked = StickMath.computePacked(
                            w.spec,
                            pointerDownX[s],
                            pointerDownY[s],
                            pointerCurX[s],
                            pointerCurY[s],
                        )
                    }
                }
                is DpadWidget -> {
                    if (findPrimarySlotForWidget(widgetIdx) == s) {
                        val mask = DpadMath.compute8Way(
                            dx = pointerCurX[s] - w.cx,
                            dy = pointerCurY[s] - w.cy,
                            previousMask = dpadPrevMasks[widgetIdx],
                            deadzoneRadius = w.deadzoneRadius,
                            angularHysteresisDeg = w.angularHysteresisDeg,
                            radialHysteresisRatio = w.radialHysteresisRatio,
                        )
                        dpadPrevMasks[widgetIdx] = mask
                        newButtons = newButtons or mask
                    }
                }
                is TriggerWidget -> {
                    val value = if (w.spec.sticky && w.spec.mode == TriggerMode.BUTTON) {
                        stickyTriggerValues[widgetIdx]
                    } else {
                        TriggerMath.compute(
                            spec = w.spec,
                            x = pointerCurX[s],
                            y = pointerCurY[s],
                            zone = w.hitShape,
                            pressed = true,
                        )
                    }
                    if (value > currentTriggerValues[widgetIdx]) {
                        currentTriggerValues[widgetIdx] = value
                    }
                    if (w.spec.target == TriggerTarget.LEFT) {
                        newLt = max(newLt, value)
                    } else {
                        newRt = max(newRt, value)
                    }
                }
            }
        }

        if (!hardwareKeyMapper.isEmpty) {
            newButtons = newButtons or hardwareKeyMapper.heldGamepadButtons()
            newMouseButtons = newMouseButtons or hardwareKeyMapper.heldMouseButtons()
            newLt = max(newLt, hardwareKeyMapper.heldLeftTrigger())
            newRt = max(newRt, hardwareKeyMapper.heldRightTrigger())
        }

        val rawTouchLX = StickMath.unpackX(newLeftPacked)
        val rawTouchLY = StickMath.unpackY(newLeftPacked)
        val rawTouchRX = StickMath.unpackX(newRightPacked)
        val rawTouchRY = StickMath.unpackY(newRightPacked)

        val mapper = gyroMapper
        val isDsuMode = mapper?.config?.motionOutput == MotionOutput.DSU
        val tMapper = tiltMapper
        if (tMapper != null) {
            tMapper.setHoldPressed(isAnyTiltControlHeld())
            if (!isDsuMode && tMapper.isTiltEnabled) {
                when (tMapper.config.tiltTargetAxis) {
                    TiltOutputAxis.LEFT_X, TiltOutputAxis.LEFT_Y -> {
                        newLeftPacked = tMapper.combineLeftStickPacked(
                            StickMath.unpackX(newLeftPacked),
                            StickMath.unpackY(newLeftPacked),
                        )
                    }
                    TiltOutputAxis.RIGHT_X, TiltOutputAxis.RIGHT_Y -> {
                        newRightPacked = tMapper.combineRightStickPacked(
                            StickMath.unpackX(newRightPacked),
                            StickMath.unpackY(newRightPacked),
                        )
                    }
                }
            }
        }

        if (mapper != null) {
            mapper.setHoldPressed(isAnyGyroControlHeld())
            if (!isDsuMode) {
                newRightPacked = mapper.combineRightStickPacked(
                    StickMath.unpackX(newRightPacked),
                    StickMath.unpackY(newRightPacked),
                )
            }
        }
        val gyroActive = mapper?.isGyroEnabled == true
        val tiltActive = tMapper?.isTiltEnabled == true
        val recenterHeld = isAnyRecenterControlHeld()

        val newLX = StickMath.unpackX(newLeftPacked)
        val newLY = StickMath.unpackY(newLeftPacked)
        val newRX = StickMath.unpackX(newRightPacked)
        val newRY = StickMath.unpackY(newRightPacked)

        val changed = newButtons != buttons ||
            newLX != leftX ||
            newLY != leftY ||
            newRX != rightX ||
            newRY != rightY ||
            newLt != leftTrigger ||
            newRt != rightTrigger

        if (newMouseButtons != heldMouseButtons) {
            heldMouseButtons = newMouseButtons
            pcInputSink?.onMouseButtonsChanged(newMouseButtons)
        }

        var anyWidgetPressedChanged = false
        for (i in widgets.indices) {
            val nowPressed = isWidgetPressed(i)
            val nowLocked = isTriggerLocked(i)
            val nowTrigVal = currentTriggerValues[i]
            if (nowPressed != prevWidgetPressed[i] ||
                nowLocked != prevTriggerLocked[i] ||
                nowTrigVal != prevTriggerValues[i]
            ) {
                prevWidgetPressed[i] = nowPressed
                prevTriggerLocked[i] = nowLocked
                prevTriggerValues[i] = nowTrigVal
                anyWidgetPressedChanged = true
            }
        }

        val visualChanged = changed ||
            anyWidgetPressedChanged ||
            gyroActive != lastGyroActive ||
            tiltActive != lastTiltActive ||
            recenterHeld != lastRecenterHeld ||
            hasLeftStick != leftStickEngaged ||
            newLeftBaseX != leftStickBaseX ||
            newLeftBaseY != leftStickBaseY ||
            hasRightStick != rightStickEngaged ||
            newRightBaseX != rightStickBaseX ||
            newRightBaseY != rightStickBaseY

        buttons = newButtons
        leftX = newLX
        leftY = newLY
        rightX = newRX
        rightY = newRY
        touchLeftX = rawTouchLX
        touchLeftY = rawTouchLY
        touchRightX = rawTouchRX
        touchRightY = rawTouchRY
        leftTrigger = newLt
        rightTrigger = newRt
        lastGyroActive = gyroActive
        lastTiltActive = tiltActive
        lastRecenterHeld = recenterHeld
        leftStickEngaged = hasLeftStick
        leftStickBaseX = newLeftBaseX
        leftStickBaseY = newLeftBaseY
        rightStickEngaged = hasRightStick
        rightStickBaseX = newRightBaseX
        rightStickBaseY = newRightBaseY
        if (visualChanged) {
            visualStateVersion++
        }
        return changed
    }

    companion object {
        const val MAX_POINTERS: Int = 32
        const val NO_WIDGET: Int = -1
        const val TAP_SLOP_PX: Float = 8f
        const val DOUBLE_TAP_WINDOW_NS: Long = 220_000_000L
        private const val STICKY_START_EDGE_CLEAR_FRAC: Float = 0.12f

        private fun sliderNormalizedProgress(x: Float, y: Float, zone: RectZone, axis: SliderAxis): Float {
            if (!x.isFinite() || !y.isFinite() || zone.width <= 0f || zone.height <= 0f) return 0f
            val raw = when (axis) {
                SliderAxis.VERTICAL_DOWN -> (y - zone.top) / zone.height
                SliderAxis.VERTICAL_UP -> (zone.bottom - y) / zone.height
                SliderAxis.HORIZONTAL_RIGHT -> (x - zone.left) / zone.width
                SliderAxis.HORIZONTAL_LEFT -> (zone.right - x) / zone.width
            }
            return if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f
        }

        fun evaluateEvents(widgets: Array<InputWidget>, events: Iterable<PointerEvent>): PadState {
            val processor = MultiTouchProcessor(widgets)
            for (ev in events) {
                when (ev.action) {
                    PointerAction.DOWN -> processor.onPointerDown(ev.pointerId, ev.x, ev.y)
                    PointerAction.MOVE -> processor.onPointerMove(ev.pointerId, ev.x, ev.y)
                    PointerAction.UP -> processor.onPointerUp(ev.pointerId)
                    PointerAction.CANCEL -> processor.resetAll()
                }
            }
            return processor.snapshotPadState()
        }
    }
}
