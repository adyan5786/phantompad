package io.github.adyan5786.phantompad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.FileLayoutStore
import io.github.adyan5786.phantompad.core.layout.LayoutCreationHelper
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutValidator

internal fun starterTemplatesForNewLayout(presets: List<LayoutDocument>): List<LayoutDocument> = presets

@Composable
fun LayoutsTab(
    selectedLayoutId: String,
    onLayoutSelected: (String) -> Unit,
    enabled: Boolean,
    presets: List<LayoutDocument> = BuiltinLayouts.ALL,
    userLayouts: List<LayoutDocument> = emptyList(),
    lastUsedHostsByLayoutId: Map<String, List<String>> = emptyMap(),
    onImportRequested: () -> Unit = {},
    onExportRequested: (LayoutDocument) -> Unit = {},
    onCreateNewLayout: (template: LayoutDocument?, requestedName: String?) -> Unit = { _, _ -> },
    onEditUserLayout: (LayoutDocument) -> Unit = {},
    onDuplicateLayout: (LayoutDocument) -> Unit = {},
    onDuplicatePresetToEdit: (LayoutDocument) -> Unit = {},
    onRenameUserLayout: (String, String) -> Unit = { _, _ -> },
    onDeleteUserLayout: (String) -> Unit = {},
    layoutStatusMessage: String? = null,
    layoutErrorMessage: String? = null,
    modifier: Modifier = Modifier,
) {
    var showNewDialog by rememberSaveable { mutableStateOf(false) }
    var renamingLayoutId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameText by rememberSaveable { mutableStateOf("") }
    var renameError by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingLayout by remember { mutableStateOf<LayoutDocument?>(null) }
    val renamingLayout = remember(renamingLayoutId, userLayouts) {
        renamingLayoutId?.let { id -> userLayouts.firstOrNull { it.id == id } }
    }

    val starterTemplates = remember(presets) {
        starterTemplatesForNewLayout(presets)
    }

    Column(
        modifier = modifier.fillMaxSize(),
    ) {
        TabTopHeader(
            title = "Layouts",
            action = {
                OutlinedButton(
                    onClick = onImportRequested,
                    enabled = enabled,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, DesignColors.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                    modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                ) {
                    Text("Import")
                }
            },
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        Text(
            text = "Tap a layout to select it. Import or export .phantomlayout files; built-in presets are read-only.",
            style = MaterialTheme.typography.bodyMedium,
            color = DesignColors.TextSecondary,
        )
        if (layoutErrorMessage != null) {
            StatusBanner(tone = BannerTone.ERROR, tag = "Error", message = layoutErrorMessage)
        } else if (layoutStatusMessage != null) {
            StatusBanner(tone = BannerTone.SUCCESS, tag = "Saved", message = layoutStatusMessage)
        }

        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "My layouts",
                    style = MaterialTheme.typography.titleMedium,
                    color = DesignColors.TextPrimary,
                )
                Text(
                    text = "${userLayouts.size} / ${FileLayoutStore.MAX_USER_LAYOUTS}",
                    style = MaterialTheme.typography.labelMedium,
                    color = DesignColors.TextMuted,
                )
            }
            OutlinedButton(
                onClick = { showNewDialog = true },
                enabled = enabled,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, DesignColors.Outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text("New")
            }
        }
        if (userLayouts.isEmpty()) {
            Text(
                text = "No custom layouts yet. Create a blank layout, start from a template, or duplicate a preset.",
                style = MaterialTheme.typography.bodyMedium,
                color = DesignColors.TextMuted,
            )
        } else {
            for (layout in userLayouts) {
                LayoutOptionCard(
                    title = layout.name,
                    description = layout.description.ifBlank { "Custom layout" },
                    lastUsedLine = formatLastUsedOnHosts(lastUsedHostsByLayoutId[layout.id].orEmpty()),
                    readOnly = false,
                    selected = selectedLayoutId == layout.id,
                    enabled = enabled,
                    onSelect = { onLayoutSelected(layout.id) },
                    onEdit = { onEditUserLayout(layout) },
                    onDuplicate = { onDuplicateLayout(layout) },
                    onExport = { onExportRequested(layout) },
                    onRename = {
                        renamingLayoutId = layout.id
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
                lastUsedLine = formatLastUsedOnHosts(lastUsedHostsByLayoutId[preset.id].orEmpty()),
                readOnly = BuiltinLayouts.isPreset(preset.id),
                selected = selectedLayoutId == preset.id,
                enabled = enabled,
                onSelect = { onLayoutSelected(preset.id) },
                onDuplicateToEdit = { onDuplicatePresetToEdit(preset) },
                onExport = { onExportRequested(preset) },
            )
        }
        }
    }

    if (showNewDialog) {
        NewLayoutDialog(
            templates = starterTemplates,
            presets = presets,
            userLayouts = userLayouts,
            onDismiss = { showNewDialog = false },
            onCreate = { template, requestedName ->
                showNewDialog = false
                onCreateNewLayout(template, requestedName)
            },
        )
    }

    val target = renamingLayout
    if (target != null) {
        AlertDialog(
            onDismissRequest = { renamingLayoutId = null },
            containerColor = DesignColors.Surface,
            titleContentColor = DesignColors.TextPrimary,
            textContentColor = DesignColors.TextSecondary,
            title = { Text("Rename layout") },
            text = {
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
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val error = validateRenameInput(target, renameText, presets, userLayouts)
                        if (error != null) {
                            renameError = error
                        } else {
                            val trimmed = renameText.trim()
                            renamingLayoutId = null
                            renameError = null
                            onRenameUserLayout(target.id, trimmed)
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Save", color = DesignColors.Accent)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { renamingLayoutId = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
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
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Delete", color = DesignColors.ErrorText)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deletingLayout = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Cancel", color = DesignColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun NewLayoutDialog(
    templates: List<LayoutDocument>,
    presets: List<LayoutDocument>,
    userLayouts: List<LayoutDocument>,
    onDismiss: () -> Unit,
    onCreate: (template: LayoutDocument?, requestedName: String?) -> Unit,
) {
    var selectedTemplateId by rememberSaveable { mutableStateOf<String?>(null) }
    var nameInput by rememberSaveable { mutableStateOf("") }
    var nameError by rememberSaveable { mutableStateOf<String?>(null) }

    val existingNamesLower = remember(presets, userLayouts) {
        (presets + userLayouts).mapTo(HashSet()) { it.name.trim().lowercase() }
    }
    val selectedTemplate = templates.firstOrNull { it.id == selectedTemplateId }
    val defaultName = remember(selectedTemplate, existingNamesLower) {
        LayoutCreationHelper.nextUniqueName(
            selectedTemplate?.name ?: LayoutCreationHelper.DEFAULT_BLANK_NAME,
            existingNamesLower,
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DesignColors.Surface,
        titleContentColor = DesignColors.TextPrimary,
        textContentColor = DesignColors.TextSecondary,
        title = { Text("New layout") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it
                        nameError = null
                    },
                    label = { Text("Name (optional)") },
                    placeholder = { Text(defaultName) },
                    singleLine = true,
                    isError = nameError != null,
                    supportingText = nameError?.let { msg ->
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
                Text(
                    text = "Start from",
                    style = MaterialTheme.typography.labelLarge,
                    color = DesignColors.TextPrimary,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    TemplateOptionRow(
                        title = "Blank layout",
                        subtitle = "Empty canvas",
                        selected = selectedTemplateId == null,
                        onClick = {
                            selectedTemplateId = null
                            nameError = null
                        },
                    )
                    for (template in templates) {
                        TemplateOptionRow(
                            title = template.name,
                            subtitle = template.description,
                            selected = selectedTemplateId == template.id,
                            onClick = {
                                selectedTemplateId = template.id
                                nameError = null
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = nameInput.trim()
                    if (trimmed.isNotEmpty()) {
                        val err = LayoutCreationHelper.validateCustomName(nameInput, existingNamesLower)
                        if (err != null) {
                            nameError = err
                            return@TextButton
                        }
                    }
                    onCreate(selectedTemplate, trimmed.ifEmpty { null })
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text("Create", color = DesignColors.Accent)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text("Cancel", color = DesignColors.TextSecondary)
            }
        },
    )
}

@Composable
private fun TemplateOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(
                selectedColor = DesignColors.Accent,
                unselectedColor = DesignColors.TextSecondary,
            ),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = DesignColors.TextPrimary,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = DesignColors.TextSecondary,
                )
            }
        }
    }
}

internal fun validateRenameInput(
    target: LayoutDocument,
    rawName: String,
    presets: List<LayoutDocument>,
    userLayouts: List<LayoutDocument>,
): String? {
    val existingNamesLower = (presets + userLayouts)
        .filter { it.id != target.id }
        .mapTo(HashSet()) { it.name.trim().lowercase() }
    val error = LayoutCreationHelper.validateCustomName(
        rawName = rawName,
        existingNamesLower = existingNamesLower,
        allowCurrentLower = target.name.trim().lowercase(),
    )
    if (error != null) return error
    val validation = LayoutValidator.validate(target.copy(name = rawName.trim()))
    return validation.errors.firstOrNull()
}

@Composable
private fun LayoutOptionCard(
    title: String,
    description: String,
    lastUsedLine: String?,
    readOnly: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDuplicate: (() -> Unit)? = null,
    onDuplicateToEdit: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        color = if (selected) DesignColors.SurfaceRaised else DesignColors.Surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) DesignColors.Accent else DesignColors.Outline,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = enabled,
                onClickLabel = if (!selected) "Select layout" else null,
                onClick = onSelect,
            ),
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
                    if (lastUsedLine != null) {
                        Text(
                            text = lastUsedLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = DesignColors.TextMuted,
                        )
                    }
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
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            val hasOverflow = onRename != null || onDelete != null
            if (onEdit != null || onDuplicate != null || onDuplicateToEdit != null || (!hasOverflow && onExport != null) || hasOverflow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onEdit != null) {
                        TextButton(
                            onClick = onEdit,
                            enabled = enabled,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("Edit", color = DesignColors.Accent)
                        }
                    }
                    if (onDuplicate != null) {
                        TextButton(
                            onClick = onDuplicate,
                            enabled = enabled,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("Duplicate", color = DesignColors.TextPrimary)
                        }
                    }
                    if (onDuplicateToEdit != null) {
                        TextButton(
                            onClick = onDuplicateToEdit,
                            enabled = enabled,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("Duplicate to edit", color = DesignColors.Accent)
                        }
                    }
                    if (!hasOverflow && onExport != null) {
                        TextButton(
                            onClick = onExport,
                            enabled = enabled,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("Export", color = DesignColors.TextPrimary)
                        }
                    }
                    if (hasOverflow) {
                        Spacer(modifier = Modifier.weight(1f))
                        Box {
                            TextButton(
                                onClick = { menuExpanded = true },
                                enabled = enabled,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text("More", color = DesignColors.TextSecondary)
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                                containerColor = DesignColors.SurfaceRaised,
                            ) {
                                if (onRename != null) {
                                    DropdownMenuItem(
                                        text = { Text("Rename", color = DesignColors.TextPrimary) },
                                        onClick = {
                                            menuExpanded = false
                                            onRename()
                                        },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    )
                                }
                                if (onExport != null) {
                                    DropdownMenuItem(
                                        text = { Text("Export", color = DesignColors.TextPrimary) },
                                        onClick = {
                                            menuExpanded = false
                                            onExport()
                                        },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    )
                                }
                                if (onDelete != null) {
                                    DropdownMenuItem(
                                        text = { Text("Delete", color = DesignColors.ErrorText) },
                                        onClick = {
                                            menuExpanded = false
                                            onDelete()
                                        },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
