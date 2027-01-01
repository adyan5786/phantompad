package io.github.adyan5786.phantompad.ui

import io.github.adyan5786.phantompad.core.layout.LayoutOrientation
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.adyan5786.phantompad.core.input.ResponseCurveType
import io.github.adyan5786.phantompad.core.input.SliderAxis
import io.github.adyan5786.phantompad.core.input.StickDeadzoneShape
import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.TriggerMode
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.layout.ButtonInputMode
import io.github.adyan5786.phantompad.core.layout.ButtonOptions
import io.github.adyan5786.phantompad.core.layout.DpadOptions
import io.github.adyan5786.phantompad.core.layout.GamepadButtonId
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutMotionConfig
import io.github.adyan5786.phantompad.core.layout.LayoutTransform
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.ResponseCurveSpec
import io.github.adyan5786.phantompad.core.layout.StickOptions
import io.github.adyan5786.phantompad.core.layout.TouchpadOptions
import io.github.adyan5786.phantompad.core.layout.TriggerOptions
import io.github.adyan5786.phantompad.core.layout.WidgetType
import io.github.adyan5786.phantompad.core.layout.WidgetVisibilitySpec
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.motion.TiltAxis
import io.github.adyan5786.phantompad.core.motion.TiltOutputAxis
import io.github.adyan5786.phantompad.core.motion.YawSpace
import io.github.adyan5786.phantompad.core.protocol.PcKeyCode
import kotlin.math.roundToInt

data class EditorColorTokenOption(
    val token: String,
    val label: String,
    val color: Color,
)

data class EditorIconOption(
    val iconId: String?,
    val label: String,
)

enum class SupportedButtonActionKind(val label: String) {
    GAMEPAD_BUTTON("Button"),
    MOTION_SWITCH("Motion toggle"),
    TILT_SWITCH("Tilt switch"),
    RECENTER("Recenter"),
    KEY("Key"),
    MOUSE_BUTTON("Mouse button"),
    MOUSE_MOVE("Mouse move"),
}

internal val CURATED_PC_KEY_OPTIONS: List<PcKeyCode> = listOf(
    PcKeyCode.MEDIA_PLAY_PAUSE,
    PcKeyCode.MEDIA_PREV,
    PcKeyCode.MEDIA_NEXT,
    PcKeyCode.MEDIA_STOP,
    PcKeyCode.VOLUME_MUTE,
    PcKeyCode.VOLUME_DOWN,
    PcKeyCode.VOLUME_UP,
    PcKeyCode.SPACE,
    PcKeyCode.ENTER,
    PcKeyCode.ESCAPE,
    PcKeyCode.TAB,
    PcKeyCode.BACKSPACE,
    PcKeyCode.DELETE,
    PcKeyCode.HOME,
    PcKeyCode.END,
    PcKeyCode.PAGE_UP,
    PcKeyCode.PAGE_DOWN,
    PcKeyCode.ARROW_UP,
    PcKeyCode.ARROW_DOWN,
    PcKeyCode.ARROW_LEFT,
    PcKeyCode.ARROW_RIGHT,
) + (PcKeyCode.entries.filter { it.name.startsWith("F") && it.name.length <= 3 }) +
    (PcKeyCode.entries.filter { it.name.length == 1 }) +
    (PcKeyCode.entries.filter { it.name.startsWith("DIGIT_") })

internal val PC_MODIFIER_OPTIONS: List<String> = listOf("CTRL", "SHIFT", "ALT", "WIN")
internal val PC_MOUSE_BUTTON_OPTIONS: List<String> = listOf("LEFT", "RIGHT", "MIDDLE", "BACK", "FORWARD")

val EDITOR_COLOR_TOKENS: List<EditorColorTokenOption> = listOf(
    EditorColorTokenOption("neutral", "Neutral", DesignColors.Outline),
    EditorColorTokenOption("accent", "Red", DesignColors.Accent),
    EditorColorTokenOption("abxy_a", "A green", DesignColors.AbxyA),
    EditorColorTokenOption("abxy_b", "B red", DesignColors.AbxyB),
    EditorColorTokenOption("abxy_x", "X blue", DesignColors.AbxyX),
    EditorColorTokenOption("abxy_y", "Y yellow", DesignColors.AbxyY),
    EditorColorTokenOption("magenta", "Magenta", DesignColors.Magenta),
    EditorColorTokenOption("indigo", "Indigo", DesignColors.Indigo),
)

val EDITOR_ICON_OPTIONS: List<EditorIconOption> = listOf(
    EditorIconOption(null, "None"),
    EditorIconOption(ControllerIcons.SHAPE_CROSS, "Cross"),
    EditorIconOption(ControllerIcons.SHAPE_CIRCLE, "Circle"),
    EditorIconOption(ControllerIcons.SHAPE_SQUARE, "Square"),
    EditorIconOption(ControllerIcons.SHAPE_TRIANGLE, "Triangle"),
    EditorIconOption(ControllerIcons.ARROW_UP, "Up"),
    EditorIconOption(ControllerIcons.ARROW_DOWN, "Down"),
    EditorIconOption(ControllerIcons.ARROW_LEFT, "Left"),
    EditorIconOption(ControllerIcons.ARROW_RIGHT, "Right"),
    EditorIconOption(ControllerIcons.LETTER_A, "Letter A"),
    EditorIconOption(ControllerIcons.LETTER_B, "Letter B"),
    EditorIconOption(ControllerIcons.LETTER_X, "Letter X"),
    EditorIconOption(ControllerIcons.LETTER_Y, "Letter Y"),
)

