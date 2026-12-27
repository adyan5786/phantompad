package io.github.adyan5786.phantompad.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.layout.LayoutOrientation
import io.github.adyan5786.phantompad.core.layout.LayoutTransform
import io.github.adyan5786.phantompad.core.layout.WidgetType
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private const val TAP_SLOP_DP = 6f

@Composable
fun LayoutEditorScreen(
    viewModel: LayoutEditorViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val activity = context as? Activity
    val configuration = LocalConfiguration.current
    val snackbarHostState = remember { SnackbarHostState() }
    var overflowExpanded by remember { mutableStateOf(false) }

    BackHandler {
        if (viewModel.isTestMode) {
            viewModel.exitTestMode()
        } else {
            viewModel.requestExit()
        }
    }

    val isPortrait = viewModel.document.orientation == LayoutOrientation.PORTRAIT
    DisposableEffect(activity, view, isPortrait) {
        val window = activity?.window
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = if (isPortrait) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        val insetsController = window?.let { WindowCompat.getInsetsController(it, view) }
        if (window != null && insetsController != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (window != null && insetsController != null) {
                insetsController.show(WindowInsetsCompat.Type.systemBars())
                WindowCompat.setDecorFitsSystemWindows(window, true)
            }
            activity?.requestedOrientation = prevOrientation
        }
    }

    val snackbarMessage = viewModel.snackbarMessage
    LaunchedEffect(snackbarMessage) {
        if (snackbarMessage != null) {
            snackbarHostState.showSnackbar(snackbarMessage)
            viewModel.clearSnackbar()
        }
    }

    val deviceAspect = remember(configuration.screenWidthDp, configuration.screenHeightDp, isPortrait) {
        val hi = max(configuration.screenWidthDp, configuration.screenHeightDp).toFloat()
        val lo = min(configuration.screenWidthDp, configuration.screenHeightDp).toFloat().coerceAtLeast(1f)
        if (isPortrait) (lo / hi).coerceIn(0.40f, 0.75f) else (hi / lo).coerceIn(1.33f, 2.4f)
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(DesignColors.Bg),
        containerColor = DesignColors.Bg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { _ ->
        Column(modifier = Modifier.fillMaxSize()) {
            EditorTopBar(
                viewModel = viewModel,
                screenWidthDp = configuration.screenWidthDp,
                overflowExpanded = overflowExpanded,
                onOverflowExpandedChange = { overflowExpanded = it },
            )
            HorizontalDivider(thickness = 1.dp, color = DesignColors.Outline)
            BoxWithConstraints(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(DesignColors.Bg)
                    .windowInsetsPadding(WindowInsets.displayCutout),
            ) {
                val maxW = maxWidth
                val maxH = maxHeight
                val fitByHeight = maxH * deviceAspect
                val canvasW = if (fitByHeight <= maxW) fitByHeight else maxW
                val canvasH = if (fitByHeight <= maxW) maxH else maxW / deviceAspect

                EditorViewportCanvas(
                    viewModel = viewModel,
                    modifier = Modifier.size(canvasW, canvasH),
                )
            }
        }
    }

    if (viewModel.showPropertySheet && !viewModel.isTestMode) {
        LayoutEditorPropertySheet(
            viewModel = viewModel,
            onDismiss = { viewModel.closePropertySheet() },
        )
    }

    if (viewModel.showAddPalette) {
        AddWidgetPaletteDialog(
            usedButtonChoices = viewModel.usedButtonChoices,
            usedTriggerTargets = viewModel.usedTriggerTargets,
            availableStickTargets = viewModel.availableStickTargets,
            stickDisabledReason = viewModel.stickDisabledReason,
            onAddButton = { viewModel.addButton(it) },
            onAddTrigger = { viewModel.addTrigger(it) },
            onAddDpad = { viewModel.addWidget(WidgetType.DPAD) },
            onAddStick = { viewModel.addStick(it) },
            onAddTouchpad = { viewModel.addWidget(WidgetType.TOUCHPAD) },
            onDismiss = { viewModel.closeAddPalette() },
        )
    }

    if (viewModel.showDirtyExitDialog) {
        DirtyExitDialog(
            onSave = { viewModel.saveAndExit() },
            onDiscard = { viewModel.discardAndExit() },
            onCancel = { viewModel.dismissDirtyExitDialog() },
        )
    }

    if (viewModel.pendingRecoveryDraft != null) {
        RecoverDraftDialog(
            layoutName = viewModel.document.name,
            onRecover = { viewModel.acceptRecoveredDraft() },
            onDiscard = { viewModel.discardRecoveredDraft() },
        )
    }

    if (viewModel.showDiscardConfirmDialog) {
        DiscardConfirmDialog(
            onDiscard = { viewModel.discardChanges() },
            onCancel = { viewModel.cancelDiscardDialog() },
        )
    }

    if (viewModel.showDetailsDialog) {
        LayoutDetailsDialog(
            initialName = viewModel.document.name,
            initialDescription = viewModel.document.description,
            errorMessage = viewModel.detailsErrorMessage,
            onSave = { name, desc -> viewModel.updateMeta(name, desc) },
            onDismiss = { viewModel.closeDetailsDialog() },
        )
    }

    if (viewModel.showHardwareBindingsDialog && !viewModel.isTestMode) {
        HardwareBindingsDialog(
            bindings = viewModel.document.hardwareBindings,
            onUpsert = { binding -> viewModel.upsertHardwareBinding(binding) },
            onRemove = { keyCode -> viewModel.removeHardwareBinding(keyCode) },
            onDismiss = { viewModel.closeHardwareBindingsDialog() },
        )
    }
}

internal fun useTwoRowEditorTopBar(screenWidthDp: Int): Boolean = screenWidthDp < 600

@Composable
private fun EditorTopBar(
    viewModel: LayoutEditorViewModel,
    screenWidthDp: Int,
    overflowExpanded: Boolean,
    onOverflowExpandedChange: (Boolean) -> Unit,
) {
    val chipShape = RoundedCornerShape(8.dp)

    if (viewModel.isTestMode) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .background(DesignColors.Surface)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .height(48.dp)
                .padding(horizontal = 12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = viewModel.document.name,
                    color = DesignColors.TextPrimary,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 220.dp),
                )
                Surface(
                    shape = chipShape,
                    color = DesignColors.Accent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, DesignColors.Accent),
                ) {
                    Text(
                        text = "Test mode — no input sent",
                        style = MaterialTheme.typography.labelMedium,
                        color = DesignColors.TextPrimary,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
            Button(
                onClick = { viewModel.exitTestMode() },
                shape = chipShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = DesignColors.Accent,
                    contentColor = DesignColors.OnAccent,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(vertical = 7.dp)
                    .semantics { contentDescription = "Stop test and return to editing" },
            ) {
                StopLineIcon(tint = DesignColors.OnAccent)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Stop test", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
        return
    }

    val hasSelection = viewModel.selectedWidgetId != null
    val gridOn = viewModel.showGrid
    val hitboxesOn = viewModel.showHitboxes
    val twoRow = useTwoRowEditorTopBar(screenWidthDp)

    val overflowMenu: @Composable () -> Unit = {
        Box {
            EditorIconButton(
                contentDescription = "More options",
                enabled = true,
                tint = DesignColors.TextPrimary,
                onClick = { onOverflowExpandedChange(true) },
            ) { tint -> MoreVertLineIcon(tint = tint) }
            DropdownMenu(
                expanded = overflowExpanded,
                onDismissRequest = { onOverflowExpandedChange(false) },
                containerColor = DesignColors.SurfaceRaised,
            ) {
                DropdownMenuItem(
                    text = { Text("Properties & motion", color = DesignColors.TextPrimary) },
                    onClick = {
                        onOverflowExpandedChange(false)
                        viewModel.openPropertySheet()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Physical buttons", color = DesignColors.TextPrimary) },
                    onClick = {
                        onOverflowExpandedChange(false)
                        viewModel.openHardwareBindingsDialog()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Layout details", color = DesignColors.TextPrimary) },
                    onClick = {
                        onOverflowExpandedChange(false)
                        viewModel.openDetailsDialog()
                    },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            "Discard changes",
                            color = if (viewModel.isDirty) DesignColors.ErrorText else DesignColors.TextMuted,
                        )
                    },
                    enabled = viewModel.isDirty,
                    onClick = {
                        onOverflowExpandedChange(false)
                        viewModel.requestDiscard()
                    },
                )
            }
        }
    }

    if (twoRow) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DesignColors.Surface)
                .windowInsetsPadding(WindowInsets.displayCutout),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    EditorIconButton(
                        contentDescription = "Back",
                        enabled = true,
                        tint = DesignColors.TextPrimary,
                        onClick = { viewModel.requestExit() },
                    ) { tint -> BackArrowLineIcon(tint = tint) }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 4.dp),
                    ) {
                        Text(
                            text = viewModel.document.name,
                            color = DesignColors.TextPrimary,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (viewModel.isDirty) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(DesignColors.Accent, CircleShape)
                                    .semantics { contentDescription = "Unsaved changes" },
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    EditorIconButton(
                        contentDescription = "Undo",
                        enabled = viewModel.canUndo,
                        tint = if (viewModel.canUndo) DesignColors.TextPrimary else DesignColors.TextMuted.copy(alpha = 0.45f),
                        onClick = { viewModel.undo() },
                    ) { tint -> UndoLineIcon(tint = tint) }
                    EditorIconButton(
                        contentDescription = "Redo",
                        enabled = viewModel.canRedo,
                        tint = if (viewModel.canRedo) DesignColors.TextPrimary else DesignColors.TextMuted.copy(alpha = 0.45f),
                        onClick = { viewModel.redo() },
                    ) { tint -> RedoLineIcon(tint = tint) }
                    Button(
                        onClick = { viewModel.save() },
                        enabled = viewModel.isDirty,
                        shape = chipShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DesignColors.Accent,
                            contentColor = DesignColors.OnAccent,
                            disabledContainerColor = DesignColors.SurfaceRaised,
                            disabledContentColor = DesignColors.TextMuted,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .padding(vertical = 7.dp),
                    ) {
                        Text("Save", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                    overflowMenu()
                }
            }
            HorizontalDivider(thickness = 1.dp, color = DesignColors.Outline)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 2.dp),
            ) {
                EditorToggleIconButton(
                    contentDescription = if (gridOn) "Grid snap on" else "Grid snap off",
                    active = gridOn,
                    onClick = { viewModel.toggleGrid() },
                ) { tint -> GridLineIcon(tint = tint) }
                EditorToggleIconButton(
                    contentDescription = if (hitboxesOn) "Hitboxes overlay on" else "Hitboxes overlay off",
                    active = hitboxesOn,
                    onClick = { viewModel.toggleHitboxes() },
                ) { tint -> HitboxesLineIcon(tint = tint) }
                EditorIconButton(
                    contentDescription = "Add control",
                    enabled = true,
                    tint = DesignColors.TextPrimary,
                    onClick = { viewModel.openAddPalette() },
                ) { tint -> PlusLineIcon(tint = tint) }
                EditorToggleIconButton(
                    contentDescription = "Control properties and motion",
                    active = viewModel.showPropertySheet,
                    onClick = { viewModel.openPropertySheet() },
                ) { tint -> PropertiesLineIcon(tint = tint) }
                EditorIconButton(
                    contentDescription = "Duplicate selected control",
                    enabled = hasSelection,
                    tint = if (hasSelection) DesignColors.TextPrimary else DesignColors.TextMuted.copy(alpha = 0.45f),
                    onClick = { viewModel.duplicateSelected() },
                ) { tint -> DuplicateLineIcon(tint = tint) }
                EditorIconButton(
                    contentDescription = "Delete selected control",
                    enabled = hasSelection,
                    tint = if (hasSelection) DesignColors.ErrorText else DesignColors.TextMuted.copy(alpha = 0.45f),
                    onClick = { viewModel.deleteSelected() },
                ) { tint -> DeleteLineIcon(tint = tint) }
                EditorIconButton(
                    contentDescription = "Test layout",
                    enabled = true,
                    tint = DesignColors.TextPrimary,
                    onClick = { viewModel.toggleTestMode() },
                ) { tint -> PlayLineIcon(tint = tint) }
            }
        }
        return
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .background(DesignColors.Surface)
            .windowInsetsPadding(WindowInsets.displayCutout)
            .height(48.dp)
            .padding(horizontal = 2.dp),
    ) {
        // Left zone: Back + truncated name (dirty dot) | Undo, Redo
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f, fill = false),
        ) {
            EditorIconButton(
                contentDescription = "Back",
                enabled = true,
                tint = DesignColors.TextPrimary,
                onClick = { viewModel.requestExit() },
            ) { tint -> BackArrowLineIcon(tint = tint) }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .widthIn(max = 112.dp)
                    .padding(end = 4.dp),
            ) {
                Text(
                    text = viewModel.document.name,
                    color = DesignColors.TextPrimary,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (viewModel.isDirty) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(DesignColors.Accent, CircleShape)
                            .semantics { contentDescription = "Unsaved changes" },
                    )
                }
            }
            TopBarDivider()
            EditorIconButton(
                contentDescription = "Undo",
                enabled = viewModel.canUndo,
                tint = if (viewModel.canUndo) DesignColors.TextPrimary else DesignColors.TextMuted.copy(alpha = 0.45f),
                onClick = { viewModel.undo() },
            ) { tint -> UndoLineIcon(tint = tint) }
            EditorIconButton(
                contentDescription = "Redo",
                enabled = viewModel.canRedo,
                tint = if (viewModel.canRedo) DesignColors.TextPrimary else DesignColors.TextMuted.copy(alpha = 0.45f),
                onClick = { viewModel.redo() },
            ) { tint -> RedoLineIcon(tint = tint) }
        }

        // Center zone: Grid, Hitboxes, Add | Properties, Duplicate, Delete
        Row(verticalAlignment = Alignment.CenterVertically) {
            EditorToggleIconButton(
                contentDescription = if (gridOn) "Grid snap on" else "Grid snap off",
                active = gridOn,
                onClick = { viewModel.toggleGrid() },
            ) { tint -> GridLineIcon(tint = tint) }
            EditorToggleIconButton(
                contentDescription = if (hitboxesOn) "Hitboxes overlay on" else "Hitboxes overlay off",
                active = hitboxesOn,
                onClick = { viewModel.toggleHitboxes() },
            ) { tint -> HitboxesLineIcon(tint = tint) }
            EditorIconButton(
                contentDescription = "Add control",
                enabled = true,
                tint = DesignColors.TextPrimary,
                onClick = { viewModel.openAddPalette() },
            ) { tint -> PlusLineIcon(tint = tint) }
            TopBarDivider()
            EditorToggleIconButton(
                contentDescription = "Control properties and motion",
                active = viewModel.showPropertySheet,
                onClick = { viewModel.openPropertySheet() },
            ) { tint -> PropertiesLineIcon(tint = tint) }
            EditorIconButton(
                contentDescription = "Duplicate selected control",
                enabled = hasSelection,
                tint = if (hasSelection) DesignColors.TextPrimary else DesignColors.TextMuted.copy(alpha = 0.45f),
                onClick = { viewModel.duplicateSelected() },
            ) { tint -> DuplicateLineIcon(tint = tint) }
            EditorIconButton(
                contentDescription = "Delete selected control",
                enabled = hasSelection,
                tint = if (hasSelection) DesignColors.ErrorText else DesignColors.TextMuted.copy(alpha = 0.45f),
                onClick = { viewModel.deleteSelected() },
            ) { tint -> DeleteLineIcon(tint = tint) }
        }

        // Right zone: Test, Save primary button, More menu
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            EditorIconButton(
                contentDescription = "Test layout",
                enabled = true,
                tint = DesignColors.TextPrimary,
                onClick = { viewModel.toggleTestMode() },
            ) { tint -> PlayLineIcon(tint = tint) }
            Button(
                onClick = { viewModel.save() },
                enabled = viewModel.isDirty,
                shape = chipShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = DesignColors.Accent,
                    contentColor = DesignColors.OnAccent,
                    disabledContainerColor = DesignColors.SurfaceRaised,
                    disabledContentColor = DesignColors.TextMuted,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(vertical = 7.dp),
            ) {
                Text("Save", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            overflowMenu()
        }
    }
}

