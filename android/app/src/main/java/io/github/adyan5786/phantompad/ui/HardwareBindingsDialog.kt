package io.github.adyan5786.phantompad.ui

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.layout.GamepadButtonId
import io.github.adyan5786.phantompad.core.layout.HardwareKeyAllowlist
import io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.protocol.PcKeyCode

private enum class HardwareDialogStep {
    LIST,
    CAPTURE,
    ASSIGN,
}

private enum class HardwareActionKind(val label: String) {
    GAMEPAD_BUTTON("Button"),
    TRIGGER("Trigger"),
    KEY("Key"),
    MOUSE_BUTTON("Mouse button"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HardwareBindingsDialog(
    bindings: List<HardwareKeyBinding>,
    onUpsert: (HardwareKeyBinding) -> Boolean,
    onRemove: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var step by remember { mutableStateOf(HardwareDialogStep.LIST) }
    var captureError by remember { mutableStateOf<String?>(null) }
    var capturedKeyCode by remember { mutableIntStateOf(0) }
    var labelDraft by remember { mutableStateOf("") }
    var selectedAction by remember { mutableStateOf<LayoutAction>(LayoutAction.GamepadButton(GamepadButtonId.LB)) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(step) {
        if (step == HardwareDialogStep.CAPTURE) {
            captureError = null
            focusRequester.requestFocus()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = DesignColors.Surface,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, DesignColors.Outline),
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .widthIn(max = 560.dp)
                .heightIn(max = 420.dp)
                .padding(vertical = 8.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = when (step) {
                        HardwareDialogStep.LIST -> "Physical buttons"
                        HardwareDialogStep.CAPTURE -> "Add physical button"
                        HardwareDialogStep.ASSIGN -> "Assign action"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = DesignColors.TextPrimary,
                )

                HorizontalDivider(thickness = 1.dp, color = DesignColors.Outline)

                when (step) {
                    HardwareDialogStep.LIST -> {
                        Column(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (bindings.isEmpty()) {
                                Text(
                                    text = "No physical buttons bound yet. Map Volume Up/Down or gaming shoulder triggers to any controller or PC action.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DesignColors.TextSecondary,
                                )
                            } else {
                                for (binding in bindings) {
                                    Surface(
                                        color = DesignColors.SurfaceRaised,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, DesignColors.Outline),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = binding.label,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = DesignColors.TextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = "${formatHardwareAction(binding.action)} (keyCode ${binding.keyCode})",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = DesignColors.TextSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                TextButton(
                                                    onClick = {
                                                        capturedKeyCode = binding.keyCode
                                                        labelDraft = binding.label
                                                        selectedAction = binding.action
                                                        step = HardwareDialogStep.ASSIGN
                                                    },
                                                ) {
                                                    Text("Edit", color = DesignColors.TextPrimary)
                                                }
                                                TextButton(onClick = { onRemove(binding.keyCode) }) {
                                                    Text("Remove", color = DesignColors.ErrorText)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val atLimit = bindings.size >= LayoutValidator.MAX_HARDWARE_BINDINGS
                            Button(
                                onClick = { step = HardwareDialogStep.CAPTURE },
                                enabled = !atLimit,
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = DesignColors.Accent,
                                    contentColor = DesignColors.OnAccent,
                                    disabledContainerColor = DesignColors.SurfaceRaised,
                                    disabledContentColor = DesignColors.TextMuted,
                                ),
                            ) {
                                Text(if (atLimit) "Limit reached (${LayoutValidator.MAX_HARDWARE_BINDINGS})" else "Add physical button")
                            }
                            TextButton(onClick = onDismiss) {
                                Text("Done", color = DesignColors.TextSecondary)
                            }
                        }
                    }

                    HardwareDialogStep.CAPTURE -> {
                        Column(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                color = DesignColors.SurfaceRaised,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, DesignColors.Accent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .focusable()
                                    .onPreviewKeyEvent { keyEvent ->
                                        val native = keyEvent.nativeKeyEvent
                                        if (native.action == KeyEvent.ACTION_DOWN) {
                                            val code = native.keyCode
                                            if (HardwareKeyAllowlist.isAllowed(code)) {
                                                val existing = bindings.firstOrNull { it.keyCode == code }
                                                capturedKeyCode = code
                                                labelDraft = existing?.label ?: HardwareKeyAllowlist.defaultLabelFor(code)
                                                selectedAction = existing?.action ?: LayoutAction.GamepadButton(GamepadButtonId.LB)
                                                captureError = null
                                                step = HardwareDialogStep.ASSIGN
                                                true
                                            } else if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
                                                false
                                            } else {
                                                captureError = "System keys like Power, Home, and Back can't be bound."
                                                true
                                            }
                                        } else {
                                            HardwareKeyAllowlist.isAllowed(native.keyCode)
                                        }
                                    }
                                    .padding(horizontal = 16.dp, vertical = 18.dp),
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "Press a physical button on your phone...",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = DesignColors.TextPrimary,
                                    )
                                    Text(
                                        text = "Supported: Volume Up/Down, shoulder L/R triggers, media & camera keys.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = DesignColors.TextSecondary,
                                    )
                                    captureError?.let { msg ->
                                        Text(
                                            text = msg,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = DesignColors.ErrorText,
                                        )
                                    }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = { step = HardwareDialogStep.LIST }) {
                                Text("Cancel", color = DesignColors.TextSecondary)
                            }
                        }
                    }

                    HardwareDialogStep.ASSIGN -> {
                        val currentKind = when (selectedAction) {
                            is LayoutAction.GamepadButton -> HardwareActionKind.GAMEPAD_BUTTON
                            is LayoutAction.Trigger -> HardwareActionKind.TRIGGER
                            is LayoutAction.Key -> HardwareActionKind.KEY
                            is LayoutAction.MouseButton -> HardwareActionKind.MOUSE_BUTTON
                            else -> HardwareActionKind.GAMEPAD_BUTTON
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedTextField(
                                value = labelDraft,
                                onValueChange = { next ->
                                    if (next.length <= LayoutValidator.MAX_LABEL_LENGTH) labelDraft = next
                                },
                                label = { Text("Button label") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = DesignColors.Accent,
                                    unfocusedBorderColor = DesignColors.Outline,
                                    focusedTextColor = DesignColors.TextPrimary,
                                    unfocusedTextColor = DesignColors.TextPrimary,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )

                            Text("Action type", style = MaterialTheme.typography.labelMedium, color = DesignColors.TextSecondary)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                for (kind in HardwareActionKind.entries) {
                                    HwChip(
                                        label = kind.label,
                                        selected = currentKind == kind,
                                        onClick = {
                                            selectedAction = when (kind) {
                                                HardwareActionKind.GAMEPAD_BUTTON ->
                                                    (selectedAction as? LayoutAction.GamepadButton)
                                                        ?: LayoutAction.GamepadButton(GamepadButtonId.LB)
                                                HardwareActionKind.TRIGGER ->
                                                    (selectedAction as? LayoutAction.Trigger)
                                                        ?: LayoutAction.Trigger(TriggerTarget.RIGHT)
                                                HardwareActionKind.KEY ->
                                                    (selectedAction as? LayoutAction.Key)
                                                        ?: LayoutAction.Key(PcKeyCode.VOLUME_UP.name)
                                                HardwareActionKind.MOUSE_BUTTON ->
                                                    (selectedAction as? LayoutAction.MouseButton)
                                                        ?: LayoutAction.MouseButton("LEFT")
                                            }
                                        },
                                    )
                                }
                            }

                            when (val act = selectedAction) {
                                is LayoutAction.GamepadButton -> {
                                    Text("Gamepad button", style = MaterialTheme.typography.labelMedium, color = DesignColors.TextSecondary)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        for (btn in GamepadButtonId.entries) {
                                            HwChip(
                                                label = formatButtonName(btn),
                                                selected = act.button == btn,
                                                onClick = { selectedAction = LayoutAction.GamepadButton(btn) },
                                            )
                                        }
                                    }
                                }
                                is LayoutAction.Trigger -> {
                                    Text("Trigger side", style = MaterialTheme.typography.labelMedium, color = DesignColors.TextSecondary)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        HwChip(
                                            label = "Left (LT)",
                                            selected = act.target == TriggerTarget.LEFT,
                                            onClick = { selectedAction = LayoutAction.Trigger(TriggerTarget.LEFT) },
                                        )
                                        HwChip(
                                            label = "Right (RT)",
                                            selected = act.target == TriggerTarget.RIGHT,
                                            onClick = { selectedAction = LayoutAction.Trigger(TriggerTarget.RIGHT) },
                                        )
                                    }
                                }
                                is LayoutAction.Key -> {
                                    Text("PC key", style = MaterialTheme.typography.labelMedium, color = DesignColors.TextSecondary)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        for (key in CURATED_PC_KEY_OPTIONS) {
                                            HwChip(
                                                label = formatPcKeyLabel(key),
                                                selected = act.keyCode.equals(key.name, ignoreCase = true),
                                                onClick = { selectedAction = act.copy(keyCode = key.name) },
                                            )
                                        }
                                    }
                                    Text("Modifiers", style = MaterialTheme.typography.labelMedium, color = DesignColors.TextSecondary)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        for (mod in PC_MODIFIER_OPTIONS) {
                                            val active = act.modifiers.any { it.equals(mod, ignoreCase = true) }
                                            HwChip(
                                                label = mod,
                                                selected = active,
                                                onClick = {
                                                    val nextMods = if (active) {
                                                        act.modifiers.filterNot { it.equals(mod, ignoreCase = true) }
                                                    } else {
                                                        act.modifiers + mod
                                                    }
                                                    selectedAction = act.copy(modifiers = nextMods)
                                                },
                                            )
                                        }
                                    }
                                }
                                is LayoutAction.MouseButton -> {
                                    Text("Mouse button", style = MaterialTheme.typography.labelMedium, color = DesignColors.TextSecondary)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        for (btn in PC_MOUSE_BUTTON_OPTIONS) {
                                            HwChip(
                                                label = btn.lowercase().replaceFirstChar { it.uppercase() },
                                                selected = act.button.equals(btn, ignoreCase = true),
                                                onClick = { selectedAction = LayoutAction.MouseButton(btn) },
                                            )
                                        }
                                    }
                                }
                                else -> Unit
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = { step = HardwareDialogStep.LIST }) {
                                Text("Cancel", color = DesignColors.TextSecondary)
                            }
                            Button(
                                onClick = {
                                    val finalLabel = labelDraft.trim()
                                        .ifEmpty { HardwareKeyAllowlist.defaultLabelFor(capturedKeyCode) }
                                    if (onUpsert(HardwareKeyBinding(capturedKeyCode, finalLabel, selectedAction))) {
                                        step = HardwareDialogStep.LIST
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = DesignColors.Accent,
                                    contentColor = DesignColors.OnAccent,
                                ),
                            ) {
                                Text("Save")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HwChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) DesignColors.Accent.copy(alpha = 0.18f) else DesignColors.SurfaceRaised,
        border = BorderStroke(1.dp, if (selected) DesignColors.Accent else DesignColors.Outline),
        modifier = Modifier
            .defaultMinSize(minHeight = 40.dp)
            .clickable(onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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

private fun formatHardwareAction(action: LayoutAction): String = when (action) {
    is LayoutAction.GamepadButton -> "Pad ${formatButtonName(action.button)}"
    is LayoutAction.Trigger -> if (action.target == TriggerTarget.LEFT) "Trigger LT" else "Trigger RT"
    is LayoutAction.Key -> {
        val mods = if (action.modifiers.isEmpty()) "" else action.modifiers.joinToString("+") + "+"
        "Key $mods${action.keyCode}"
    }
    is LayoutAction.MouseButton -> "Mouse ${action.button.lowercase().replaceFirstChar { it.uppercase() }}"
    else -> action::class.simpleName.orEmpty()
}