private enum class PropertySheetTab(val label: String) {
    CONTROL("Control"),
    MOTION("Motion"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LayoutEditorPropertySheet(
    viewModel: LayoutEditorViewModel,
    onDismiss: () -> Unit,
) {
    val selectedWidget = viewModel.document.widgets.firstOrNull { it.id == viewModel.selectedWidgetId }
    var activeTab by remember(selectedWidget?.id == null) {
        mutableStateOf(if (selectedWidget != null) PropertySheetTab.CONTROL else PropertySheetTab.MOTION)
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DesignColors.Surface,
        contentColor = DesignColors.TextPrimary,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PropertyChip(
                        label = if (selectedWidget != null) {
                            "${selectedWidget.label.ifBlank { selectedWidget.type.name }} · Control"
                        } else {
                            "Control"
                        },
                        selected = activeTab == PropertySheetTab.CONTROL,
                        onClick = { activeTab = PropertySheetTab.CONTROL },
                    )
                    PropertyChip(
                        label = "Motion",
                        selected = activeTab == PropertySheetTab.MOTION,
                        onClick = { activeTab = PropertySheetTab.MOTION },
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Done", color = DesignColors.TextPrimary)
                }
            }

            viewModel.propertyErrorMessage?.let { msg ->
                StatusBanner(
                    tone = BannerTone.ERROR,
                    tag = "Error",
                    message = msg,
                )
            }

            HorizontalDivider(thickness = 1.dp, color = DesignColors.Outline)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (activeTab) {
                    PropertySheetTab.CONTROL -> {
                        if (selectedWidget == null) {
                            Text(
                                text = "Select a control on the canvas to edit its properties, or use Motion for layout-wide gyro and tilt settings.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = DesignColors.TextSecondary,
                            )
                        } else {
                            ControlPropertiesSection(widget = selectedWidget, viewModel = viewModel)
                        }
                    }
                    PropertySheetTab.MOTION -> {
                        LayoutMotionSection(
                            motion = viewModel.document.motion,
                            layoutOrientation = viewModel.document.orientation,
                            onMotionChange = { next, key -> viewModel.setMotionConfig(next, key) },
                            nextKey = { viewModel.nextSliderCoalesceKey(it) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlPropertiesSection(
    widget: LayoutWidget,
    viewModel: LayoutEditorViewModel,
) {
    var labelDraft by remember(widget.id, widget.label) { mutableStateOf(widget.label) }
    val labelKey = remember(widget.id) { viewModel.nextSliderCoalesceKey("label_${widget.id}") }
    val overlapsAnother = remember(viewModel.document.widgets, widget.id) {
        LayoutTransform.isHeavilyOverlapped(widget, viewModel.document.widgets)
    }

    if (overlapsAnother) {
        Text(
            text = "Overlaps another widget",
            style = MaterialTheme.typography.bodySmall,
            color = DesignColors.Warning,
        )
    }

    SectionHeader("Appearance")
    OutlinedTextField(
        value = labelDraft,
        onValueChange = { next ->
            if (next.length <= LayoutValidator.MAX_LABEL_LENGTH) {
                labelDraft = next
                viewModel.setLabel(widget.id, next, coalesceKey = labelKey)
            }
        },
        label = { Text("Label") },
        singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = DesignColors.Accent,
            unfocusedBorderColor = DesignColors.Outline,
            focusedTextColor = DesignColors.TextPrimary,
            unfocusedTextColor = DesignColors.TextPrimary,
        ),
        modifier = Modifier.fillMaxWidth(),
    )

    CoalescedSliderRow(
        label = "Opacity",
        value = widget.opacity,
        valueRange = 0f..1f,
        valueText = "${(widget.opacity * 100f).roundToInt()}%",
        sliderTag = "opacity_${widget.id}",
        nextKey = { viewModel.nextSliderCoalesceKey(it) },
        onChange = { v, key -> viewModel.setOpacity(widget.id, v, coalesceKey = key) },
    )

    CoalescedSliderRow(
        label = "Hit padding",
        value = widget.hitPadding,
        valueRange = 0f..0.15f,
        valueText = "${(widget.hitPadding * 100f).roundToInt()}%",
        sliderTag = "hitpad_${widget.id}",
        nextKey = { viewModel.nextSliderCoalesceKey(it) },
        onChange = { v, key -> viewModel.setHitPadding(widget.id, v, coalesceKey = key) },
    )

    FieldLabel("Colour")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val currentToken = widget.colorToken ?: "neutral"
        for (opt in EDITOR_COLOR_TOKENS) {
            val selected = currentToken == opt.token
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (selected) DesignColors.SurfaceRaised else DesignColors.Bg,
                border = BorderStroke(1.dp, if (selected) DesignColors.Accent else DesignColors.Outline),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable {
                        viewModel.setColorToken(widget.id, if (opt.token == "neutral") null else opt.token)
                    }
                    .semantics { contentDescription = "Colour ${opt.label}" },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .background(opt.color, CircleShape),
                    )
                    Text(
                        text = opt.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) DesignColors.TextPrimary else DesignColors.TextSecondary,
                    )
                }
            }
        }
    }

    FieldLabel("Icon")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (opt in EDITOR_ICON_OPTIONS) {
            PropertyChip(
                label = opt.label,
                selected = widget.iconId == opt.iconId,
                onClick = { viewModel.setIconId(widget.id, opt.iconId) },
            )
        }
    }

    HorizontalDivider(thickness = 1.dp, color = DesignColors.Outline)
    SectionHeader("Action & options")

