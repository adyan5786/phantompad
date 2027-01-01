package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutTransform
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.pad.PadButtons

enum class WidgetVisualKind {
    BUTTON_ROUND,
    BUTTON_RECT,
    TRIGGER,
    STICK,
    DPAD_CROSS,
    TOUCHPAD,
}

enum class WidgetColorRole {
    NEUTRAL,
    ACCENT,
    ABXY_A,
    ABXY_B,
    ABXY_X,
    ABXY_Y,
    MAGENTA,
    INDIGO,
}

enum class GyroVisualLook {
    DISABLED,
    OFF,
    ON,
}

data class WidgetVisual(
    val widgetId: Int,
    val kind: WidgetVisualKind,
    val shape: HitShape,
    val label: String,
    val iconId: String? = null,
    val colorRole: WidgetColorRole = WidgetColorRole.NEUTRAL,
    val buttonMask: Int = PadButtons.NONE,
    val triggerTarget: TriggerTarget? = null,
    val stickTarget: StickTarget? = null,
    val isGyroControl: Boolean = false,
    val isTiltControl: Boolean = false,
    val isRecenterControl: Boolean = false,
    val visibleWhen: WidgetVisibilityCondition? = null,
    val opacity: Float = 1f,
)

data class ControllerWidgetLayout(
    val layoutId: LayoutId,
    val safeBounds: RectZone,
    val hitPadPx: Float,
    val widgets: Array<InputWidget>,
    val visuals: Array<WidgetVisual>,
) {
    fun filterVisible(config: MotionConfig): ControllerWidgetLayout {
        val visibleWidgets = ArrayList<InputWidget>(widgets.size)
        val visibleVisuals = ArrayList<WidgetVisual>(visuals.size)
        for (i in widgets.indices) {
            val w = widgets[i]
            val v = visuals[i]
            val cond = v.visibleWhen ?: w.visibleWhen
            if (cond == null || cond.matches(config)) {
                visibleWidgets.add(w)
                visibleVisuals.add(v)
            }
        }
        return copy(
            widgets = visibleWidgets.toTypedArray(),
            visuals = visibleVisuals.toTypedArray(),
        )
    }

    companion object {
        fun fromDocument(
            document: LayoutDocument,
            safeBounds: RectZone,
            hitPadPx: Float = 0f,
        ): ControllerWidgetLayout = LayoutTransform.buildFromDocument(
            doc = document,
            safeBounds = safeBounds,
            defaultHitPadPx = hitPadPx,
        )

        fun build(
            layoutId: LayoutId,
            safeBounds: RectZone,
            hitPadPx: Float = 0f,
        ): ControllerWidgetLayout = fromDocument(
            document = BuiltinLayouts.forLayoutId(layoutId),
            safeBounds = safeBounds,
            hitPadPx = hitPadPx,
        )
    }
}
