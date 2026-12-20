package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.motion.TiltOutputAxis
import io.github.adyan5786.phantompad.core.pad.PadButtons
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
 * Key, MouseButton, and MouseMove are reserved for future phases: v1 ignores them
 * at runtime with a decode warning and preserves them verbatim on save.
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
    @SerialName("Recenter")
    data object Recenter : LayoutAction

    @Serializable
    @SerialName("Key")
    data class Key(
        val keyCode: String,
        val modifiers: List<String> = emptyList(),
    ) : LayoutAction {
        override val isReserved: Boolean get() = true
    }

    @Serializable
    @SerialName("MouseButton")
    data class MouseButton(
        val button: String,
    ) : LayoutAction {
        override val isReserved: Boolean get() = true
    }

    @Serializable
    @SerialName("MouseMove")
    data class MouseMove(
        val dx: Float,
        val dy: Float,
    ) : LayoutAction {
        override val isReserved: Boolean get() = true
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