    when (widget.type) {
        WidgetType.BUTTON -> ButtonOptionsSection(widget = widget, viewModel = viewModel)
        WidgetType.TRIGGER -> TriggerOptionsSection(widget = widget, viewModel = viewModel)
        WidgetType.STICK -> StickOptionsSection(widget = widget, viewModel = viewModel)
        WidgetType.DPAD -> DpadOptionsSection(widget = widget, viewModel = viewModel)
        WidgetType.TOUCHPAD -> TouchpadOptionsSection(widget = widget, viewModel = viewModel)
    }

    HorizontalDivider(thickness = 1.dp, color = DesignColors.Outline)
    VisibilitySection(
        visibleWhen = widget.visibleWhen,
        onChange = { viewModel.setVisibleWhen(widget.id, it) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ButtonOptionsSection(
    widget: LayoutWidget,
    viewModel: LayoutEditorViewModel,
) {
    val action = widget.action
    val currentKind = when (action) {
        is LayoutAction.MotionSwitch -> SupportedButtonActionKind.MOTION_SWITCH
        is LayoutAction.TiltSwitch -> SupportedButtonActionKind.TILT_SWITCH
        is LayoutAction.Recenter -> SupportedButtonActionKind.RECENTER
        is LayoutAction.GamepadButton -> SupportedButtonActionKind.GAMEPAD_BUTTON
        is LayoutAction.Key -> SupportedButtonActionKind.KEY
        is LayoutAction.MouseButton -> SupportedButtonActionKind.MOUSE_BUTTON
        is LayoutAction.MouseMove -> SupportedButtonActionKind.MOUSE_MOVE
        else -> null
    }
    FieldLabel("Action")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (kind in SupportedButtonActionKind.entries) {
            PropertyChip(
                label = kind.label,
                selected = currentKind == kind,
                onClick = {
                    val nextAction = when (kind) {
                        SupportedButtonActionKind.GAMEPAD_BUTTON ->
                            (action as? LayoutAction.GamepadButton)
                                ?: LayoutAction.GamepadButton(GamepadButtonId.A)
                        SupportedButtonActionKind.MOTION_SWITCH -> LayoutAction.MotionSwitch
                        SupportedButtonActionKind.TILT_SWITCH -> LayoutAction.TiltSwitch
                        SupportedButtonActionKind.RECENTER -> LayoutAction.Recenter
                        SupportedButtonActionKind.KEY ->
                            (action as? LayoutAction.Key) ?: LayoutAction.Key(PcKeyCode.SPACE.name)
                        SupportedButtonActionKind.MOUSE_BUTTON ->
                            (action as? LayoutAction.MouseButton) ?: LayoutAction.MouseButton("LEFT")
                        SupportedButtonActionKind.MOUSE_MOVE ->
                            (action as? LayoutAction.MouseMove) ?: LayoutAction.MouseMove(0f, 0f)
                    }
                    viewModel.setAction(widget.id, nextAction)
                },
            )
        }
    }

    if (action is LayoutAction.GamepadButton) {
        FieldLabel("Gamepad button")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (btn in GamepadButtonId.entries) {
                PropertyChip(
                    label = formatButtonName(btn),
                    selected = action.button == btn,
                    onClick = {
                        viewModel.setAction(
                            widget.id,
                            action.copy(button = btn, chord = action.chord.filter { it != btn }),
                        )
                    },
                )
            }
        }
        FieldLabel("Extra chord buttons (optional)")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (btn in GamepadButtonId.entries) {
                if (btn == action.button) continue
                val inChord = btn in action.chord
                PropertyChip(
                    label = formatButtonName(btn),
                    selected = inChord,
                    onClick = {
                        val nextChord = if (inChord) action.chord - btn else action.chord + btn
                        viewModel.setAction(widget.id, action.copy(chord = nextChord))
                    },
                )
            }
        }
    } else if (action is LayoutAction.Key) {
        FieldLabel("Key or media action")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (key in CURATED_PC_KEY_OPTIONS) {
                PropertyChip(
                    label = formatPcKeyLabel(key),
                    selected = action.keyCode.equals(key.name, ignoreCase = true),
                    onClick = {
                        viewModel.setAction(widget.id, action.copy(keyCode = key.name))
                    },
                )
            }
        }
        FieldLabel("Modifiers")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (mod in PC_MODIFIER_OPTIONS) {
                val selected = action.modifiers.any { it.equals(mod, ignoreCase = true) }
                PropertyChip(
                    label = mod,
                    selected = selected,
                    onClick = {
                        val nextMods = if (selected) {
                            action.modifiers.filterNot { it.equals(mod, ignoreCase = true) }
                        } else {
                            action.modifiers + mod
                        }
                        viewModel.setAction(widget.id, action.copy(modifiers = nextMods))
                    },
                )
            }
        }
    } else if (action is LayoutAction.MouseButton) {
        FieldLabel("Mouse button")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (btn in PC_MOUSE_BUTTON_OPTIONS) {
                PropertyChip(
                    label = btn.lowercase().replaceFirstChar { it.uppercase() },
                    selected = action.button.equals(btn, ignoreCase = true),
                    onClick = { viewModel.setAction(widget.id, LayoutAction.MouseButton(btn)) },
                )
            }
        }
    } else if (action is LayoutAction.MouseMove) {
        CoalescedSliderRow(
            label = "Move X",
            value = action.dx.coerceIn(-50f, 50f),
            valueRange = -50f..50f,
            valueText = "${action.dx.roundToInt()} px",
            sliderTag = "mmove_dx_${widget.id}",
            nextKey = { viewModel.nextSliderCoalesceKey(it) },
            onChange = { v, _ -> viewModel.setAction(widget.id, action.copy(dx = v.roundToInt().toFloat())) },
        )
        CoalescedSliderRow(
            label = "Move Y",
            value = action.dy.coerceIn(-50f, 50f),
            valueRange = -50f..50f,
            valueText = "${action.dy.roundToInt()} px",
            sliderTag = "mmove_dy_${widget.id}",
            nextKey = { viewModel.nextSliderCoalesceKey(it) },
            onChange = { v, _ -> viewModel.setAction(widget.id, action.copy(dy = v.roundToInt().toFloat())) },
        )
    } else if (action != null && (action is LayoutAction.Macro || action.isReserved)) {
        Text(
            text = "This control uses an unsupported action. Pick a supported action above to replace it.",
            style = MaterialTheme.typography.bodySmall,
            color = DesignColors.TextSecondary,
        )
    }

    val mode = widget.buttonOptions?.mode ?: ButtonInputMode.HOLD
    FieldLabel("Press behaviour")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PropertyChip(
            label = "Hold",
            selected = mode == ButtonInputMode.HOLD,
            onClick = { viewModel.setButtonOptions(widget.id, ButtonOptions(mode = ButtonInputMode.HOLD)) },
        )
        PropertyChip(
            label = "Toggle",
            selected = mode == ButtonInputMode.TOGGLE,
            onClick = { viewModel.setButtonOptions(widget.id, ButtonOptions(mode = ButtonInputMode.TOGGLE)) },
        )
    }
}

