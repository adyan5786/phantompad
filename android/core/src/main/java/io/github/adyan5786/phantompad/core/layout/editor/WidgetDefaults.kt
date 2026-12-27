package io.github.adyan5786.phantompad.core.layout.editor

import io.github.adyan5786.phantompad.core.input.SliderAxis
import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.TriggerMode
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.layout.ButtonInputMode
import io.github.adyan5786.phantompad.core.layout.ButtonOptions
import io.github.adyan5786.phantompad.core.layout.DpadOptions
import io.github.adyan5786.phantompad.core.layout.GamepadButtonId
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.NormalizedRect
import io.github.adyan5786.phantompad.core.layout.StickOptions
import io.github.adyan5786.phantompad.core.layout.TouchpadOptions
import io.github.adyan5786.phantompad.core.layout.TriggerOptions
import io.github.adyan5786.phantompad.core.layout.WidgetType

object WidgetDefaults {
    private const val FALLBACK_PREFIX = "widget"

    fun generateUniqueWidgetId(doc: LayoutDocument, prefix: String): String {
        val base = sanitizePrefix(prefix)
        val existing = HashSet<String>(doc.widgets.size)
        for (w in doc.widgets) {
            existing.add(w.id)
        }
        if (base !in existing) return base
        var n = 1
        while (true) {
            val suffix = "_$n"
            val maxBaseLen = (LayoutValidator.MAX_ID_LENGTH - suffix.length).coerceAtLeast(1)
            val candidate = base.take(maxBaseLen) + suffix
            if (candidate !in existing) return candidate
            n++
        }
    }

    fun nextAvailableStickTarget(doc: LayoutDocument): StickTarget? {
        val used = HashSet<StickTarget>(2)
        for (w in doc.widgets) {
            if (w.type == WidgetType.STICK) {
                w.stickOptions?.target?.let { used.add(it) }
            }
        }
        return when {
            StickTarget.LEFT !in used -> StickTarget.LEFT
            StickTarget.RIGHT !in used -> StickTarget.RIGHT
            else -> null
        }
    }

    fun preferredTriggerTarget(doc: LayoutDocument): TriggerTarget {
        val used = HashSet<TriggerTarget>(2)
        for (w in doc.widgets) {
            if (w.type == WidgetType.TRIGGER) {
                val action = w.action as? LayoutAction.Trigger
                if (action != null) used.add(action.target)
            }
        }
        return when {
            TriggerTarget.LEFT !in used -> TriggerTarget.LEFT
            TriggerTarget.RIGHT !in used -> TriggerTarget.RIGHT
            else -> TriggerTarget.LEFT
        }
    }

    fun createDefaultWidget(
        doc: LayoutDocument,
        type: WidgetType,
        id: String? = null,
        rect: NormalizedRect? = null,
    ): LayoutWidget? = when (type) {
        WidgetType.BUTTON -> {
            val r = rect ?: NormalizedRect(0.44f, 0.42f, 0.12f, 0.16f)
            LayoutWidget(
                id = id ?: generateUniqueWidgetId(doc, "button"),
                type = WidgetType.BUTTON,
                x = r.x,
                y = r.y,
                w = r.w,
                h = r.h,
                label = "A",
                action = LayoutAction.GamepadButton(GamepadButtonId.A),
                buttonOptions = ButtonOptions(mode = ButtonInputMode.HOLD),
            )
        }
        WidgetType.TRIGGER -> {
            val target = preferredTriggerTarget(doc)
            val r = rect ?: NormalizedRect(0.42f, 0.04f, 0.16f, 0.14f)
            LayoutWidget(
                id = id ?: generateUniqueWidgetId(doc, "trigger"),
                type = WidgetType.TRIGGER,
                x = r.x,
                y = r.y,
                w = r.w,
                h = r.h,
                label = if (target == TriggerTarget.LEFT) "LT" else "RT",
                action = LayoutAction.Trigger(target),
                triggerOptions = TriggerOptions(
                    mode = TriggerMode.BUTTON,
                    axis = SliderAxis.VERTICAL_DOWN,
                    deadzone = 0.0f,
                ),
            )
        }
        WidgetType.DPAD -> {
            val r = rect ?: NormalizedRect(0.39f, 0.30f, 0.22f, 0.40f)
            LayoutWidget(
                id = id ?: generateUniqueWidgetId(doc, "dpad"),
                type = WidgetType.DPAD,
                x = r.x,
                y = r.y,
                w = r.w,
                h = r.h,
                dpadOptions = DpadOptions(deadzoneRatio = DpadOptions.DEFAULT_DEADZONE_RATIO),
            )
        }
        WidgetType.STICK -> {
            val target = nextAvailableStickTarget(doc) ?: return null
            val r = rect ?: NormalizedRect(0.39f, 0.30f, 0.22f, 0.40f)
            val prefix = if (target == StickTarget.LEFT) "left_stick" else "right_stick"
            LayoutWidget(
                id = id ?: generateUniqueWidgetId(doc, prefix),
                type = WidgetType.STICK,
                x = r.x,
                y = r.y,
                w = r.w,
                h = r.h,
                label = if (target == StickTarget.LEFT) "L" else "R",
                stickOptions = StickOptions(
                    target = target,
                    originMode = StickOriginMode.FIXED,
                ),
            )
        }
        WidgetType.TOUCHPAD -> {
            val r = rect ?: NormalizedRect(0.25f, 0.22f, 0.50f, 0.46f)
            LayoutWidget(
                id = id ?: generateUniqueWidgetId(doc, "touchpad"),
                type = WidgetType.TOUCHPAD,
                x = r.x,
                y = r.y,
                w = r.w,
                h = r.h,
                label = "PAD",
                touchpadOptions = TouchpadOptions(),
            )
        }
    }

    private fun sanitizePrefix(raw: String): String {
        val sb = StringBuilder(raw.length.coerceAtMost(LayoutValidator.MAX_ID_LENGTH))
        var lastWasUnderscore = false
        for (ch in raw) {
            val lower = if (ch in 'A'..'Z') (ch + 32) else ch
            val allowed = (lower in 'a'..'z') || (lower in '0'..'9') || lower == '.' || lower == '-' || lower == '_'
            if (allowed) {
                if (lower == '_') {
                    if (!lastWasUnderscore) {
                        sb.append('_')
                        lastWasUnderscore = true
                    }
                } else {
                    sb.append(lower)
                    lastWasUnderscore = false
                }
            } else if (!lastWasUnderscore && sb.isNotEmpty()) {
                sb.append('_')
                lastWasUnderscore = true
            }
        }
        var result = sb.toString().trim('_')
        if (result.isEmpty()) result = FALLBACK_PREFIX
        if (result.length > LayoutValidator.MAX_ID_LENGTH) {
            result = result.take(LayoutValidator.MAX_ID_LENGTH).trimEnd('_')
            if (result.isEmpty()) result = FALLBACK_PREFIX
        }
        return result
    }
}

fun generateUniqueWidgetId(doc: LayoutDocument, prefix: String): String =
    WidgetDefaults.generateUniqueWidgetId(doc, prefix)
