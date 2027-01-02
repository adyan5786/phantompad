package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.ResponseCurve
import io.github.adyan5786.phantompad.core.input.ResponseCurveType
import io.github.adyan5786.phantompad.core.input.SliderAxis
import io.github.adyan5786.phantompad.core.input.StickDeadzoneShape
import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.TriggerMode
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import kotlinx.serialization.Serializable

@Serializable
enum class LayoutOrientation {
    LANDSCAPE,
    PORTRAIT,
    AUTO,
}

@Serializable
enum class WidgetType {
    STICK,
    TRIGGER,
    BUTTON,
    DPAD,
    TOUCHPAD,
}

@Serializable
enum class ButtonInputMode {
    HOLD,
    TOGGLE,
}

@Serializable
data class NormalizedRect(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
)

@Serializable
data class NormalizedPoint(
    val x: Float,
    val y: Float,
)

@Serializable
data class LayoutBackground(
    val assetId: String,
    val dimAlpha: Float = DEFAULT_DIM_ALPHA,
) {
    companion object {
        const val DEFAULT_DIM_ALPHA: Float = 0.55f
        const val MIN_DIM_ALPHA: Float = 0.0f
        const val MAX_DIM_ALPHA: Float = 0.9f
    }
}

@Serializable
data class LayoutVariant(
    val widgets: List<LayoutWidget> = emptyList(),
    val menuPosition: NormalizedPoint? = null,
)

@Serializable
data class ResponseCurveSpec(
    val type: ResponseCurveType = ResponseCurveType.LINEAR,
    val param: Float = 1.0f,
) {
    fun toResponseCurve(): ResponseCurve = ResponseCurve(type = type, param = param)

    companion object {
        fun fromResponseCurve(curve: ResponseCurve): ResponseCurveSpec =
            ResponseCurveSpec(type = curve.type, param = curve.param)
    }
}

@Serializable
data class WidgetVisibilitySpec(
    val motionOutput: MotionOutput? = null,
    val gyroModes: List<GyroMode>? = null,
    val motionActive: Boolean? = null,
    val tiltEnabled: Boolean? = null,
)

@Serializable
data class StickOptions(
    val target: StickTarget? = null,
    val originMode: StickOriginMode = StickOriginMode.FIXED,
    val touchZone: NormalizedRect? = null,
    val travelRadius: Float = 0.08f,
    val deadzone: Float = 0.10f,
    val curve: ResponseCurveSpec = ResponseCurveSpec(),
    val outerClamp: Float = 1.0f,
    val deadzoneShape: StickDeadzoneShape = StickDeadzoneShape.RADIAL,
    val outerDeadzone: Float = 0.0f,
)

@Serializable
data class TriggerOptions(
    val mode: TriggerMode = TriggerMode.BUTTON,
    val axis: SliderAxis = SliderAxis.VERTICAL_DOWN,
    val deadzone: Float = 0.0f,
    val sticky: Boolean = false,
    val hairTriggerThreshold: Float = 1.0f,
)

@Serializable
data class ButtonOptions(
    val mode: ButtonInputMode = ButtonInputMode.HOLD,
)

@Serializable
data class DpadOptions(
    val deadzoneRatio: Float = DEFAULT_DEADZONE_RATIO,
    val angularHysteresisDeg: Float = 6.0f,
    val radialHysteresisRatio: Float = 0.15f,
) {
    companion object {
        const val DEFAULT_DEADZONE_RATIO: Float = 0.20f
    }
}

@Serializable
data class TouchpadOptions(
    val sensitivity: Float = DEFAULT_SENSITIVITY,
    val tapToClick: Boolean = true,
    val twoFingerScroll: Boolean = true,
    val invertScroll: Boolean = false,
    val scrollStrip: Boolean = true,
    val clickZones: Boolean = false,
    val inertia: Boolean = true,
    val acceleration: Boolean = true,
    val pinchZoom: Boolean = true,
    val gestures: Boolean = true,
) {
    companion object {
        const val DEFAULT_SENSITIVITY: Float = 1.0f
        const val MAX_SENSITIVITY: Float = 10.0f
    }
}

@Serializable
data class LayoutWidget(
    val id: String,
    val type: WidgetType,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val label: String = "",
    val iconId: String? = null,
    val iconAssetId: String? = null,
    val opacity: Float = 1.0f,
    val colorToken: String? = null,
    val hitPadding: Float = 0.0f,
    val visibleWhen: WidgetVisibilitySpec? = null,
    val action: LayoutAction? = null,
    val stickOptions: StickOptions? = null,
    val triggerOptions: TriggerOptions? = null,
    val buttonOptions: ButtonOptions? = null,
    val dpadOptions: DpadOptions? = null,
    val touchpadOptions: TouchpadOptions? = null,
)

@Serializable
data class HardwareKeyBinding(
    val keyCode: Int,
    val label: String,
    val action: LayoutAction,
)

/**
 * Pure JVM allowlist of safe Android [KeyEvent] keyCodes that may be bound to layout actions.
 * Explicitly excludes system/navigation keys such as HOME (3), BACK (4), POWER (26),
 * APP_SWITCH (187), MENU (82), VOICE_ASSIST (231), ASSIST (219), etc.
 */