internal fun triggerOptionsForModeSwitch(
    widget: LayoutWidget,
    current: TriggerOptions,
    targetMode: TriggerMode,
): TriggerOptions = if (targetMode == TriggerMode.SLIDER && current.mode == TriggerMode.BUTTON && widget.w > widget.h) {
    current.copy(mode = TriggerMode.SLIDER, axis = SliderAxis.HORIZONTAL_RIGHT)
} else {
    current.copy(mode = targetMode)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TriggerOptionsSection(
    widget: LayoutWidget,
    viewModel: LayoutEditorViewModel,
) {
    val currentTarget = (widget.action as? LayoutAction.Trigger)?.target ?: TriggerTarget.LEFT
    val opts = widget.triggerOptions ?: TriggerOptions()

    FieldLabel("Trigger side")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PropertyChip(
            label = "Left (LT)",
            selected = currentTarget == TriggerTarget.LEFT,
            onClick = { viewModel.setAction(widget.id, LayoutAction.Trigger(TriggerTarget.LEFT)) },
        )
        PropertyChip(
            label = "Right (RT)",
            selected = currentTarget == TriggerTarget.RIGHT,
            onClick = { viewModel.setAction(widget.id, LayoutAction.Trigger(TriggerTarget.RIGHT)) },
        )
    }

    FieldLabel("Input mode")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PropertyChip(
            label = "Button",
            selected = opts.mode == TriggerMode.BUTTON,
            onClick = {
                viewModel.setTriggerOptions(
                    widget.id,
                    triggerOptionsForModeSwitch(widget, opts, TriggerMode.BUTTON),
                )
            },
        )
        PropertyChip(
            label = "Slider",
            selected = opts.mode == TriggerMode.SLIDER,
            onClick = {
                viewModel.setTriggerOptions(
                    widget.id,
                    triggerOptionsForModeSwitch(widget, opts, TriggerMode.SLIDER),
                )
            },
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text("Sticky / lock", style = MaterialTheme.typography.labelLarge, color = DesignColors.TextPrimary)
            Text(
                text = "Tap to lock on/off for Button; holds last level for Slider.",
                style = MaterialTheme.typography.bodySmall,
                color = DesignColors.TextSecondary,
            )
        }
        Switch(
            checked = opts.sticky,
            onCheckedChange = { viewModel.setTriggerOptions(widget.id, opts.copy(sticky = it)) },
            colors = SwitchDefaults.colors(
                checkedThumbColor = DesignColors.OnAccent,
                checkedTrackColor = DesignColors.Accent,
            ),
        )
    }

    if (opts.mode == TriggerMode.SLIDER) {
        FieldLabel("Slide axis")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (axis in listOf(
                SliderAxis.HORIZONTAL_RIGHT,
                SliderAxis.HORIZONTAL_LEFT,
                SliderAxis.VERTICAL_DOWN,
                SliderAxis.VERTICAL_UP,
            )) {
                PropertyChip(
                    label = when (axis) {
                        SliderAxis.HORIZONTAL_RIGHT -> "Left -> Right"
                        SliderAxis.HORIZONTAL_LEFT -> "Right -> Left"
                        SliderAxis.VERTICAL_DOWN -> "Top -> Bottom"
                        SliderAxis.VERTICAL_UP -> "Bottom -> Top"
                    },
                    selected = opts.axis == axis,
                    onClick = { viewModel.setTriggerOptions(widget.id, opts.copy(axis = axis)) },
                )
            }
        }
        CoalescedSliderRow(
            label = "Dead zone",
            value = opts.deadzone,
            valueRange = 0f..0.95f,
            valueText = "${(opts.deadzone * 100f).roundToInt()}%",
            sliderTag = "trig_dz_${widget.id}",
            nextKey = { viewModel.nextSliderCoalesceKey(it) },
            onChange = { v, key ->
                val clampedHair = if (opts.hairTriggerThreshold <= v) {
                    (v + 0.02f).coerceIn(0.10f, 1.0f)
                } else {
                    opts.hairTriggerThreshold
                }
                viewModel.setTriggerOptions(
                    widget.id,
                    opts.copy(deadzone = v, hairTriggerThreshold = clampedHair),
                    key,
                )
            },
        )
        CoalescedSliderRow(
            label = "Hair-trigger",
            value = opts.hairTriggerThreshold.coerceIn(0.10f, 1.0f),
            valueRange = 0.10f..1.0f,
            valueText = if (opts.hairTriggerThreshold >= 0.995f) "100% (Full)" else "${(opts.hairTriggerThreshold * 100f).roundToInt()}%",
            sliderTag = "trig_hair_${widget.id}",
            nextKey = { viewModel.nextSliderCoalesceKey(it) },
            onChange = { v, key ->
                val minHair = (opts.deadzone + 0.02f).coerceIn(0.10f, 1.0f)
                viewModel.setTriggerOptions(
                    widget.id,
                    opts.copy(hairTriggerThreshold = v.coerceIn(minHair, 1.0f)),
                    key,
                )
            },
        )
    }
}

