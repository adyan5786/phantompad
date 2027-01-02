package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.ResponseCurve
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionOutput

data class ValidationResult(
    val errors: List<String>,
    val warnings: List<String>,
) {
    val isValid: Boolean get() = errors.isEmpty()
}

object LayoutValidator {
    const val MAX_WIDGETS: Int = 80
    const val MAX_MACROS: Int = 32
    const val MAX_HARDWARE_BINDINGS: Int = 16
    const val MAX_MACRO_STEPS: Int = 32
    const val MAX_MACRO_STEP_DURATION_MS: Int = 5_000
    const val MAX_MACRO_TOTAL_DURATION_MS: Int = 10_000
    const val MAX_MACRO_REPEAT_RATE_HZ: Float = 20.0f
    const val MAX_ID_LENGTH: Int = 64
    const val MAX_NAME_LENGTH: Int = 64
    const val MAX_DESCRIPTION_LENGTH: Int = 200
    const val MAX_LABEL_LENGTH: Int = 32
    const val MIN_WIDGET_SIZE: Float = 0.02f
    const val MAX_HIT_PADDING: Float = 0.15f
    private const val BOUNDS_EPSILON: Float = 1e-5f
    private val LAYOUT_ID_REGEX = Regex("^[a-z0-9._-]{1,64}$")
    val ASSET_ID_REGEX = Regex("^[a-z0-9_-]{1,64}$")

    fun validate(doc: LayoutDocument): ValidationResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (doc.schemaVersion != LayoutDocument.CURRENT_SCHEMA_VERSION) {
            errors += "Unsupported schemaVersion ${doc.schemaVersion}; expected ${LayoutDocument.CURRENT_SCHEMA_VERSION}."
        }
        if (!LAYOUT_ID_REGEX.matches(doc.id)) {
            errors += "Layout id must be 1..$MAX_ID_LENGTH characters from a-z, 0-9, '.', '-', or '_'."
        }
        val trimmedName = doc.name.trim()
        if (trimmedName.isEmpty() || trimmedName.length > MAX_NAME_LENGTH) {
            errors += "Layout name must be 1..$MAX_NAME_LENGTH non-blank characters."
        } else if (doc.name.any { ch ->
                Character.isISOControl(ch) || Character.getType(ch) == Character.FORMAT.toInt()
            }
        ) {
            errors += "Layout name must not contain control or invisible format characters."
        }
        if (doc.description.length > MAX_DESCRIPTION_LENGTH) {
            errors += "Layout description must be <= $MAX_DESCRIPTION_LENGTH characters."
        }
        if (doc.author.length > MAX_NAME_LENGTH) {
            errors += "Layout author must be <= $MAX_NAME_LENGTH characters."
        }
        if (!doc.controlScale.isFinite() ||
            doc.controlScale !in LayoutDocument.MIN_CONTROL_SCALE..LayoutDocument.MAX_CONTROL_SCALE
        ) {
            errors += "controlScale must be in [${LayoutDocument.MIN_CONTROL_SCALE}, ${LayoutDocument.MAX_CONTROL_SCALE}]."
        }
        doc.menuPosition?.let { validateNormalizedPoint("menuPosition", it, errors) }
        doc.background?.let { bg ->
            if (!ASSET_ID_REGEX.matches(bg.assetId)) {
                errors += "background.assetId must match ^[a-z0-9_-]{1,64}$."
            }
            if (!bg.dimAlpha.isFinite() || bg.dimAlpha !in LayoutBackground.MIN_DIM_ALPHA..LayoutBackground.MAX_DIM_ALPHA) {
                errors += "background.dimAlpha must be in [${LayoutBackground.MIN_DIM_ALPHA}, ${LayoutBackground.MAX_DIM_ALPHA}]."
            }
        }
        if (doc.widgets.size > MAX_WIDGETS) {
            errors += "Too many widgets (${doc.widgets.size}); maximum is $MAX_WIDGETS."
        }
        if (doc.macros.size > MAX_MACROS) {
            errors += "Too many macros (${doc.macros.size}); maximum is $MAX_MACROS."
        }

