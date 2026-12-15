package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.pad.PadButtons

sealed class InputWidget {
    abstract val id: Int
    abstract val zOrder: Int
    abstract val hitShape: HitShape
}

data class ButtonWidget(
    override val id: Int,
    override val zOrder: Int = 0,
    override val hitShape: HitShape,
    val buttonMask: Int,
    val isGyroControl: Boolean = false,
    val isRecenterControl: Boolean = false,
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
) : InputWidget() {
    override val hitShape: HitShape
        get() = spec.touchZone
}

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

fun combineChordMasks(vararg masks: Int): Int {
    var combined = PadButtons.NONE
    for (m in masks) {
        combined = combined or (m and PadButtons.ALL_VALID)
    }
    return combined
}