@Composable
private fun TopBarDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .width(1.dp)
            .height(22.dp)
            .background(DesignColors.Outline),
    )
}

@Composable
private fun EditorIconButton(
    contentDescription: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(48.dp)
            .semantics { this.contentDescription = contentDescription },
    ) {
        icon(tint)
    }
}

@Composable
private fun EditorToggleIconButton(
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (active) DesignColors.Accent.copy(alpha = 0.16f) else Color.Transparent,
            border = if (active) BorderStroke(1.dp, DesignColors.Accent) else null,
            modifier = Modifier.size(34.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                icon(if (active) DesignColors.TextPrimary else DesignColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun Spacer(modifier: Modifier) {
    androidx.compose.foundation.layout.Spacer(modifier = modifier)
}

@Composable
private fun EditorViewportCanvas(
    viewModel: LayoutEditorViewModel,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val drawResources = remember(density.density) { CanvasDrawResources(density.density) }
    val overlayResources = remember(density.density) { EditorOverlayResources(density.density) }
    val tapSlopPx = with(density) { TAP_SLOP_DP.dp.toPx() }

    var canvasWidth by remember { mutableFloatStateOf(0f) }
    var canvasHeight by remember { mutableFloatStateOf(0f) }
    var testRenderTick by remember { mutableIntStateOf(0) }

    val safeBounds = remember(canvasWidth, canvasHeight) {
        RectZone(0f, 0f, canvasWidth, canvasHeight)
    }
    val doc = viewModel.document
    val selectedId = viewModel.selectedWidgetId
    val showGrid = viewModel.showGrid
    val showHitboxes = viewModel.showHitboxes
    val isTestMode = viewModel.isTestMode

    val editWidgetLayout = remember(doc, safeBounds, isTestMode) {
        if (isTestMode) null else buildEditorWidgetLayout(doc = doc, safeBounds = safeBounds)
    }
    val testWidgetLayout = remember(doc, safeBounds, isTestMode) {
        if (isTestMode) {
            LayoutTransform.buildFromDocument(doc, safeBounds, defaultHitPadPx = 0f)
                .filterVisible(doc.motion.toMotionConfig())
        } else {
            null
        }
    }
    val editProcessor = remember(editWidgetLayout) {
        editWidgetLayout?.let { MultiTouchProcessor(widgets = it.widgets) }
    }
    val testProcessor = remember(testWidgetLayout) {
        testWidgetLayout?.let { MultiTouchProcessor(widgets = it.widgets) }
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(testProcessor, isTestMode, lifecycleOwner) {
        testProcessor?.resetAll()
        testRenderTick++
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE ||
                event == androidx.lifecycle.Lifecycle.Event.ON_STOP
            ) {
                testProcessor?.resetAll()
                testRenderTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            testProcessor?.resetAll()
        }
    }

    Canvas(
        modifier = modifier
            .background(DesignColors.ControllerBg)
            .onSizeChanged { size ->
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                if (w != canvasWidth || h != canvasHeight) {
                    canvasWidth = w
                    canvasHeight = h
                }
            }
            .pointerInput(viewModel, safeBounds, isTestMode, testProcessor, overlayResources.handleTouchRadiusPx, tapSlopPx) {
                if (safeBounds.width <= 0f || safeBounds.height <= 0f) return@pointerInput
                if (isTestMode) {
                    val proc = testProcessor ?: return@pointerInput
                    awaitPointerEventScope {
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val changes = event.changes
                                var changed = false
                                for (i in changes.indices) {
                                    val c = changes[i]
                                    val id = c.id.value
                                    if (!c.previousPressed && c.pressed) {
                                        proc.onPointerDown(id, c.position.x, c.position.y)
                                        changed = true
                                    } else if (c.isConsumed || !c.pressed) {
                                        proc.onPointerUp(id)
                                        changed = true
                                    } else {
                                        proc.onPointerMove(id, c.position.x, c.position.y)
                                        changed = true
                                    }
                                    c.consume()
                                }
                                if (changed) {
                                    testRenderTick = proc.visualStateVersion
                                }
                            }
                        } finally {
                            proc.resetAll()
                            testRenderTick = proc.visualStateVersion
                        }
                    }
                } else {
                    awaitPointerEventScope {
                        var activePointerId: Long? = null
                        var startX = 0f
                        var startY = 0f
                        var isResizingZone = false
                        var isResizing = false
                        var isMoving = false
                        var dragged = false

                        fun resetDrag() {
                            activePointerId = null
                            isResizingZone = false
                            isResizing = false
                            isMoving = false
                            dragged = false
                            viewModel.endGesture()
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val changes = event.changes
                                for (i in changes.indices) {
                                    val c = changes[i]
                                    if (!c.previousPressed && c.pressed && activePointerId == null) {
                                        activePointerId = c.id.value
                                        startX = c.position.x
                                        startY = c.position.y
                                        dragged = false
                                        isResizingZone = false
                                        isResizing = false
                                        isMoving = false

                                        val currentDoc = viewModel.document
                                        val selected = currentDoc.widgets.firstOrNull { it.id == viewModel.selectedWidgetId }

                                        val tzRect = if (selected != null && viewModel.showHitboxes && selected.type == WidgetType.STICK) {
                                            stickTouchZonePixels(selected, safeBounds)
                                        } else {
                                            null
                                        }
                                        val tzHandle = tzRect?.let { zr ->
                                            hitTestStickTouchZoneHandle(
                                                px = startX,
                                                py = startY,
                                                zoneRect = zr,
                                                touchRadiusPx = overlayResources.handleTouchRadiusPx,
                                                safeBounds = safeBounds,
                                                minEdgeWidthPx = overlayResources.minEdgeHandleWidthPx,
                                                minEdgeHeightPx = overlayResources.minEdgeHandleHeightPx,
                                                handleRadiusPx = overlayResources.touchZoneHandleHalfPx,
                                            )
                                        }

                                        if (selected != null && tzRect != null && tzHandle != null) {
                                            isResizingZone = true
                                            val startNorm = selected.stickOptions?.touchZone ?: pixelRectToNormalized(tzRect, safeBounds)
                                            viewModel.beginTouchZoneResizeGesture(selected.id, tzHandle, startNorm)
                                        } else {
                                            val handle = selected?.let { sel ->
                                                val rect = LayoutTransform.normalizedRectToPixels(sel.x, sel.y, sel.w, sel.h, safeBounds)
                                                hitTestResizeHandle(
                                                    px = startX,
                                                    py = startY,
                                                    widgetRect = rect,
                                                    touchRadiusPx = overlayResources.handleTouchRadiusPx,
                                                    safeBounds = safeBounds,
                                                    outsetPx = overlayResources.handleOutsetPx,
                                                    minEdgeWidthPx = overlayResources.minEdgeHandleWidthPx,
                                                    minEdgeHeightPx = overlayResources.minEdgeHandleHeightPx,
                                                    handleRadiusPx = overlayResources.handleRadiusPx,
                                                )
                                            }
                                            if (selected != null && handle != null) {
                                                isResizing = true
                                                viewModel.beginResizeGesture(selected.id, handle)
                                            } else {
                                                val hit = hitTestWidget(startX, startY, currentDoc, safeBounds)
                                                if (hit != null) {
                                                    isMoving = true
                                                    viewModel.beginMoveGesture(hit.id)
                                                } else {
                                                    viewModel.selectWidget(null)
                                                }
                                            }
                                        }
                                        c.consume()
                                    } else if (c.id.value == activePointerId) {
                                        if (c.isConsumed || !c.pressed) {
                                            resetDrag()
                                        } else {
                                            val dx = c.position.x - startX
                                            val dy = c.position.y - startY
                                            if (!dragged && hypot(dx, dy) > tapSlopPx) {
                                                dragged = true
                                            }
                                            if (dragged && (isResizingZone || isResizing || isMoving)) {
                                                val dxNorm = dx / safeBounds.width
                                                val dyNorm = dy / safeBounds.height
                                                when {
                                                    isResizingZone -> viewModel.resizeActiveTouchZone(dxNorm, dyNorm)
                                                    isResizing -> viewModel.resizeActiveWidget(dxNorm, dyNorm)
                                                    else -> viewModel.moveActiveWidget(dxNorm, dyNorm)
                                                }
                                            }
                                        }
                                        c.consume()
                                    }
                                }
                            }
                        } finally {
                            resetDrag()
                        }
                    }
                }
            },
    ) {
        if (isTestMode) {
            @Suppress("UNUSED_VARIABLE")
            val tick = testRenderTick
            if (testWidgetLayout != null && testProcessor != null && testWidgetLayout.visuals.isNotEmpty()) {
                drawControllerWidgets(testWidgetLayout, testProcessor, drawResources, showHitboxes = false)
            }
        } else {
            if (editWidgetLayout != null && editProcessor != null && editWidgetLayout.visuals.isNotEmpty()) {
                drawControllerWidgets(editWidgetLayout, editProcessor, drawResources, showHitboxes = showHitboxes)
            }
            drawEditorOverlays(
                doc = doc,
                selectedWidgetId = selectedId,
                safeBounds = safeBounds,
                showGrid = showGrid,
                showHitboxes = showHitboxes,
                gridStep = EDITOR_GRID_STEP,
                resources = overlayResources,
            )
        }
    }
}
