package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.PcActionAllowlist
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.protocol.KeyboardModifiers
import io.github.adyan5786.phantompad.core.protocol.MouseButtons

/**
 * Pre-allocated, zero-allocation mapper from Android hardware keyCodes to
 * held gamepad buttons, analog triggers, PC keyboard events, and PC mouse buttons.
 */
class HardwareKeyMapper(bindings: List<HardwareKeyBinding>) {
    private val count: Int = bindings.size
    private val keyCodes = IntArray(count)
    private val held = BooleanArray(count)
    private val gamepadMasks = IntArray(count)
    private val triggerTargets = IntArray(count)
    private val pcKeyCodes = IntArray(count)
    private val pcKeyModifiers = IntArray(count)
    private val mouseButtonMasks = IntArray(count)

    init {
        for (i in 0 until count) {
            val binding = bindings[i]
            keyCodes[i] = binding.keyCode
            when (val action = binding.action) {
                is LayoutAction.GamepadButton -> {
                    var mask = action.button.mask
                    for (j in action.chord.indices) {
                        mask = mask or action.chord[j].mask
                    }
                    gamepadMasks[i] = mask and PadButtons.ALL_VALID
                }
                is LayoutAction.Trigger -> {
                    triggerTargets[i] = if (action.target == TriggerTarget.LEFT) TRIGGER_LEFT else TRIGGER_RIGHT
                }
                is LayoutAction.Key -> {
                    val resolved = PcActionAllowlist.resolveKeyCode(action.keyCode)
                    if (resolved != null) {
                        pcKeyCodes[i] = resolved.code
                        pcKeyModifiers[i] = PcActionAllowlist.resolveModifiersMask(action.modifiers)
                    } else {
                        pcKeyModifiers[i] = KeyboardModifiers.NONE
                    }
                }
                is LayoutAction.MouseButton -> {
                    mouseButtonMasks[i] = PcActionAllowlist.resolveMouseButtonMask(action.button)
                }
                else -> Unit
            }
        }
    }

    val isEmpty: Boolean get() = count == 0

    fun hasBinding(androidKeyCode: Int): Boolean = indexOf(androidKeyCode) >= 0

    fun onKeyDown(androidKeyCode: Int, pcInputSink: PcInputSink?): Boolean {
        val idx = indexOf(androidKeyCode)
        if (idx < 0 || held[idx]) return false
        held[idx] = true
        val pcKey = pcKeyCodes[idx]
        if (pcKey != 0) {
            pcInputSink?.onKeyEvent(pcKey, pcKeyModifiers[idx], true)
        }
        return true
    }

    fun onKeyUp(androidKeyCode: Int, pcInputSink: PcInputSink?): Boolean {
        val idx = indexOf(androidKeyCode)
        if (idx < 0 || !held[idx]) return false
        held[idx] = false
        val pcKey = pcKeyCodes[idx]
        if (pcKey != 0) {
            pcInputSink?.onKeyEvent(pcKey, pcKeyModifiers[idx], false)
        }
        return true
    }

    fun heldGamepadButtons(): Int {
        var mask = PadButtons.NONE
        for (i in 0 until count) {
            if (held[i]) mask = mask or gamepadMasks[i]
        }
        return mask
    }

    fun heldLeftTrigger(): Int {
        for (i in 0 until count) {
            if (held[i] && triggerTargets[i] == TRIGGER_LEFT) return TRIGGER_FULL
        }
        return 0
    }

    fun heldRightTrigger(): Int {
        for (i in 0 until count) {
            if (held[i] && triggerTargets[i] == TRIGGER_RIGHT) return TRIGGER_FULL
        }
        return 0
    }

    fun heldMouseButtons(): Int {
        var mask = MouseButtons.NONE
        for (i in 0 until count) {
            if (held[i]) mask = mask or mouseButtonMasks[i]
        }
        return mask
    }

    /**
     * Releases all held hardware keys. Returns bit flags:
     * - [RESET_ANY_HELD] if any hardware key was held
     * - [RESET_ANY_PC_HELD] if any held key had a PC keyboard or mouse action
     */
    fun resetAll(): Int {
        var flags = 0
        for (i in 0 until count) {
            if (held[i]) {
                held[i] = false
                flags = flags or RESET_ANY_HELD
                if (pcKeyCodes[i] != 0 || mouseButtonMasks[i] != 0) {
                    flags = flags or RESET_ANY_PC_HELD
                }
            }
        }
        return flags
    }

    private fun indexOf(androidKeyCode: Int): Int {
        for (i in 0 until count) {
            if (keyCodes[i] == androidKeyCode) return i
        }
        return -1
    }

    companion object {
        private const val TRIGGER_NONE = 0
        private const val TRIGGER_LEFT = 1
        private const val TRIGGER_RIGHT = 2
        private const val TRIGGER_FULL = 255
        const val RESET_ANY_HELD = 1
        const val RESET_ANY_PC_HELD = 2
    }
}
