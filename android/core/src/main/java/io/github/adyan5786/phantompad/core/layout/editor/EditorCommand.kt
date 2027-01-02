package io.github.adyan5786.phantompad.core.layout.editor

import io.github.adyan5786.phantompad.core.layout.ButtonOptions
import io.github.adyan5786.phantompad.core.layout.DpadOptions
import io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutMotionConfig
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.NormalizedPoint
import io.github.adyan5786.phantompad.core.layout.NormalizedRect
import io.github.adyan5786.phantompad.core.layout.StickOptions
import io.github.adyan5786.phantompad.core.layout.TouchpadOptions
import io.github.adyan5786.phantompad.core.layout.TriggerOptions
import io.github.adyan5786.phantompad.core.layout.WidgetType
import io.github.adyan5786.phantompad.core.layout.WidgetVisibilitySpec

/**
 * Closed set of pure layout-editor commands covering the v1 [io.github.adyan5786.phantompad.core.layout.LayoutDocument] schema.
 * Constructors never throw; invalid payloads are rejected with [EditorResult.Rejected] during apply.
 */
sealed interface EditorCommand {

    data class AddWidget(
        val widget: LayoutWidget? = null,
        val type: WidgetType? = null,
        val rect: NormalizedRect? = null,
    ) : EditorCommand {
        constructor(widget: LayoutWidget) : this(widget = widget, type = null, rect = null)
        constructor(type: WidgetType, rect: NormalizedRect? = null) : this(widget = null, type = type, rect = rect)
    }

    data class DeleteWidget(val widgetId: String) : EditorCommand

    data class DuplicateWidget(
        val sourceId: String,
        val newId: String? = null,
        val dx: Float = DEFAULT_OFFSET,
        val dy: Float = DEFAULT_OFFSET,
    ) : EditorCommand {
        companion object {
            const val DEFAULT_OFFSET: Float = 0.04f
        }
    }

    data class ReorderWidget(val widgetId: String, val toIndex: Int) : EditorCommand

    /**
     * Moves a widget to `(x, y)`.
     *
     * When [clampToBounds] is `false` (default), raw out-of-bounds coordinates are validated and rejected
     * rather than silently altered. When [gridStep] is `null` or `<= 0`, snapping is disabled.
     */
    data class MoveWidget(
        val widgetId: String,
        val x: Float,
        val y: Float,
        val gridStep: Float? = null,
        val clampToBounds: Boolean = false,
    ) : EditorCommand

    /**
     * Resizes a widget by passing either [rect] or both [w] and [h].
     *
     * When [clampToBounds] is `false` (default), raw out-of-bounds rects are validated and rejected
     * rather than silently altered. When [gridStep] is `null` or `<= 0`, snapping is disabled.
     */
    data class ResizeWidget(
        val widgetId: String,
        val rect: NormalizedRect? = null,
        val w: Float? = null,
        val h: Float? = null,
        val gridStep: Float? = null,
        val clampToBounds: Boolean = false,
    ) : EditorCommand {
        constructor(
            widgetId: String,
            rect: NormalizedRect,
            gridStep: Float? = null,
            clampToBounds: Boolean = false,
        ) : this(widgetId = widgetId, rect = rect, w = null, h = null, gridStep = gridStep, clampToBounds = clampToBounds)

        constructor(
            widgetId: String,
            w: Float,
            h: Float,
            gridStep: Float? = null,
            clampToBounds: Boolean = false,
        ) : this(widgetId = widgetId, rect = null, w = w, h = h, gridStep = gridStep, clampToBounds = clampToBounds)
    }

    sealed interface SetProperty : EditorCommand {
        val widgetId: String

        data class Rect(override val widgetId: String, val rect: NormalizedRect) : SetProperty
        data class TouchZone(override val widgetId: String, val touchZone: NormalizedRect?) : SetProperty
        data class HitPadding(override val widgetId: String, val hitPadding: Float) : SetProperty
        data class Opacity(override val widgetId: String, val opacity: Float) : SetProperty
        data class Label(override val widgetId: String, val label: String) : SetProperty
        data class ColorToken(override val widgetId: String, val colorToken: String?) : SetProperty
        data class IconId(override val widgetId: String, val iconId: String?) : SetProperty
    }

    data class SetAction(val widgetId: String, val action: LayoutAction?) : EditorCommand
    data class SetStickOptions(val widgetId: String, val options: StickOptions) : EditorCommand
    data class SetTriggerOptions(val widgetId: String, val options: TriggerOptions) : EditorCommand
    data class SetButtonOptions(val widgetId: String, val options: ButtonOptions) : EditorCommand
    data class SetDpadOptions(val widgetId: String, val options: DpadOptions) : EditorCommand
    data class SetTouchpadOptions(val widgetId: String, val options: TouchpadOptions) : EditorCommand
    data class SetVisibleWhen(val widgetId: String, val visibleWhen: WidgetVisibilitySpec?) : EditorCommand
    data class SetMotionConfig(val motion: LayoutMotionConfig) : EditorCommand
    data class SetHardwareBindings(val bindings: List<HardwareKeyBinding>) : EditorCommand
    data class SetMeta(val name: String, val description: String, val author: String? = null) : EditorCommand
    data class MoveWidgets(
        val widgetIds: Set<String>,
        val dx: Float,
        val dy: Float,
        val gridStep: Float? = null,
        val clampToBounds: Boolean = true,
    ) : EditorCommand
    data class DeleteWidgets(val widgetIds: Set<String>) : EditorCommand
    data class AlignWidgets(val widgetIds: Set<String>, val alignment: AlignmentKind) : EditorCommand
    data class DistributeWidgets(val widgetIds: Set<String>, val axis: DistributionAxis) : EditorCommand
    data object MirrorLayout : EditorCommand
    data class SetControlScale(val scale: Float) : EditorCommand
    data class SetMenuPosition(val position: NormalizedPoint?) : EditorCommand
    data class Batch(val commands: List<EditorCommand>) : EditorCommand
}