        val macroIds = validateMacros(doc.macros, errors)
        validateWidgets(doc.widgets, macroIds, errors, warnings, prefixBase = "widgets")
        doc.landscapeVariant?.let { lv ->
            if (lv.widgets.size > MAX_WIDGETS) {
                errors += "Too many landscapeVariant widgets (${lv.widgets.size}); maximum is $MAX_WIDGETS."
            }
            lv.menuPosition?.let { validateNormalizedPoint("landscapeVariant.menuPosition", it, errors) }
            validateWidgets(lv.widgets, macroIds, errors, warnings, prefixBase = "landscapeVariant.widgets")
        }
        validateHardwareBindings(doc.hardwareBindings, errors, warnings)
        validateMotion(doc.motion, errors)
        if ((doc.orientation == LayoutOrientation.PORTRAIT || doc.orientation == LayoutOrientation.AUTO) &&
            doc.motion.motionOutput == MotionOutput.DSU &&
            doc.motion.gyroMode != GyroMode.OFF
        ) {
            warnings += "Portrait DSU motion is deferred to v1.5.0; landscape orientation will be locked while DSU is active."
        }

        return ValidationResult(errors = errors, warnings = warnings)
    }

    private fun validateMacros(macros: List<MacroDefinition>, errors: MutableList<String>): Set<String> {
        val ids = HashSet<String>(macros.size)
        for ((index, macro) in macros.withIndex()) {
            val prefix = "macros[$index]"
            if (macro.id.isBlank() || macro.id.length > MAX_ID_LENGTH) {
                errors += "$prefix.id must be 1..$MAX_ID_LENGTH non-blank characters."
            } else if (!ids.add(macro.id)) {
                errors += "Duplicate macro id '${macro.id}'."
            }
            if (macro.name.isBlank() || macro.name.length > MAX_NAME_LENGTH) {
                errors += "$prefix.name must be 1..$MAX_NAME_LENGTH non-blank characters."
            }
            if (!macro.repeatRateHz.isFinite() || macro.repeatRateHz <= 0f || macro.repeatRateHz > MAX_MACRO_REPEAT_RATE_HZ) {
                errors += "$prefix.repeatRateHz must be in (0, $MAX_MACRO_REPEAT_RATE_HZ]."
            }
            if (macro.steps.isEmpty() || macro.steps.size > MAX_MACRO_STEPS) {
                errors += "$prefix.steps must contain 1..$MAX_MACRO_STEPS steps."
            }
            var totalDurationMs = 0L
            for ((stepIndex, step) in macro.steps.withIndex()) {
                if (step.durationMs < 0 || step.durationMs > MAX_MACRO_STEP_DURATION_MS) {
                    errors += "$prefix.steps[$stepIndex].durationMs must be in 0..$MAX_MACRO_STEP_DURATION_MS."
                }
                if (step.type == MacroStepType.WAIT && step.durationMs <= 0) {
                    errors += "$prefix.steps[$stepIndex] WAIT must have durationMs > 0."
                }
                if ((step.type == MacroStepType.PRESS || step.type == MacroStepType.RELEASE) && step.button == null) {
                    errors += "$prefix.steps[$stepIndex] ${step.type} requires a button."
                }
                totalDurationMs += step.durationMs.toLong().coerceAtLeast(0L)
            }
            if (totalDurationMs > MAX_MACRO_TOTAL_DURATION_MS) {
                errors += "$prefix total duration ${totalDurationMs}ms exceeds limit ${MAX_MACRO_TOTAL_DURATION_MS}ms."
            }
        }
        return ids
    }

    private fun validateNormalizedPoint(prefix: String, point: NormalizedPoint, errors: MutableList<String>) {
        if (!point.x.isFinite() || !point.y.isFinite() || point.x !in 0f..1f || point.y !in 0f..1f) {
            errors += "$prefix (x, y) must be finite and in [0, 1]."
        }
    }

    private fun validateWidgets(
        widgets: List<LayoutWidget>,
        macroIds: Set<String>,
        errors: MutableList<String>,
        warnings: MutableList<String>,
        prefixBase: String = "widgets",
    ) {
        val ids = HashSet<String>(widgets.size)
        val stickTargets = HashSet<StickTarget>(2)
        for ((index, widget) in widgets.withIndex()) {
            val prefix = "$prefixBase[$index]"
            if (widget.id.isBlank() || widget.id.length > MAX_ID_LENGTH) {
                errors += "$prefix.id must be 1..$MAX_ID_LENGTH non-blank characters."
            } else if (!ids.add(widget.id)) {
                errors += "Duplicate widget id '${widget.id}'."
            }
            validateRect(prefix, widget.x, widget.y, widget.w, widget.h, errors)
            if (widget.label.length > MAX_LABEL_LENGTH) {
                errors += "$prefix.label must be <= $MAX_LABEL_LENGTH characters."
            }
            if (widget.iconId != null && widget.iconId.length > MAX_ID_LENGTH) {
                errors += "$prefix.iconId must be <= $MAX_ID_LENGTH characters."
            }
            if (widget.iconAssetId != null) {
                if (widget.type != WidgetType.BUTTON) {
                    errors += "$prefix.iconAssetId is only valid for BUTTON widgets."
                } else if (!ASSET_ID_REGEX.matches(widget.iconAssetId)) {
                    errors += "$prefix.iconAssetId must match ^[a-z0-9_-]{1,64}$."
                }
            }
            if (widget.colorToken != null && widget.colorToken.length > MAX_ID_LENGTH) {
                errors += "$prefix.colorToken must be <= $MAX_ID_LENGTH characters."
            }
            if (!widget.opacity.isFinite() || widget.opacity !in 0f..1f) {
                errors += "$prefix.opacity must be in [0, 1]."
            }
            if (!widget.hitPadding.isFinite() || widget.hitPadding !in 0f..MAX_HIT_PADDING) {
                errors += "$prefix.hitPadding must be in [0, $MAX_HIT_PADDING]."
            }
            val vw = widget.visibleWhen
            if (vw?.gyroModes != null && vw.gyroModes.isEmpty()) {
                errors += "$prefix.visibleWhen.gyroModes must not be empty when specified."
            }
            validateWidgetTypeOptions(prefix, widget, stickTargets, errors)
            when (widget.type) {
                WidgetType.TRIGGER -> {
                    if (widget.action !is LayoutAction.Trigger) {
                        errors += "$prefix TRIGGER widget requires a Trigger action."
                    }
                }
                WidgetType.BUTTON -> {
                    if (widget.action == null) {
                        warnings += "Widget '${widget.id}' is a BUTTON with no action."
                    }
                }
                WidgetType.TOUCHPAD -> {
                    if (widget.action != null) {
                        errors += "$prefix TOUCHPAD widget must not have an action."
                    }
                }
                WidgetType.STICK, WidgetType.DPAD -> {
                    if (widget.action == LayoutAction.TiltSwitch) {
                        errors += "$prefix ${widget.type} widget must not have a TiltSwitch action."
                    }
                }
            }
            widget.action?.let { validateAction(prefix, widget.id, it, macroIds, errors, warnings) }
        }
    }

    private fun validateRect(
        prefix: String,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        errors: MutableList<String>,
    ) {
        if (!x.isFinite() || !y.isFinite() || !w.isFinite() || !h.isFinite()) {
            errors += "$prefix geometry must be finite."
            return
        }
        if (x < 0f || y < 0f || x > 1f || y > 1f) {
            errors += "$prefix (x, y) must be in [0, 1]."
        }
        if (w < MIN_WIDGET_SIZE || w > 1f || h < MIN_WIDGET_SIZE || h > 1f) {
            errors += "$prefix (w, h) must be in [$MIN_WIDGET_SIZE, 1]."
        }
        if (x + w > 1f + BOUNDS_EPSILON || y + h > 1f + BOUNDS_EPSILON) {
            errors += "$prefix bounds exceed normalized [0, 1] canvas."
        }
    }

    private fun validateWidgetTypeOptions(
        prefix: String,
        w: LayoutWidget,
        stickTargets: MutableSet<StickTarget>,
        errors: MutableList<String>,
    ) {
        if (w.stickOptions != null && w.type != WidgetType.STICK) errors += "$prefix.stickOptions only valid for STICK."
        if (w.triggerOptions != null && w.type != WidgetType.TRIGGER) errors += "$prefix.triggerOptions only valid for TRIGGER."
        if (w.buttonOptions != null && w.type != WidgetType.BUTTON) errors += "$prefix.buttonOptions only valid for BUTTON."
        if (w.dpadOptions != null && w.type != WidgetType.DPAD) errors += "$prefix.dpadOptions only valid for DPAD."
        if (w.touchpadOptions != null && w.type != WidgetType.TOUCHPAD) errors += "$prefix.touchpadOptions only valid for TOUCHPAD."

        if (w.type == WidgetType.STICK) {
            val stickOptions = w.stickOptions
            if (stickOptions == null) {
                errors += "$prefix STICK widget requires stickOptions with a target."
            } else if (stickOptions.target == null) {
                errors += "$prefix.stickOptions.target is required for STICK widgets."
            } else if (!stickTargets.add(stickOptions.target)) {
                errors += "Duplicate stick target '${stickOptions.target}'; at most one STICK may use each target."
            }
        }

        w.stickOptions?.let { s ->
            s.touchZone?.let { tz -> validateRect("$prefix.stickOptions.touchZone", tz.x, tz.y, tz.w, tz.h, errors) }
            if (!s.travelRadius.isFinite() || s.travelRadius <= 0f || s.travelRadius > 0.5f) {
                errors += "$prefix.stickOptions.travelRadius must be in (0, 0.5]."
            }
            if (!s.deadzone.isFinite() || s.deadzone < 0f || s.deadzone >= 0.99f) {
                errors += "$prefix.stickOptions.deadzone must be in [0, 0.99)."
            }
            if (!s.outerDeadzone.isFinite() || s.outerDeadzone < 0f || s.outerDeadzone > 0.5f) {
                errors += "$prefix.stickOptions.outerDeadzone must be in [0, 0.5]."
            }
            if (s.deadzone.isFinite() && s.outerDeadzone.isFinite() && s.deadzone + s.outerDeadzone >= 0.99f) {
                errors += "$prefix.stickOptions.deadzone + outerDeadzone must be < 0.99."
            }
            if (!s.outerClamp.isFinite() || s.outerClamp <= 0f || s.outerClamp > 1f) {
                errors += "$prefix.stickOptions.outerClamp must be in (0, 1]."
            }
            validateCurve("$prefix.stickOptions.curve", s.curve, errors)
        }
        w.triggerOptions?.let { t ->
            if (!t.deadzone.isFinite() || t.deadzone < 0f || t.deadzone >= 0.99f) {
                errors += "$prefix.triggerOptions.deadzone must be in [0, 0.99)."
            }
            if (!t.hairTriggerThreshold.isFinite() || t.hairTriggerThreshold <= 0f || t.hairTriggerThreshold > 1f) {
                errors += "$prefix.triggerOptions.hairTriggerThreshold must be in (0, 1]."
            }
            if (t.deadzone.isFinite() && t.hairTriggerThreshold.isFinite() && t.hairTriggerThreshold <= t.deadzone) {
                errors += "$prefix.triggerOptions.hairTriggerThreshold must be > deadzone."
            }
        }
        w.dpadOptions?.let { d ->
            if (!d.deadzoneRatio.isFinite() || d.deadzoneRatio !in 0f..0.9f) {
                errors += "$prefix.dpadOptions.deadzoneRatio must be in [0, 0.9]."
            }
            if (!d.angularHysteresisDeg.isFinite() || d.angularHysteresisDeg !in 0f..22f) {
                errors += "$prefix.dpadOptions.angularHysteresisDeg must be in [0, 22]."
            }
            if (!d.radialHysteresisRatio.isFinite() || d.radialHysteresisRatio !in 0f..0.9f) {
                errors += "$prefix.dpadOptions.radialHysteresisRatio must be in [0, 0.9]."
            }
        }
        w.touchpadOptions?.let { tp ->
            if (!tp.sensitivity.isFinite() || tp.sensitivity <= 0f || tp.sensitivity > TouchpadOptions.MAX_SENSITIVITY) {
                errors += "$prefix.touchpadOptions.sensitivity must be in (0, ${TouchpadOptions.MAX_SENSITIVITY}]."
            }
        }
    }

    private fun validateAction(
        prefix: String,
        widgetId: String,
        action: LayoutAction,
        macroIds: Set<String>,
        errors: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        when (action) {
            is LayoutAction.GamepadButton -> Unit
            is LayoutAction.GamepadAxis -> {
                if (!action.value.isFinite() || action.value !in -1f..1f) {
                    errors += "$prefix.action.value must be in [-1, 1]."
                }
            }
            is LayoutAction.Trigger -> Unit
            is LayoutAction.Macro -> {
                if (action.macroId !in macroIds) {
                    errors += "$prefix.action references unknown macroId '${action.macroId}'."
                }
            }
            LayoutAction.MotionSwitch -> Unit
            LayoutAction.TiltSwitch -> Unit
            LayoutAction.Recenter -> Unit
            is LayoutAction.Key -> {
                if (action.keyCode.isBlank()) {
                    errors += "$prefix.action.keyCode must be non-blank."
                } else if (PcActionAllowlist.resolveKeyCode(action.keyCode) == null) {
                    warnings += "Widget '$widgetId' uses unknown Key code '${action.keyCode}'; ignored at runtime."
                }
                for (mod in action.modifiers) {
                    if (PcActionAllowlist.resolveModifierMask(mod) == 0) {
                        warnings += "Widget '$widgetId' uses unknown Key modifier '$mod'; ignored at runtime."
                    }
                }
            }
            is LayoutAction.MouseButton -> {
                if (action.button.isBlank()) {
                    errors += "$prefix.action.button must be non-blank."
                } else if (PcActionAllowlist.resolveMouseButtonMask(action.button) == 0) {
                    warnings += "Widget '$widgetId' uses unknown MouseButton '${action.button}'; ignored at runtime."
                }
            }
            is LayoutAction.MouseMove -> {
                if (!action.dx.isFinite() || !action.dy.isFinite()) errors += "$prefix.action MouseMove must be finite."
            }
        }
    }

    private fun validateHardwareBindings(
        bindings: List<HardwareKeyBinding>,
        errors: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        if (bindings.size > MAX_HARDWARE_BINDINGS) {
            errors += "Too many hardware bindings (${bindings.size}); maximum is $MAX_HARDWARE_BINDINGS."
        }
        val seenKeys = HashSet<Int>(bindings.size)
        for ((index, binding) in bindings.withIndex()) {
            val prefix = "hardwareBindings[$index]"
            if (!HardwareKeyAllowlist.isAllowed(binding.keyCode)) {
                errors += "$prefix.keyCode ${binding.keyCode} is not an allowed physical button."
            } else if (!seenKeys.add(binding.keyCode)) {
                errors += "Duplicate hardware binding keyCode ${binding.keyCode}."
            }
            if (binding.label.isBlank() || binding.label.length > MAX_LABEL_LENGTH) {
                errors += "$prefix.label must be 1..$MAX_LABEL_LENGTH non-blank characters."
            }
            if (!HardwareKeyAllowlist.isSupportedAction(binding.action)) {
                errors += "$prefix.action must be GamepadButton, Trigger, Key, or MouseButton."
            } else {
                validateAction(prefix, binding.label.ifBlank { "hw_$index" }, binding.action, emptySet(), errors, warnings)
            }
        }
    }

    private fun validateCurve(prefix: String, curve: ResponseCurveSpec, errors: MutableList<String>) {
        if (!curve.param.isFinite() || curve.param !in ResponseCurve.MIN_EXPO_PARAM..ResponseCurve.MAX_EXPO_PARAM) {
            errors += "$prefix.param must be in [${ResponseCurve.MIN_EXPO_PARAM}, ${ResponseCurve.MAX_EXPO_PARAM}]."
        }
    }

    private fun validateMotion(m: LayoutMotionConfig, errors: MutableList<String>) {
        if (!m.sensitivityX.isFinite() || m.sensitivityX < 0f) errors += "motion.sensitivityX must be >= 0."
        if (!m.sensitivityY.isFinite() || m.sensitivityY < 0f) errors += "motion.sensitivityY must be >= 0."
        if (!m.deadzone.isFinite() || m.deadzone < 0f) errors += "motion.deadzone must be >= 0."
        if (!m.smoothing.isFinite() || m.smoothing !in 0f..1f) errors += "motion.smoothing must be in [0, 1]."
        if (!m.tiltRangeDegrees.isFinite() || m.tiltRangeDegrees <= 0f) errors += "motion.tiltRangeDegrees must be > 0."
        if (!m.fullScaleRadPerSec.isFinite() || m.fullScaleRadPerSec <= 0f) errors += "motion.fullScaleRadPerSec must be > 0."
        if (!m.tiltCenterDegrees.isFinite() || m.tiltCenterDegrees !in -180f..180f) {
            errors += "motion.tiltCenterDegrees must be in [-180, 180]."
        }
        if (!m.tiltDeadzone.isFinite() || m.tiltDeadzone < 0f || m.tiltDeadzone >= 1f) {
            errors += "motion.tiltDeadzone must be in [0, 1)."
        }
        if (m.tiltSmoothing != null && (!m.tiltSmoothing.isFinite() || m.tiltSmoothing !in 0f..1f)) {
            errors += "motion.tiltSmoothing must be in [0, 1]."
        }
        validateCurve("motion.accelerationCurve", m.accelerationCurve, errors)
        m.tiltCurve?.let { validateCurve("motion.tiltCurve", it, errors) }
    }
}
