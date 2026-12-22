package io.github.adyan5786.phantompad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutValidator

@Composable
fun LayoutsTab(
    selectedLayoutId: String,
    onLayoutSelected: (String) -> Unit,
    enabled: Boolean,
    presets: List<LayoutDocument> = BuiltinLayouts.ALL,
    userLayouts: List<LayoutDocument> = emptyList(),
    onImportRequested: () -> Unit = {},
    onExportRequested: (LayoutDocument) -> Unit = {},
    onEditUserLayout: (LayoutDocument) -> Unit = {},
    onDuplicatePresetToEdit: (LayoutDocument) -> Unit = {},
    onRenameUserLayout: (String, String) -> Unit = { _, _ -> },
    onDeleteUserLayout: (String) -> Unit = {},
    layoutStatusMessage: String? = null,
    layoutErrorMessage: String? = null,
    modifier: Modifier = Modifier,
) {
    var renamingLayout by remember { mutableStateOf<LayoutDocument?>(null) }
    var renameText by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf<String?>(null) }
    var deletingLayout by remember { mutableStateOf<LayoutDocument?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Layouts",
                style = MaterialTheme.typography.headlineMedium,
                color = DesignColors.TextPrimary,
            )
            OutlinedButton(
                onClick = onImportRequested,
                enabled = enabled,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, DesignColors.Outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
            ) {
                Text("Import")
            }
        }
        Text(
            text = "Import or export .phantomlayout JSON files. Built-in presets are read-only.",
            style = MaterialTheme.typography.bodyMedium,
            color = DesignColors.TextSecondary,
        )
        if (layoutErrorMessage != null) {
            StatusBanner(tone = BannerTone.ERROR, tag = "Error", message = layoutErrorMessage)
        } else if (layoutStatusMessage != null) {
            StatusBanner(tone = BannerTone.SUCCESS, tag = "Saved", message = layoutStatusMessage)
        }
        if (userLayouts.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "My layouts",
                style = MaterialTheme.typography.titleMedium,
                color = DesignColors.TextPrimary,
            )
            for (layout in userLayouts) {
                LayoutOptionCard(
                    title = layout.name,
                    description = layout.description.ifBlank { "Custom layout" },
                    readOnly = false,
                    selected = selectedLayoutId == layout.id,
                    enabled = enabled,
                    onClick = { onLayoutSelected(layout.id) },
                    onEdit = { onEditUserLayout(layout) },
                    onExport = { onExportRequested(layout) },
                    onRename = {
                        renamingLayout = layout
                        renameText = layout.name
                        renameError = null
                    },
                    onDelete = { deletingLayout = layout },
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Built-in presets",
            style = MaterialTheme.typography.titleMedium,
            color = DesignColors.TextPrimary,
        )
        for (preset in presets) {
            LayoutOptionCard(
                title = preset.name,
                description = preset.description,
                readOnly = BuiltinLayouts.isPreset(preset.id),
                selected = selectedLayoutId == preset.id,
                enabled = enabled,
                onClick = { onLayoutSelected(preset.id) },
                onDuplicateToEdit = { onDuplicatePresetToEdit(preset) },
                onExport = { onExportRequested(preset) },
                onRename = null,
                onDelete = null,
            )
        }
    }

    val target = renamingLayout
    if (target != null) {
        AlertDialog(
            onDismissRequest = { renamingLayout = null },
            containerColor = DesignColors.Surface,
            titleContentColor = DesignColors.TextPrimary,
            textContentColor = DesignColors.TextSecondary,
            title = { Text("Rename layout") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = {
                            renameText = it
                            renameError = null
                        },
                        label = { Text("Layout name") },
                        singleLine = true,
                        isError = renameError != null,
                        supportingText = renameError?.let { msg ->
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
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = renameText.trim()
                        val error = validateRenameInput(target, trimmed, presets, userLayouts)
                        if (error != null) {
                            renameError = error
                        } else {
                            renamingLayout = null
                            renameError = null
                            onRenameUserLayout(target.id, trimmed)
                        }
                    },
                ) {
                    Text("Save", color = DesignColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingLayout = null }) {
                    Text("Cancel", color = DesignColors.TextSecondary)
                }
            },
        )
    }

    val deleteTarget = deletingLayout
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { deletingLayout = null },
            containerColor = DesignColors.Surface,
            titleContentColor = DesignColors.TextPrimary,
            textContentColor = DesignColors.TextSecondary,
            title = { Text("Delete layout?") },
            text = { Text("Delete \"${deleteTarget.name}\"? This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletingLayout = null
                        onDeleteUserLayout(deleteTarget.id)
                    },
                ) {
                    Text("Delete", color = DesignColors.ErrorText)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingLayout = null }) {
                    Text("Cancel", color = DesignColors.TextSecondary)
                }
            },
        )
    }
}

private fun validateRenameInput(
    target: LayoutDocument,
    trimmed: String,
    presets: List<LayoutDocument>,
    userLayouts: List<LayoutDocument>,
): String? {
    if (trimmed.isEmpty()) {
        return "Layout name cannot be blank."
    }
    if (trimmed.length > LayoutValidator.MAX_NAME_LENGTH) {
        return "Layout name must be at most ${LayoutValidator.MAX_NAME_LENGTH} characters."
    }
    val candidateLower = trimmed.lowercase()
    val conflict = (presets + userLayouts).any {
        it.id != target.id && it.name.trim().lowercase() == candidateLower
    }
    if (conflict) {
        return "A layout named \"$trimmed\" already exists."
    }
    val validation = LayoutValidator.validate(target.copy(name = trimmed))
    return validation.errors.firstOrNull()
}

@Composable
private fun LayoutOptionCard(
    title: String,
    description: String,
    readOnly: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDuplicateToEdit: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    Surface(
        color = if (selected) DesignColors.SurfaceRaised else DesignColors.Surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) DesignColors.Accent else DesignColors.Outline,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = DesignColors.TextPrimary,
                        )
                        if (readOnly) {
                            Surface(
                                color = DesignColors.SurfaceRaised,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, DesignColors.Outline),
                            ) {
                                Text(
                                    text = "Read-only",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = DesignColors.TextSecondary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = DesignColors.TextSecondary,
                    )
                }
                if (selected) {
                    Surface(
                        color = DesignColors.Accent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.padding(start = 12.dp),
                    ) {
                        Text(
                            text = "Active",
                            style = MaterialTheme.typography.labelMedium,
                            color = DesignColors.OnAccent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            if (onEdit != null || onDuplicateToEdit != null || onExport != null || onRename != null || onDelete != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onEdit != null) {
                        TextButton(
                            onClick = onEdit,
                            enabled = enabled,
                        ) {
                            Text("Edit", color = DesignColors.Accent)
                        }
                    }
                    if (onDuplicateToEdit != null) {
                        TextButton(
                            onClick = onDuplicateToEdit,
                            enabled = enabled,
                        ) {
                            Text("Duplicate to edit", color = DesignColors.Accent)
                        }
                    }
                    if (onExport != null) {
                        TextButton(
                            onClick = onExport,
                            enabled = enabled,
                        ) {
                            Text("Export", color = DesignColors.TextPrimary)
                        }
                    }
                    if (onRename != null) {
                        TextButton(
                            onClick = onRename,
                            enabled = enabled,
                        ) {
                            Text("Rename", color = DesignColors.TextPrimary)
                        }
                    }
                    if (onDelete != null) {
                        TextButton(
                            onClick = onDelete,
                            enabled = enabled,
                        ) {
                            Text("Delete", color = DesignColors.ErrorText)
                        }
                    }
                }
            }
        }
    }
}
