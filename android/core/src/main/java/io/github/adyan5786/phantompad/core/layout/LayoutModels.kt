package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.ResponseCurve
import io.github.adyan5786.phantompad.core.input.ResponseCurveType
import io.github.adyan5786.phantompad.core.input.SliderAxis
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
)

@Serializable
data class TriggerOptions(
    val mode: TriggerMode = TriggerMode.BUTTON,
    val axis: SliderAxis = SliderAxis.VERTICAL_DOWN,
    val deadzone: Float = 0.0f,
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
data class LayoutDocument(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String,
    val name: String,
    val description: String = "",
    val author: String = "",
    val orientation: LayoutOrientation = LayoutOrientation.LANDSCAPE,
    val widgets: List<LayoutWidget> = emptyList(),
    val macros: List<MacroDefinition> = emptyList(),
    val motion: LayoutMotionConfig = LayoutMotionConfig(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}