@Composable
private fun StickOptionsSection(
    widget: LayoutWidget,
    viewModel: LayoutEditorViewModel,
) {
    val opts = widget.stickOptions ?: StickOptions(target = StickTarget.LEFT)

    FieldLabel("Stick side")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PropertyChip(
            label = "Left stick",
            selected = opts.target == StickTarget.LEFT,
            onClick = { viewModel.setStickOptions(widget.id, opts.copy(target = StickTarget.LEFT)) },
        )
        PropertyChip(
            label = "Right stick",
            selected = opts.target == StickTarget.RIGHT,
            onClick = { viewModel.setStickOptions(widget.id, opts.copy(target = StickTarget.RIGHT)) },
        )
    }

    FieldLabel("Origin mode")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (mode in StickOriginMode.entries) {
            PropertyChip(
                label = when (mode) {
                    StickOriginMode.FIXED -> "Fixed"
                    StickOriginMode.RELATIVE -> "Relative"
                    StickOriginMode.FLOATING -> "Floating"
                },
                selected = opts.originMode == mode,
                onClick = { viewModel.setStickOptions(widget.id, opts.copy(originMode = mode)) },
            )
        }
    }

    CoalescedSliderRow(
        label = "Travel radius",
        value = opts.travelRadius,
        valueRange = 0.02f..0.5f,
        valueText = formatDec2(opts.travelRadius),
        sliderTag = "stick_tr_${widget.id}",
        nextKey = { viewModel.nextSliderCoalesceKey(it) },
        onChange = { v, key -> viewModel.setStickOptions(widget.id, opts.copy(travelRadius = v), key) },
    )
    FieldLabel("Deadzone shape")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PropertyChip(
            label = "Radial",
            selected = opts.deadzoneShape == StickDeadzoneShape.RADIAL,
            onClick = {
                viewModel.setStickOptions(widget.id, opts.copy(deadzoneShape = StickDeadzoneShape.RADIAL))
            },
        )
        PropertyChip(
            label = "Axial",
            selected = opts.deadzoneShape == StickDeadzoneShape.AXIAL,
            onClick = {
                viewModel.setStickOptions(widget.id, opts.copy(deadzoneShape = StickDeadzoneShape.AXIAL))
            },
        )
    }
    CoalescedSliderRow(
        label = "Dead zone",
        value = opts.deadzone,
        valueRange = 0f..0.95f,
        valueText = "${(opts.deadzone * 100f).roundToInt()}%",
        sliderTag = "stick_dz_${widget.id}",
        nextKey = { viewModel.nextSliderCoalesceKey(it) },
        onChange = { v, key ->
            val maxOuter = (0.98f - v).coerceIn(0f, 0.5f)
            viewModel.setStickOptions(
                widget.id,
                opts.copy(deadzone = v, outerDeadzone = opts.outerDeadzone.coerceAtMost(maxOuter)),
                key,
            )
        },
    )
    CoalescedSliderRow(
        label = "Outer deadzone",
        value = opts.outerDeadzone.coerceIn(0f, 0.5f),
        valueRange = 0f..0.5f,
        valueText = "${(opts.outerDeadzone * 100f).roundToInt()}%",
        sliderTag = "stick_odz_${widget.id}",
        nextKey = { viewModel.nextSliderCoalesceKey(it) },
        onChange = { v, key ->
            val maxOuter = (0.98f - opts.deadzone).coerceIn(0f, 0.5f)
            viewModel.setStickOptions(
                widget.id,
                opts.copy(outerDeadzone = v.coerceIn(0f, maxOuter)),
                key,
            )
        },
    )
    CoalescedSliderRow(
        label = "Outer clamp",
        value = opts.outerClamp,
        valueRange = 0.1f..1f,
        valueText = "${(opts.outerClamp * 100f).roundToInt()}%",
        sliderTag = "stick_oc_${widget.id}",
        nextKey = { viewModel.nextSliderCoalesceKey(it) },
        onChange = { v, key -> viewModel.setStickOptions(widget.id, opts.copy(outerClamp = v), key) },
    )

    FieldLabel("Response curve")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PropertyChip(
            label = "Linear",
            selected = opts.curve.type == ResponseCurveType.LINEAR,
            onClick = {
                viewModel.setStickOptions(widget.id, opts.copy(curve = ResponseCurveSpec(ResponseCurveType.LINEAR, 1f)))
            },
        )
        PropertyChip(
            label = "Expo",
            selected = opts.curve.type == ResponseCurveType.EXPO,
            onClick = {
                val p = if (opts.curve.type == ResponseCurveType.EXPO) opts.curve.param else 1.8f
                viewModel.setStickOptions(widget.id, opts.copy(curve = ResponseCurveSpec(ResponseCurveType.EXPO, p)))
            },
        )
    }
    if (opts.curve.type == ResponseCurveType.EXPO) {
        CoalescedSliderRow(
            label = "Curve strength",
            value = opts.curve.param,
            valueRange = 0.05f..10f,
            valueText = formatDec2(opts.curve.param),
            sliderTag = "stick_expo_${widget.id}",
            nextKey = { viewModel.nextSliderCoalesceKey(it) },
            onChange = { v, key ->
                viewModel.setStickOptions(widget.id, opts.copy(curve = ResponseCurveSpec(ResponseCurveType.EXPO, v)), key)
            },
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Touch zone", style = MaterialTheme.typography.labelLarge, color = DesignColors.TextPrimary)
            Text(
                text = if (opts.touchZone != null) {
                    "Custom zone (turn on Hitboxes to drag)"
                } else {
                    "Default zone for ${opts.originMode.name.lowercase()} stick"
                },
                style = MaterialTheme.typography.bodySmall,
                color = DesignColors.TextSecondary,
            )
        }
        if (opts.touchZone != null) {
            TextButton(
                onClick = { viewModel.resetStickTouchZone(widget.id) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text("Reset to default", color = DesignColors.Accent)
            }
        }
    }
}

