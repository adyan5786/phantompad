package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.pad.PadButtons

data class WidgetVisibilityCondition(
    val motionOutput: MotionOutput? = null,
    val gyroModes: List<GyroMode>? = null,
    val requireTiltOrGyro: Boolean = false,
    val motionActive: Boolean? = null,
    val tiltEnabled: Boolean? = null,
) {
    fun matches(config: MotionConfig): Boolean {
        if (motionOutput != null && config.motionOutput != motionOutput) return false
        if (gyroModes != null && config.gyroMode !in gyroModes) return false
        val isActive = config.needsMotion()
        if (requireTiltOrGyro && !isActive) return false
        if (motionActive != null && isActive != motionActive) return false
        if (tiltEnabled != null && (config.motionOutput != MotionOutput.STICK || config.tiltEnabled != tiltEnabled)) return false
        return true
    }
}

sealed class InputWidget {
    abstract val id: Int
    abstract val zOrder: Int
    abstract val hitShape: HitShape
    open val visibleWhen: WidgetVisibilityCondition? get() = null
}

data class ButtonWidget(
    override val id: Int,
    override val zOrder: Int = 0,
    override val hitShape: HitShape,
    val buttonMask: Int,
    val isGyroControl: Boolean = false,
    val isTiltControl: Boolean = false,
    val isRecenterControl: Boolean = false,
    val isToggle: Boolean = false,
    override val visibleWhen: WidgetVisibilityCondition? = null,
    val pcKeyCode: Int = 0,
    val pcKeyModifiers: Int = 0,
    val mouseButtonMask: Int = 0,
    val mouseMoveDx: Float = 0f,
    val mouseMoveDy: Float = 0f,
) : InputWidget() {
    companion object {
        fun chord(
            id: Int,
            hitShape: HitShape,
            vararg buttons: Int,
            zOrder: Int = 1,
        ): ButtonWidget = ButtonWidget(
            id = id,
            zOrder = zOrder,
            hitShape = hitShape,
            buttonMask = combineChordMasks(*buttons),
        )
    }
}

data class StickWidget(
    override val id: Int,
    override val zOrder: Int = 0,
    val target: StickTarget,
    val spec: StickSpec,
    override val hitShape: HitShape = StickSpec.defaultHitShape(spec),
) : InputWidget()

data class DpadWidget(
    override val id: Int,
    override val zOrder: Int = 0,
    override val hitShape: HitShape,
    val cx: Float,
    val cy: Float,
    val deadzoneRadius: Float = DpadMath.DEFAULT_DEADZONE_RADIUS,
    val angularHysteresisDeg: Float = DpadMath.DEFAULT_ANGULAR_HYSTERESIS_DEG,
    val radialHysteresisRatio: Float = DpadMath.DEFAULT_RADIAL_HYSTERESIS_RATIO,
) : InputWidget()

data class TriggerWidget(
    override val id: Int,
    override val zOrder: Int = 0,
    override val hitShape: RectZone,
    val spec: TriggerSpec,
) : InputWidget()

data class TouchpadWidget(
    override val id: Int,
    override val zOrder: Int = 0,
    override val hitShape: RectZone,
    val sensitivity: Float = 1.0f,
    val tapToClick: Boolean = true,
    val twoFingerScroll: Boolean = true,
    val invertScroll: Boolean = false,
) : InputWidget() {
    companion object {
        const val SCROLL_STRIP_WIDTH_FRACTION: Float = 0.15f
    }
}

fun combineChordMasks(vararg masks: Int): Int {
    var combined = PadButtons.NONE
    for (m in masks) {
        combined = combined or (m and PadButtons.ALL_VALID)
    }
    return combined
}