object HardwareKeyAllowlist {
    const val KEYCODE_VOLUME_UP: Int = 24
    const val KEYCODE_VOLUME_DOWN: Int = 25
    const val KEYCODE_CAMERA: Int = 27
    const val KEYCODE_HEADSETHOOK: Int = 79
    const val KEYCODE_FOCUS: Int = 80
    const val KEYCODE_MEDIA_PLAY_PAUSE: Int = 85
    const val KEYCODE_MEDIA_NEXT: Int = 87
    const val KEYCODE_MEDIA_PREVIOUS: Int = 88
    const val KEYCODE_VOLUME_MUTE: Int = 164
    const val KEYCODE_BUTTON_A: Int = 96
    const val KEYCODE_BUTTON_B: Int = 97
    const val KEYCODE_BUTTON_C: Int = 98
    const val KEYCODE_BUTTON_X: Int = 99
    const val KEYCODE_BUTTON_Y: Int = 100
    const val KEYCODE_BUTTON_Z: Int = 101
    const val KEYCODE_BUTTON_L1: Int = 102
    const val KEYCODE_BUTTON_R1: Int = 103
    const val KEYCODE_BUTTON_L2: Int = 104
    const val KEYCODE_BUTTON_R2: Int = 105
    const val KEYCODE_BUTTON_THUMBL: Int = 106
    const val KEYCODE_BUTTON_THUMBR: Int = 107
    const val KEYCODE_BUTTON_START: Int = 108
    const val KEYCODE_BUTTON_SELECT: Int = 109
    const val KEYCODE_BUTTON_MODE: Int = 110
    const val KEYCODE_BUTTON_1: Int = 188
    const val KEYCODE_BUTTON_16: Int = 203
    const val KEYCODE_DPAD_UP: Int = 19
    const val KEYCODE_DPAD_DOWN: Int = 20
    const val KEYCODE_DPAD_LEFT: Int = 21
    const val KEYCODE_DPAD_RIGHT: Int = 22
    const val KEYCODE_DPAD_CENTER: Int = 23

    private val defaultLabels: Map<Int, String> = buildMap {
        put(KEYCODE_VOLUME_UP, "Volume Up")
        put(KEYCODE_VOLUME_DOWN, "Volume Down")
        put(KEYCODE_VOLUME_MUTE, "Volume Mute")
        put(KEYCODE_CAMERA, "Camera")
        put(KEYCODE_FOCUS, "Focus")
        put(KEYCODE_HEADSETHOOK, "Headset")
        put(KEYCODE_MEDIA_PLAY_PAUSE, "Play/Pause")
        put(KEYCODE_MEDIA_NEXT, "Next Track")
        put(KEYCODE_MEDIA_PREVIOUS, "Prev Track")
        put(KEYCODE_DPAD_UP, "D-pad Up")
        put(KEYCODE_DPAD_DOWN, "D-pad Down")
        put(KEYCODE_DPAD_LEFT, "D-pad Left")
        put(KEYCODE_DPAD_RIGHT, "D-pad Right")
        put(KEYCODE_DPAD_CENTER, "D-pad Center")
        put(KEYCODE_BUTTON_A, "Button A")
        put(KEYCODE_BUTTON_B, "Button B")
        put(KEYCODE_BUTTON_C, "Button C")
        put(KEYCODE_BUTTON_X, "Button X")
        put(KEYCODE_BUTTON_Y, "Button Y")
        put(KEYCODE_BUTTON_Z, "Button Z")
        put(KEYCODE_BUTTON_L1, "Shoulder L1")
        put(KEYCODE_BUTTON_R1, "Shoulder R1")
        put(KEYCODE_BUTTON_L2, "Trigger L2")
        put(KEYCODE_BUTTON_R2, "Trigger R2")
        put(KEYCODE_BUTTON_THUMBL, "Stick L3")
        put(KEYCODE_BUTTON_THUMBR, "Stick R3")
        put(KEYCODE_BUTTON_START, "Start")
        put(KEYCODE_BUTTON_SELECT, "Select")
        put(KEYCODE_BUTTON_MODE, "Mode")
        for (i in 0..(KEYCODE_BUTTON_16 - KEYCODE_BUTTON_1)) {
            put(KEYCODE_BUTTON_1 + i, "Button ${i + 1}")
        }
    }

    fun isAllowed(keyCode: Int): Boolean = defaultLabels.containsKey(keyCode)

    fun defaultLabelFor(keyCode: Int): String = defaultLabels[keyCode] ?: "Key $keyCode"

    fun isSupportedAction(action: LayoutAction): Boolean = when (action) {
        is LayoutAction.GamepadButton,
        is LayoutAction.Trigger,
        is LayoutAction.Key,
        is LayoutAction.MouseButton -> true
        else -> false
    }
}

@Serializable
data class LayoutDocument(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String,
    val name: String,
    val description: String = "",
    val author: String = "",
    val orientation: LayoutOrientation = LayoutOrientation.LANDSCAPE,
    val widgets: List<LayoutWidget> = emptyList(),
    val landscapeVariant: LayoutVariant? = null,
    val controlScale: Float = DEFAULT_CONTROL_SCALE,
    val menuPosition: NormalizedPoint? = null,
    val background: LayoutBackground? = null,
    val macros: List<MacroDefinition> = emptyList(),
    val motion: LayoutMotionConfig = LayoutMotionConfig(),
    val hardwareBindings: List<HardwareKeyBinding> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1
        const val DEFAULT_CONTROL_SCALE: Float = 1.0f
        const val MIN_CONTROL_SCALE: Float = 0.75f
        const val MAX_CONTROL_SCALE: Float = 1.25f
    }
}