@Composable
private fun DpadOptionsSection(
    widget: LayoutWidget,
    viewModel: LayoutEditorViewModel,
) {
    val opts = widget.dpadOptions ?: DpadOptions()
    Text(
        text = "Fixed to D-pad",
        style = MaterialTheme.typography.bodyMedium,
        color = DesignColors.TextSecondary,
    )
    CoalescedSliderRow(
        label = "Dead zone",
        value = opts.deadzoneRatio,
        valueRange = 0f..0.9f,
        valueText = "${(opts.deadzoneRatio * 100f).roundToInt()}%",
        sliderTag = "dpad_dz_${widget.id}",
        nextKey = { viewModel.nextSliderCoalesceKey(it) },
        onChange = { v, key -> viewModel.setDpadOptions(widget.id, opts.copy(deadzoneRatio = v), key) },
    )
    CoalescedSliderRow(
        label = "Angle hysteresis",
        value = opts.angularHysteresisDeg,
        valueRange = 0f..22f,
        valueText = "${opts.angularHysteresisDeg.roundToInt()}°",
        sliderTag = "dpad_ang_${widget.id}",
        nextKey = { viewModel.nextSliderCoalesceKey(it) },
        onChange = { v, key -> viewModel.setDpadOptions(widget.id, opts.copy(angularHysteresisDeg = v), key) },
    )
    CoalescedSliderRow(
        label = "Radial hysteresis",
        value = opts.radialHysteresisRatio,
        valueRange = 0f..0.9f,
        valueText = "${(opts.radialHysteresisRatio * 100f).roundToInt()}%",
        sliderTag = "dpad_rad_${widget.id}",
        nextKey = { viewModel.nextSliderCoalesceKey(it) },
        onChange = { v, key -> viewModel.setDpadOptions(widget.id, opts.copy(radialHysteresisRatio = v), key) },
    )
}

