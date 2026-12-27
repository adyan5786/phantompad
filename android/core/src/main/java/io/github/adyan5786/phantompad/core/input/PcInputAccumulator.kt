package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.protocol.MouseButtons

interface PcInputSink {
    fun onKeyEvent(keyCode: Int, modifiers: Int, isDown: Boolean)
    fun onMouseDelta(dx: Int, dy: Int, scrollX: Int, scrollY: Int, buttons: Int)
    fun onMouseButtonsChanged(buttons: Int)
    fun onMouseTap(button: Int) {}
    fun onReleaseAll()
}

class MutableKeyEvent(
    var keyCode: Int = 0,
    var modifiers: Int = 0,
    var isDown: Boolean = false,
)

class MutableMouseState(
    var dx: Int = 0,
    var dy: Int = 0,
    var scrollX: Int = 0,
    var scrollY: Int = 0,
    var buttons: Int = MouseButtons.NONE,
    var tapMask: Int = MouseButtons.NONE,
)

/**
 * Pre-allocated, zero-allocation PC keyboard and coalesced mouse accumulator.
 * Safe to drive directly from [MultiTouchProcessor] on touch hot paths.
 */
class PcInputAccumulator : PcInputSink {
    private val keyCodes = IntArray(MAX_KEY_EVENTS)
    private val keyModifiers = IntArray(MAX_KEY_EVENTS)
    private val keyDown = BooleanArray(MAX_KEY_EVENTS)
    private var keyHead = 0
    private var keyTail = 0
    var keyEventCount: Int = 0
        private set

    private val heldKeyCodes = IntArray(MAX_HELD_KEYS)
    private val heldKeyModifiers = IntArray(MAX_HELD_KEYS)
    private var heldKeyCount = 0

    var mouseDx: Int = 0
        private set
    var mouseDy: Int = 0
        private set
    var scrollX: Int = 0
        private set
    var scrollY: Int = 0
        private set
    var mouseButtons: Int = MouseButtons.NONE
        private set
    var tapMask: Int = MouseButtons.NONE
        private set
    var hasMouseUpdate: Boolean = false
        private set

    override fun onKeyEvent(keyCode: Int, modifiers: Int, isDown: Boolean) {
        if (keyCode == 0) return
        if (isDown) {
            trackKeyDown(keyCode, modifiers)
        } else {
            trackKeyUp(keyCode, modifiers)
        }
        enqueueKey(keyCode, modifiers, isDown)
    }

    override fun onMouseDelta(dx: Int, dy: Int, scrollX: Int, scrollY: Int, buttons: Int) {
        val changed = dx != 0 || dy != 0 || scrollX != 0 || scrollY != 0 || buttons != mouseButtons
        mouseDx += dx
        mouseDy += dy
        this.scrollX += scrollX
        this.scrollY += scrollY
        mouseButtons = buttons
        if (changed) hasMouseUpdate = true
    }

    override fun onMouseButtonsChanged(buttons: Int) {
        if (buttons != mouseButtons) {
            mouseButtons = buttons
            hasMouseUpdate = true
        }
    }

    override fun onMouseTap(button: Int) {
        if (button != MouseButtons.NONE) {
            tapMask = tapMask or button
            hasMouseUpdate = true
        }
    }

    override fun onReleaseAll() {
        for (i in 0 until heldKeyCount) {
            enqueueKey(heldKeyCodes[i], heldKeyModifiers[i], isDown = false)
        }
        heldKeyCount = 0
        mouseDx = 0
        mouseDy = 0
        scrollX = 0
        scrollY = 0
        tapMask = MouseButtons.NONE
        if (mouseButtons != MouseButtons.NONE) {
            mouseButtons = MouseButtons.NONE
            hasMouseUpdate = true
        }
    }

    fun pollKeyEvent(out: MutableKeyEvent): Boolean {
        if (keyEventCount == 0) return false
        out.keyCode = keyCodes[keyHead]
        out.modifiers = keyModifiers[keyHead]
        out.isDown = keyDown[keyHead]
        keyHead = (keyHead + 1) % MAX_KEY_EVENTS
        keyEventCount--
        return true
    }

    fun flushMouse(out: MutableMouseState): Boolean {
        if (!hasMouseUpdate) return false
        out.dx = mouseDx
        out.dy = mouseDy
        out.scrollX = scrollX
        out.scrollY = scrollY
        out.buttons = mouseButtons
        out.tapMask = tapMask
        mouseDx = 0
        mouseDy = 0
        scrollX = 0
        scrollY = 0
        tapMask = MouseButtons.NONE
        hasMouseUpdate = false
        return true
    }

    fun reset() {
        keyHead = 0
        keyTail = 0
        keyEventCount = 0
        heldKeyCount = 0
        mouseDx = 0
        mouseDy = 0
        scrollX = 0
        scrollY = 0
        mouseButtons = MouseButtons.NONE
        tapMask = MouseButtons.NONE
        hasMouseUpdate = false
    }

    private fun enqueueKey(keyCode: Int, modifiers: Int, isDown: Boolean) {
        if (keyEventCount == MAX_KEY_EVENTS) {
            keyHead = (keyHead + 1) % MAX_KEY_EVENTS
            keyEventCount--
        }
        keyCodes[keyTail] = keyCode
        keyModifiers[keyTail] = modifiers
        keyDown[keyTail] = isDown
        keyTail = (keyTail + 1) % MAX_KEY_EVENTS
        keyEventCount++
    }

    private fun trackKeyDown(keyCode: Int, modifiers: Int) {
        for (i in 0 until heldKeyCount) {
            if (heldKeyCodes[i] == keyCode && heldKeyModifiers[i] == modifiers) return
        }
        if (heldKeyCount < MAX_HELD_KEYS) {
            heldKeyCodes[heldKeyCount] = keyCode
            heldKeyModifiers[heldKeyCount] = modifiers
            heldKeyCount++
        }
    }

    private fun trackKeyUp(keyCode: Int, modifiers: Int) {
        for (i in 0 until heldKeyCount) {
            if (heldKeyCodes[i] == keyCode && heldKeyModifiers[i] == modifiers) {
                val last = heldKeyCount - 1
                heldKeyCodes[i] = heldKeyCodes[last]
                heldKeyModifiers[i] = heldKeyModifiers[last]
                heldKeyCount = last
                return
            }
        }
    }

    companion object {
        const val MAX_KEY_EVENTS: Int = 32
        const val MAX_HELD_KEYS: Int = 16
    }
}
