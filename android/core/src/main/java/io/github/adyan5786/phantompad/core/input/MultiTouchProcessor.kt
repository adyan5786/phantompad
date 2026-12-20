package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.GyroStickMapper
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.motion.TiltOutputAxis
import io.github.adyan5786.phantompad.core.motion.TiltSteerMapper
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.PadState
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
) {
    private val pointerIds = LongArray(MAX_POINTERS)
    private val pointerActive = BooleanArray(MAX_POINTERS)
    private val pointerWidgetIdx = IntArray(MAX_POINTERS) { NO_WIDGET }
    private val pointerDownX = FloatArray(MAX_POINTERS)
    private val pointerDownY = FloatArray(MAX_POINTERS)
    private val pointerCurX = FloatArray(MAX_POINTERS)
    private val pointerCurY = FloatArray(MAX_POINTERS)

    private val dpadPrevMasks = IntArray(widgets.size)
    private val toggleStates = BooleanArray(widgets.size)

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
    private var lastRecenterHeld: Boolean = false

    init {
        if (widgets.isNotEmpty() && gyroMapper != null) {
            gyroMapper.hasGyroWidget = widgets.any { it is ButtonWidget && it.isGyroControl }
        }
    }

    val isGyroActive: Boolean
        get() = gyroMapper?.isGyroEnabled == true

    fun gyroVisualLook(): GyroVisualLook = when {
        gyroMapper == null || gyroMapper.config.gyroMode == GyroMode.OFF -> GyroVisualLook.DISABLED
        gyroMapper.isGyroEnabled -> GyroVisualLook.ON
        else -> GyroVisualLook.OFF
    }

    fun widgetColorRole(visual: WidgetVisual): WidgetColorRole =
        if (visual.isGyroControl) {
            if (gyroVisualLook() == GyroVisualLook.ON) WidgetColorRole.ACCENT else WidgetColorRole.NEUTRAL
        } else {
            visual.colorRole
        }

    fun widgetDisplayLabel(visual: WidgetVisual): String =
        if (visual.isGyroControl) {
            val isDsu = gyroMapper?.config?.motionOutput == MotionOutput.DSU
            when (gyroVisualLook()) {
                GyroVisualLook.ON -> if (isDsu) "MOTION ON" else "GYRO ON"
                GyroVisualLook.OFF -> if (isDsu) "MOTION OFF" else "GYRO OFF"
                GyroVisualLook.DISABLED -> visual.label
            }
        } else {
            visual.label
        }

    fun syncGyroState(): Boolean = recomputeState()

    fun isWidgetPressed(widgetIdx: Int): Boolean {
        if (widgetIdx !in widgets.indices) return false
        val w = widgets[widgetIdx]
        if (w is ButtonWidget && w.isGyroControl && gyroMapper != null) {
            return gyroMapper.isGyroEnabled
        }
        if (w is ButtonWidget && w.isToggle) {
            return toggleStates[widgetIdx]
        }
        return findPrimarySlotForWidget(widgetIdx) >= 0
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
        val isRecenterCtrl = btn?.isRecenterControl == true
        val wasGyroHeld = if (isGyroCtrl) isAnyGyroControlHeld() else false
        pointerIds[slot] = pointerId
        pointerActive[slot] = true
        pointerWidgetIdx[slot] = widgetIdx
        pointerDownX[slot] = x
        pointerDownY[slot] = y
        pointerCurX[slot] = x
        pointerCurY[slot] = y
        if (widgetIdx < 0) return false
        if (btn?.isToggle == true && !isGyroCtrl && !isRecenterCtrl) {
            toggleStates[widgetIdx] = !toggleStates[widgetIdx]
        }
        if (isGyroCtrl && !wasGyroHeld && gyroMapper?.config?.gyroMode == GyroMode.TOGGLE) {
            gyroMapper.onTogglePressed()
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
        if (pointerCurX[slot] == x && pointerCurY[slot] == y) return false
        pointerCurX[slot] = x
        pointerCurY[slot] = y
        val widget = widgets[widgetIdx]
        if (widget is ButtonWidget) return false
        return recomputeState()
    }

    fun onPointerUp(pointerId: Long): Boolean {
        val slot = findSlot(pointerId)
        if (slot < 0) return false
        val wasOwned = pointerWidgetIdx[slot] >= 0
        pointerActive[slot] = false
        pointerWidgetIdx[slot] = NO_WIDGET
        return if (wasOwned) recomputeState() else false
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
        }
        return if (anyActive) recomputeState() else false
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
        return if (slot < 0) {
            StickMath.computeSample(spec, 0f, 0f, 0f, 0f, engaged = false)
        } else {
            StickMath.computeSample(
                spec = spec,
                downX = pointerDownX[slot],
                downY = pointerDownY[slot],
                currentX = pointerCurX[slot],
                currentY = pointerCurY[slot],
                engaged = true,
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

    private fun recomputeState(): Boolean {
        var newButtons = PadButtons.NONE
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
            val w = widgets[i]
            if (w is ButtonWidget && w.isToggle && toggleStates[i]) {
                newButtons = newButtons or (w.buttonMask and PadButtons.ALL_VALID)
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
                }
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
                    val value = TriggerMath.compute(
                        spec = w.spec,
                        x = pointerCurX[s],
                        y = pointerCurY[s],
                        zone = w.hitShape,
                        pressed = true,
                    )
                    if (w.spec.target == TriggerTarget.LEFT) {
                        newLt = max(newLt, value)
                    } else {
                        newRt = max(newRt, value)
                    }
                }
            }
        }

        val rawTouchLX = StickMath.unpackX(newLeftPacked)
        val rawTouchLY = StickMath.unpackY(newLeftPacked)
        val rawTouchRX = StickMath.unpackX(newRightPacked)
        val rawTouchRY = StickMath.unpackY(newRightPacked)

        val mapper = gyroMapper
        val isDsuMode = mapper?.config?.motionOutput == MotionOutput.DSU
        val tMapper = tiltMapper
        if (!isDsuMode && tMapper != null && tMapper.isTiltEnabled) {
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

        val visualChanged = changed ||
            gyroActive != lastGyroActive ||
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