@Composable
private fun TouchpadOptionsSection(
    widget: LayoutWidget,
    viewModel: LayoutEditorViewModel,
) {
    val opts = widget.touchpadOptions ?: TouchpadOptions()
    Text(
        text = "1-finger move & tap left-click; 2-finger scroll & tap right-click.",
        style = MaterialTheme.typography.bodySmall,
        color = DesignColors.TextSecondary,
    )
    CoalescedSliderRow(
        label = "Sensitivity",
        value = opts.sensitivity.coerceIn(0.1f, TouchpadOptions.MAX_SENSITIVITY),
        valueRange = 0.1f..TouchpadOptions.MAX_SENSITIVITY,
        valueText = formatDec2(opts.sensitivity),
        sliderTag = "tp_sens_${widget.id}",
        nextKey = { viewModel.nextSliderCoalesceKey(it) },
        onChange = { v, key -> viewModel.setTouchpadOptions(widget.id, opts.copy(sensitivity = v), key) },
    )
    Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Tap to click", style = MaterialTheme.typography.bodyMedium, color = DesignColors.TextPrimary)
        Switch(
            checked = opts.tapToClick,
            onCheckedChange = { viewModel.setTouchpadOptions(widget.id, opts.copy(tapToClick = it)) },
            colors = SwitchDefaults.colors(checkedThumbColor = DesignColors.OnAccent, checkedTrackColor = DesignColors.Accent),
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Two-finger scroll", style = MaterialTheme.typography.bodyMedium, color = DesignColors.TextPrimary)
        Switch(
            checked = opts.twoFingerScroll,
            onCheckedChange = { viewModel.setTouchpadOptions(widget.id, opts.copy(twoFingerScroll = it)) },
            colors = SwitchDefaults.colors(checkedThumbColor = DesignColors.OnAccent, checkedTrackColor = DesignColors.Accent),
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Invert scroll", style = MaterialTheme.typography.bodyMedium, color = DesignColors.TextPrimary)
        Switch(
            checked = opts.invertScroll,
            onCheckedChange = { viewModel.setTouchpadOptions(widget.id, opts.copy(invertScroll = it)) },
            colors = SwitchDefaults.colors(checkedThumbColor = DesignColors.OnAccent, checkedTrackColor = DesignColors.Accent),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VisibilitySection(
    visibleWhen: WidgetVisibilitySpec?,
    onChange: (WidgetVisibilitySpec?) -> Unit,
) {
    SectionHeader("Show only when")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PropertyChip(
            label = "Always show",
            selected = visibleWhen == null,
            onClick = { onChange(null) },
        )
        PropertyChip(
            label = "Motion is on",
            selected = visibleWhen?.motionActive == true,
            onClick = {
                val base = visibleWhen ?: WidgetVisibilitySpec()
                onChange(base.copy(motionActive = if (base.motionActive == true) null else true).nullIfEmpty())
            },
        )
        PropertyChip(
            label = "Tilt is on",
            selected = visibleWhen?.tiltEnabled == true,
            onClick = {
                val base = visibleWhen ?: WidgetVisibilitySpec()
                onChange(base.copy(tiltEnabled = if (base.tiltEnabled == true) null else true).nullIfEmpty())
            },
        )
        PropertyChip(
            label = "Stick motion",
            selected = visibleWhen?.motionOutput == MotionOutput.STICK,
            onClick = {
                val base = visibleWhen ?: WidgetVisibilitySpec()
                val nextOut = if (base.motionOutput == MotionOutput.STICK) null else MotionOutput.STICK
                onChange(base.copy(motionOutput = nextOut).nullIfEmpty())
            },
        )
        PropertyChip(
            label = "DSU motion",
            selected = visibleWhen?.motionOutput == MotionOutput.DSU,
            onClick = {
                val base = visibleWhen ?: WidgetVisibilitySpec()
                val nextOut = if (base.motionOutput == MotionOutput.DSU) null else MotionOutput.DSU
                onChange(base.copy(motionOutput = nextOut).nullIfEmpty())
            },
        )
    }
    FieldLabel("Gyro modes")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val activeModes = visibleWhen?.gyroModes.orEmpty()
        for (mode in GyroMode.entries) {
            val selected = mode in activeModes
            PropertyChip(
                label = formatGyroMode(mode),
                selected = selected,
                onClick = {
                    val base = visibleWhen ?: WidgetVisibilitySpec()
                    val nextList = if (selected) activeModes - mode else activeModes + mode
                    onChange(base.copy(gyroModes = nextList.ifEmpty { null }).nullIfEmpty())
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LayoutMotionSection(
    motion: LayoutMotionConfig,
    layoutOrientation: LayoutOrientation,
    onMotionChange: (LayoutMotionConfig, String?) -> Unit,
    nextKey: (String) -> String,
) {
    val nativeDsuAllowed = isNativeDsuAllowed(layoutOrientation)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        SectionHeader("Layout motion defaults")
        TextButton(
            onClick = { onMotionChange(LayoutMotionConfig(), null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
        ) {
            Text("Reset to defaults", color = DesignColors.Accent)
        }
    }
    Text(
        text = "Saving a motion change clears any per-layout override so these defaults apply right away.",
        style = MaterialTheme.typography.bodySmall,
        color = DesignColors.TextSecondary,
    )

    FieldLabel("Motion output")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PropertyChip(
            label = "Right stick",
            selected = motion.motionOutput == MotionOutput.STICK,
            onClick = { onMotionChange(motion.copy(motionOutput = MotionOutput.STICK), null) },
        )
        if (nativeDsuAllowed) {
            PropertyChip(
                label = "DSU stream",
                selected = motion.motionOutput == MotionOutput.DSU,
                onClick = { onMotionChange(motion.copy(motionOutput = MotionOutput.DSU), null) },
            )
        }
    }
    if (!nativeDsuAllowed) {
        Text(
            text = PORTRAIT_DSU_NOTE,
            style = MaterialTheme.typography.bodySmall,
            color = DesignColors.TextSecondary,
        )
    }

    FieldLabel("Gyro mode")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (mode in GyroMode.entries) {
            PropertyChip(
                label = formatGyroMode(mode),
                selected = motion.gyroMode == mode,
                onClick = { onMotionChange(motion.copy(gyroMode = mode), null) },
            )
        }
    }

    CoalescedSliderRow(
        label = "Sensitivity X",
        value = motion.sensitivityX,
        valueRange = 0f..5f,
        valueText = formatDec2(motion.sensitivityX),
        sliderTag = "motion_sx",
        nextKey = nextKey,
        onChange = { v, key -> onMotionChange(motion.copy(sensitivityX = v), key) },
    )
    CoalescedSliderRow(
        label = "Sensitivity Y",
        value = motion.sensitivityY,
        valueRange = 0f..5f,
        valueText = formatDec2(motion.sensitivityY),
        sliderTag = "motion_sy",
        nextKey = nextKey,
        onChange = { v, key -> onMotionChange(motion.copy(sensitivityY = v), key) },
    )
    CoalescedSliderRow(
        label = "Smoothing",
        value = motion.smoothing,
        valueRange = 0f..1f,
        valueText = "${(motion.smoothing * 100f).roundToInt()}%",
        sliderTag = "motion_smooth",
        nextKey = nextKey,
        onChange = { v, key -> onMotionChange(motion.copy(smoothing = v), key) },
    )
    CoalescedSliderRow(
        label = "Gyro dead zone",
        value = motion.deadzone,
        valueRange = 0f..0.5f,
        valueText = formatDec2(motion.deadzone),
        sliderTag = "motion_dz",
        nextKey = nextKey,
        onChange = { v, key -> onMotionChange(motion.copy(deadzone = v), key) },
    )
    FieldLabel("Yaw space")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PropertyChip(
            label = "World (gravity)",
            selected = motion.yawSpace == YawSpace.GRAVITY,
            onClick = { onMotionChange(motion.copy(yawSpace = YawSpace.GRAVITY), null) },
        )
        PropertyChip(
            label = "Phone (local)",
            selected = motion.yawSpace == YawSpace.LOCAL,
            onClick = { onMotionChange(motion.copy(yawSpace = YawSpace.LOCAL), null) },
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Tilt steering", style = MaterialTheme.typography.labelLarge, color = DesignColors.TextPrimary)
        Switch(
            checked = motion.tiltEnabled,
            onCheckedChange = { onMotionChange(motion.copy(tiltEnabled = it), null) },
            colors = SwitchDefaults.colors(
                checkedTrackColor = DesignColors.Accent,
                checkedThumbColor = DesignColors.OnAccent,
            ),
        )
    }
    if (motion.tiltEnabled) {
        CoalescedSliderRow(
            label = "Tilt range",
            value = motion.tiltRangeDegrees,
            valueRange = 20f..90f,
            valueText = "${motion.tiltRangeDegrees.roundToInt()}°",
            sliderTag = "motion_trange",
            nextKey = nextKey,
            onChange = { v, key -> onMotionChange(motion.copy(tiltRangeDegrees = v), key) },
        )
        FieldLabel("Tilt axis")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PropertyChip(
                label = "Roll",
                selected = motion.tiltAxis == TiltAxis.ROLL,
                onClick = { onMotionChange(motion.copy(tiltAxis = TiltAxis.ROLL), null) },
            )
            PropertyChip(
                label = "Pitch",
                selected = motion.tiltAxis == TiltAxis.PITCH,
                onClick = { onMotionChange(motion.copy(tiltAxis = TiltAxis.PITCH), null) },
            )
        }
        FieldLabel("Tilt output")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (axis in TiltOutputAxis.entries) {
                PropertyChip(
                    label = when (axis) {
                        TiltOutputAxis.LEFT_X -> "Left X"
                        TiltOutputAxis.LEFT_Y -> "Left Y"
                        TiltOutputAxis.RIGHT_X -> "Right X"
                        TiltOutputAxis.RIGHT_Y -> "Right Y"
                    },
                    selected = motion.tiltTargetAxis == axis,
                    onClick = { onMotionChange(motion.copy(tiltTargetAxis = axis), null) },
                )
            }
        }
        CoalescedSliderRow(
            label = "Tilt dead zone",
            value = motion.tiltDeadzone,
            valueRange = 0f..0.5f,
            valueText = "${(motion.tiltDeadzone * 100f).roundToInt()}%",
            sliderTag = "motion_tdz",
            nextKey = nextKey,
            onChange = { v, key -> onMotionChange(motion.copy(tiltDeadzone = v), key) },
        )
    }
}

@Composable
private fun CoalescedSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    sliderTag: String,
    nextKey: (String) -> String,
    onChange: (Float, String) -> Unit,
) {
    var activeKey by remember(sliderTag) { mutableStateOf<String?>(null) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = DesignColors.TextPrimary)
            Text(valueText, style = MaterialTheme.typography.bodySmall, color = DesignColors.TextSecondary)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = { next ->
                val key = activeKey ?: nextKey(sliderTag).also { activeKey = it }
                onChange(next, key)
            },
            onValueChangeFinished = { activeKey = null },
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = DesignColors.Accent,
                activeTrackColor = DesignColors.Accent,
                inactiveTrackColor = DesignColors.Outline,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = DesignColors.TextPrimary,
    )
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = DesignColors.TextSecondary,
    )
}

@Composable
private fun PropertyChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) DesignColors.Accent.copy(alpha = 0.18f) else DesignColors.SurfaceRaised,
        border = BorderStroke(1.dp, if (selected) DesignColors.Accent else DesignColors.Outline),
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) DesignColors.TextPrimary else DesignColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun WidgetVisibilitySpec.nullIfEmpty(): WidgetVisibilitySpec? =
    if (motionOutput == null && gyroModes.isNullOrEmpty() && motionActive == null && tiltEnabled == null) null else this

