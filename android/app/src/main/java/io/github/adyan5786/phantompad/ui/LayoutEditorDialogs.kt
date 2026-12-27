package io.github.adyan5786.phantompad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.layout.LayoutValidator

private enum class AddPaletteStep {
    ROOT,
    BUTTONS,
    TRIGGERS,
    STICKS,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddWidgetPaletteDialog(
    usedButtonChoices: Set<ButtonPaletteChoice>,
    usedTriggerTargets: Set<TriggerTarget>,
    availableStickTargets: List<StickTarget>,
    stickDisabledReason: String,
    onAddButton: (ButtonPaletteChoice) -> Unit,
    onAddTrigger: (TriggerTarget) -> Unit,
    onAddDpad: () -> Unit,
    onAddStick: (StickTarget) -> Unit,
    onAddTouchpad: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    var step by remember { mutableStateOf(AddPaletteStep.ROOT) }
    val canAddStick = availableStickTargets.isNotEmpty()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = DesignColors.Surface,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, DesignColors.Outline),
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .widthIn(max = 520.dp)
                .padding(vertical = 8.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = when (step) {
                            AddPaletteStep.ROOT -> "Add control"
                            AddPaletteStep.BUTTONS -> "Add button"
                            AddPaletteStep.TRIGGERS -> "Add trigger"
                            AddPaletteStep.STICKS -> "Add stick"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = DesignColors.TextPrimary,
                    )
                    if (step != AddPaletteStep.ROOT) {
                        TextButton(
                            onClick = { step = AddPaletteStep.ROOT },
                            modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                        ) {
                            Text("Back", color = DesignColors.TextSecondary)
                        }
                    }
                }

