package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.motion.TiltOutputAxis
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.protocol.KeyboardModifiers
import io.github.adyan5786.phantompad.core.protocol.MouseButtons
import io.github.adyan5786.phantompad.core.protocol.PcKeyCode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class GamepadButtonId(val mask: Int) {
    A(PadButtons.A),
    B(PadButtons.B),
    X(PadButtons.X),
    Y(PadButtons.Y),
    LB(PadButtons.LB),
    RB(PadButtons.RB),
    BACK(PadButtons.BACK),
    START(PadButtons.START),
    L_STICK(PadButtons.L_STICK),
    R_STICK(PadButtons.R_STICK),
    D_UP(PadButtons.D_UP),
    D_DOWN(PadButtons.D_DOWN),
    D_LEFT(PadButtons.D_LEFT),
    D_RIGHT(PadButtons.D_RIGHT),
    GUIDE(PadButtons.GUIDE),
}

/**
 * Polymorphic widget action.
 * Key, MouseButton, and MouseMove are active PC input actions mapped to allowlisted
 * protocol codes; unknown names warn cleanly during validation.
 */
@Serializable
sealed interface LayoutAction {
    val isReserved: Boolean get() = false

    @Serializable
    @SerialName("GamepadButton")
    data class GamepadButton(
        val button: GamepadButtonId,
        val chord: List<GamepadButtonId> = emptyList(),
    ) : LayoutAction

    @Serializable
    @SerialName("GamepadAxis")
    data class GamepadAxis(
        val axis: TiltOutputAxis,
        val value: Float = 1.0f,
    ) : LayoutAction

    @Serializable
    @SerialName("Trigger")
    data class Trigger(
        val target: TriggerTarget,
    ) : LayoutAction

    @Serializable
    @SerialName("Macro")
    data class Macro(
        val macroId: String,
    ) : LayoutAction

    @Serializable
    @SerialName("MotionSwitch")
    data object MotionSwitch : LayoutAction

    @Serializable
    @SerialName("TiltSwitch")
    data object TiltSwitch : LayoutAction

    @Serializable
    @SerialName("Recenter")
    data object Recenter : LayoutAction

    @Serializable
    @SerialName("Key")
    data class Key(
        val keyCode: String,
        val modifiers: List<String> = emptyList(),
    ) : LayoutAction

    @Serializable
    @SerialName("MouseButton")
    data class MouseButton(
        val button: String,
    ) : LayoutAction

    @Serializable
    @SerialName("MouseMove")
    data class MouseMove(
        val dx: Float,
        val dy: Float,
    ) : LayoutAction
}

object PcActionAllowlist {
    private val keysByName: Map<String, PcKeyCode> = buildMap(PcKeyCode.entries.size) {
        for (entry in PcKeyCode.entries) {
            if (entry != PcKeyCode.NONE) {
                put(entry.name, entry)
            }
        }
    }

    fun resolveKeyCode(raw: String): PcKeyCode? {
        val normalized = raw.trim().uppercase()
        if (normalized.isEmpty()) return null
        val stripped = if (normalized.startsWith("KEY_")) normalized.substring(4) else normalized
        return keysByName[stripped]
    }

    fun resolveModifierMask(raw: String): Int = when (raw.trim().uppercase()) {
        "CTRL", "CONTROL" -> KeyboardModifiers.CTRL
        "SHIFT" -> KeyboardModifiers.SHIFT
        "ALT" -> KeyboardModifiers.ALT
        "WIN", "META", "SUPER" -> KeyboardModifiers.WIN
        else -> KeyboardModifiers.NONE
    }

    fun resolveModifiersMask(modifiers: List<String>): Int {
        var mask = KeyboardModifiers.NONE
        for (i in modifiers.indices) {
            mask = mask or resolveModifierMask(modifiers[i])
        }
        return mask
    }

    fun resolveMouseButtonMask(raw: String): Int = when (raw.trim().uppercase()) {
        "LEFT" -> MouseButtons.LEFT
        "RIGHT" -> MouseButtons.RIGHT
        "MIDDLE" -> MouseButtons.MIDDLE
        "BACK" -> MouseButtons.BACK
        "FORWARD" -> MouseButtons.FORWARD
        else -> MouseButtons.NONE
    }
}

@Serializable
enum class MacroStepType {
    PRESS,
    RELEASE,
    WAIT,
}

@Serializable
enum class MacroMode {
    ONCE,
    HOLD_REPEAT,
    TOGGLE,
}

@Serializable
data class MacroStep(
    val type: MacroStepType,
    val button: GamepadButtonId? = null,
    val durationMs: Int = 0,
)

@Serializable
data class MacroDefinition(
    val id: String,
    val name: String,
    val steps: List<MacroStep>,
    val mode: MacroMode = MacroMode.ONCE,
    val repeatRateHz: Float = 10.0f,
)