private fun formatGyroMode(mode: GyroMode): String = when (mode) {
    GyroMode.OFF -> "Off"
    GyroMode.TOGGLE -> "Toggle"
    GyroMode.HOLD -> "Hold"
    GyroMode.ALWAYS -> "Always on"
}

internal fun formatButtonName(button: GamepadButtonId): String = when (button) {
    GamepadButtonId.L_STICK -> "LS"
    GamepadButtonId.R_STICK -> "RS"
    GamepadButtonId.D_UP -> "D-Up"
    GamepadButtonId.D_DOWN -> "D-Down"
    GamepadButtonId.D_LEFT -> "D-Left"
    GamepadButtonId.D_RIGHT -> "D-Right"
    GamepadButtonId.GUIDE -> "Guide"
    GamepadButtonId.BACK -> "Back"
    GamepadButtonId.START -> "Start"
    else -> button.name
}

internal fun formatPcKeyLabel(key: PcKeyCode): String = when (key) {
    PcKeyCode.MEDIA_PLAY_PAUSE -> "Play/Pause"
    PcKeyCode.MEDIA_PREV -> "Prev"
    PcKeyCode.MEDIA_NEXT -> "Next"
    PcKeyCode.MEDIA_STOP -> "Stop"
    PcKeyCode.VOLUME_MUTE -> "Mute"
    PcKeyCode.VOLUME_DOWN -> "Vol -"
    PcKeyCode.VOLUME_UP -> "Vol +"
    PcKeyCode.ARROW_UP -> "Up"
    PcKeyCode.ARROW_DOWN -> "Down"
    PcKeyCode.ARROW_LEFT -> "Left"
    PcKeyCode.ARROW_RIGHT -> "Right"
    PcKeyCode.PAGE_UP -> "PgUp"
    PcKeyCode.PAGE_DOWN -> "PgDn"
    else -> key.name.removePrefix("DIGIT_").replace('_', ' ')
        .lowercase().replaceFirstChar { it.uppercase() }
}

private fun formatDec2(value: Float): String = "%.2f".format(value)