                when (step) {
                    AddPaletteStep.ROOT -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PaletteCard(
                                    title = "Button",
                                    subtitle = "ABXY, bumpers, system",
                                    enabled = true,
                                    onClick = { step = AddPaletteStep.BUTTONS },
                                    modifier = Modifier.weight(1f),
                                )
                                PaletteCard(
                                    title = "Trigger",
                                    subtitle = "LT or RT control",
                                    enabled = true,
                                    onClick = { step = AddPaletteStep.TRIGGERS },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PaletteCard(
                                    title = "D-pad",
                                    subtitle = "8-way directional pad",
                                    enabled = true,
                                    onClick = onAddDpad,
                                    modifier = Modifier.weight(1f),
                                )
                                val stickSubtitle = when {
                                    !canAddStick -> stickDisabledReason
                                    availableStickTargets.size == 1 -> {
                                        val name = if (availableStickTargets.first() == StickTarget.LEFT) "Left" else "Right"
                                        "Adds $name stick"
                                    }
                                    else -> "Left or right stick"
                                }
                                PaletteCard(
                                    title = "Stick",
                                    subtitle = stickSubtitle,
                                    enabled = canAddStick,
                                    onClick = {
                                        if (availableStickTargets.size == 1) {
                                            onAddStick(availableStickTargets.first())
                                        } else if (availableStickTargets.size > 1) {
                                            step = AddPaletteStep.STICKS
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PaletteCard(
                                    title = "Touchpad",
                                    subtitle = "PC mouse pad & scroll",
                                    enabled = true,
                                    onClick = onAddTouchpad,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }

                    AddPaletteStep.BUTTONS -> {
                        val ordered = remember(usedButtonChoices) {
                            val unused = ButtonPaletteChoice.entries.filter { it !in usedButtonChoices }
                            val used = ButtonPaletteChoice.entries.filter { it in usedButtonChoices }
                            unused + used
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (choice in ordered) {
                                val alreadyPlaced = choice in usedButtonChoices
                                ChoiceChipCard(
                                    label = choice.displayLabel,
                                    muted = alreadyPlaced,
                                    onClick = { onAddButton(choice) },
                                )
                            }
                        }
                    }

                    AddPaletteStep.TRIGGERS -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val ltPlaced = TriggerTarget.LEFT in usedTriggerTargets
                            val rtPlaced = TriggerTarget.RIGHT in usedTriggerTargets
                            PaletteCard(
                                title = "LT",
                                subtitle = if (ltPlaced) "Left trigger (placed)" else "Left trigger",
                                enabled = true,
                                muted = ltPlaced,
                                onClick = { onAddTrigger(TriggerTarget.LEFT) },
                                modifier = Modifier.weight(1f),
                            )
                            PaletteCard(
                                title = "RT",
                                subtitle = if (rtPlaced) "Right trigger (placed)" else "Right trigger",
                                enabled = true,
                                muted = rtPlaced,
                                onClick = { onAddTrigger(TriggerTarget.RIGHT) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    AddPaletteStep.STICKS -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val canLeft = StickTarget.LEFT in availableStickTargets
                            val canRight = StickTarget.RIGHT in availableStickTargets
                            PaletteCard(
                                title = "Left stick",
                                subtitle = if (canLeft) "Movement thumbstick" else "Already placed",
                                enabled = canLeft,
                                onClick = { onAddStick(StickTarget.LEFT) },
                                modifier = Modifier.weight(1f),
                            )
                            PaletteCard(
                                title = "Right stick",
                                subtitle = if (canRight) "Camera thumbstick" else "Already placed",
                                enabled = canRight,
                                onClick = { onAddStick(StickTarget.RIGHT) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                    ) {
                        Text("Cancel", color = DesignColors.TextSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun PaletteCard(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    muted: Boolean = false,
) {
    Surface(
        color = when {
            !enabled -> DesignColors.Bg
            muted -> DesignColors.Surface
            else -> DesignColors.SurfaceRaised
        },
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (enabled && !muted) DesignColors.Outline else DesignColors.Outline.copy(alpha = 0.6f)),
        modifier = modifier
            .heightIn(min = 68.dp)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = when {
                    !enabled -> DesignColors.TextMuted
                    muted -> DesignColors.TextSecondary
                    else -> DesignColors.TextPrimary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (enabled) DesignColors.TextSecondary else DesignColors.TextMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ChoiceChipCard(
    label: String,
    muted: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        color = if (muted) DesignColors.Surface else DesignColors.SurfaceRaised,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (muted) DesignColors.Outline.copy(alpha = 0.6f) else DesignColors.Outline,
        ),
        modifier = Modifier
            .defaultMinSize(minWidth = 56.dp, minHeight = 44.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (muted) DesignColors.TextMuted else DesignColors.TextPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun DirtyExitDialog(
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = DesignColors.Surface,
        titleContentColor = DesignColors.TextPrimary,
        textContentColor = DesignColors.TextSecondary,
        title = { Text("Unsaved changes") },
        text = { Text("Save your layout changes before leaving?") },
        confirmButton = {
            TextButton(onClick = onSave) {
                Text("Save", color = DesignColors.Accent)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onDiscard) {
                    Text("Discard", color = DesignColors.ErrorText)
                }
                TextButton(onClick = onCancel) {
                    Text("Cancel", color = DesignColors.TextSecondary)
                }
            }
        },
    )
}

@Composable
fun DiscardConfirmDialog(
    onDiscard: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = DesignColors.Surface,
        titleContentColor = DesignColors.TextPrimary,
        textContentColor = DesignColors.TextSecondary,
        title = { Text("Discard changes?") },
        text = { Text("Revert to the last saved version of this layout?") },
        confirmButton = {
            TextButton(onClick = onDiscard) {
                Text("Discard", color = DesignColors.ErrorText)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("Cancel", color = DesignColors.TextSecondary)
            }
        },
    )
}

@Composable
fun RecoverDraftDialog(
    layoutName: String,
    onRecover: () -> Unit,
    onDiscard: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDiscard,
        containerColor = DesignColors.Surface,
        titleContentColor = DesignColors.TextPrimary,
        textContentColor = DesignColors.TextSecondary,
        title = { Text("Unsaved draft found") },
        text = { Text("Recover unsaved changes for \"$layoutName\"?") },
        confirmButton = {
            TextButton(onClick = onRecover) {
                Text("Recover", color = DesignColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDiscard) {
                Text("Discard", color = DesignColors.ErrorText)
            }
        },
    )
}

@Composable
fun LayoutDetailsDialog(
    initialName: String,
    initialDescription: String,
    errorMessage: String?,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var description by remember(initialDescription) { mutableStateOf(initialDescription) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DesignColors.Surface,
        titleContentColor = DesignColors.TextPrimary,
        textContentColor = DesignColors.TextSecondary,
        title = { Text("Layout details") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Layout name") },
                    singleLine = true,
                    isError = errorMessage != null,
                    supportingText = errorMessage?.let { msg ->
                        { Text(msg, color = DesignColors.ErrorText) }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = DesignColors.Accent,
                        unfocusedBorderColor = DesignColors.Outline,
                        focusedTextColor = DesignColors.TextPrimary,
                        unfocusedTextColor = DesignColors.TextPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = {
                        if (it.length <= LayoutValidator.MAX_DESCRIPTION_LENGTH) {
                            description = it
                        }
                    },
                    label = { Text("Description") },
                    maxLines = 2,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = DesignColors.Accent,
                        unfocusedBorderColor = DesignColors.Outline,
                        focusedTextColor = DesignColors.TextPrimary,
                        unfocusedTextColor = DesignColors.TextPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, description) }) {
                Text("Apply", color = DesignColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = DesignColors.TextSecondary)
            }
        },
    )
}
