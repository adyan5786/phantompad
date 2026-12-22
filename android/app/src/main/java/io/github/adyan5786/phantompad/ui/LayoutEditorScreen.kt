package io.github.adyan5786.phantompad.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.input.RectZone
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
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val snackbarHostState = remember { SnackbarHostState() }
    var overflowExpanded by remember { mutableStateOf(false) }

    BackHandler {
        viewModel.requestExit()
    }

    DisposableEffect(activity, view) {
        val window = activity?.window
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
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

    val deviceAspect = remember(configuration.screenWidthDp, configuration.screenHeightDp) {
        val w = max(configuration.screenWidthDp, configuration.screenHeightDp).toFloat()
        val h = min(configuration.screenWidthDp, configuration.screenHeightDp).toFloat().coerceAtLeast(1f)
        (w / h).coerceIn(1.33f, 2.4f)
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
}

@Composable
private fun EditorTopBar(
    viewModel: LayoutEditorViewModel,
    overflowExpanded: Boolean,
    onOverflowExpandedChange: (Boolean) -> Unit,
) {
    val hasSelection = viewModel.selectedWidgetId != null
    val chipShape = RoundedCornerShape(8.dp)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .background(DesignColors.Surface)
            .windowInsetsPadding(WindowInsets.displayCutout)
            .height(48.dp)
            .padding(horizontal = 4.dp),
    ) {
        // Left zone: Back + truncated layout name (dirty dot) | Undo, Redo
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f, fill = false),
        ) {
            EditorIconButton(
                contentDescription = "Back",
                enabled = true,
                tint = DesignColors.TextPrimary,
                onClick = { viewModel.requestExit() },
            ) { tint ->
                BackArrowLineIcon(tint = tint)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .widthIn(max = 156.dp)
                    .padding(end = 6.dp),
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
            ) { tint ->
                UndoLineIcon(tint = tint)
            }
            EditorIconButton(
                contentDescription = "Redo",
                enabled = viewModel.canRedo,
                tint = if (viewModel.canRedo) DesignColors.TextPrimary else DesignColors.TextMuted.copy(alpha = 0.45f),
                onClick = { viewModel.redo() },
            ) { tint ->
                RedoLineIcon(tint = tint)
            }
        }

        // Center zone: Grid chip, Add chip | Duplicate, Delete
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val gridOn = viewModel.showGrid
            Surface(
                onClick = { viewModel.toggleGrid() },
                shape = chipShape,
                color = if (gridOn) DesignColors.Accent.copy(alpha = 0.16f) else DesignColors.SurfaceRaised,
                border = BorderStroke(1.dp, if (gridOn) DesignColors.Accent else DesignColors.Outline),
                modifier = Modifier
                    .height(34.dp)
                    .semantics { contentDescription = if (gridOn) "Grid snap on" else "Grid snap off" },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.padding(horizontal = 10.dp),
                ) {
                    GridLineIcon(
                        tint = if (gridOn) DesignColors.TextPrimary else DesignColors.TextSecondary,
                    )
                    Text(
                        text = "Grid",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (gridOn) DesignColors.TextPrimary else DesignColors.TextSecondary,
                        maxLines = 1,
                    )
                }
            }
            Surface(
                onClick = { viewModel.openAddPalette() },
                shape = chipShape,
                color = DesignColors.SurfaceRaised,
                border = BorderStroke(1.dp, DesignColors.Outline),
                modifier = Modifier
                    .height(34.dp)
                    .semantics { contentDescription = "Add control" },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.padding(horizontal = 10.dp),
                ) {
                    PlusLineIcon(tint = DesignColors.TextPrimary)
                    Text(
                        text = "Add",
                        style = MaterialTheme.typography.labelLarge,
                        color = DesignColors.TextPrimary,
                        maxLines = 1,
                    )
                }
            }
            Spacer(modifier = Modifier.width(2.dp))
            TopBarDivider()
            EditorIconButton(
                contentDescription = "Duplicate selected control",
                enabled = hasSelection,
                tint = if (hasSelection) DesignColors.TextPrimary else DesignColors.TextMuted.copy(alpha = 0.45f),
                onClick = { viewModel.duplicateSelected() },
            ) { tint ->
                DuplicateLineIcon(tint = tint)
            }
            EditorIconButton(
                contentDescription = "Delete selected control",
                enabled = hasSelection,
                tint = if (hasSelection) DesignColors.ErrorText else DesignColors.TextMuted.copy(alpha = 0.45f),
                onClick = { viewModel.deleteSelected() },
            ) { tint ->
                DeleteLineIcon(tint = tint)
            }
        }

        // Right zone: Save primary button, More menu
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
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
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp),
            ) {
                Text("Save", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            Box {
                EditorIconButton(
                    contentDescription = "More options",
                    enabled = true,
                    tint = DesignColors.TextPrimary,
                    onClick = { onOverflowExpandedChange(true) },
                ) { tint ->
                    MoreVertLineIcon(tint = tint)
                }
                DropdownMenu(
                    expanded = overflowExpanded,
                    onDismissRequest = { onOverflowExpandedChange(false) },
                    containerColor = DesignColors.SurfaceRaised,
                ) {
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
private fun BackArrowLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val s = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            moveTo(size.width * 0.78f, size.height * 0.50f)
            lineTo(size.width * 0.22f, size.height * 0.50f)
            moveTo(size.width * 0.46f, size.height * 0.26f)
            lineTo(size.width * 0.22f, size.height * 0.50f)
            lineTo(size.width * 0.46f, size.height * 0.74f)
        }
        drawPath(p, color = tint, style = s)
    }
}

@Composable
private fun UndoLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val s = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            moveTo(size.width * 0.34f, size.height * 0.24f)
            lineTo(size.width * 0.16f, size.height * 0.42f)
            lineTo(size.width * 0.34f, size.height * 0.60f)
            moveTo(size.width * 0.18f, size.height * 0.42f)
            lineTo(size.width * 0.60f, size.height * 0.42f)
            quadraticTo(size.width * 0.84f, size.height * 0.42f, size.width * 0.84f, size.height * 0.62f)
            quadraticTo(size.width * 0.84f, size.height * 0.78f, size.width * 0.64f, size.height * 0.78f)
        }
        drawPath(p, color = tint, style = s)
    }
}

@Composable
private fun RedoLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val s = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            moveTo(size.width * 0.66f, size.height * 0.24f)
            lineTo(size.width * 0.84f, size.height * 0.42f)
            lineTo(size.width * 0.66f, size.height * 0.60f)
            moveTo(size.width * 0.82f, size.height * 0.42f)
            lineTo(size.width * 0.40f, size.height * 0.42f)
            quadraticTo(size.width * 0.16f, size.height * 0.42f, size.width * 0.16f, size.height * 0.62f)
            quadraticTo(size.width * 0.16f, size.height * 0.78f, size.width * 0.36f, size.height * 0.78f)
        }
        drawPath(p, color = tint, style = s)
    }
}

@Composable
private fun GridLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val sw = 1.6.dp.toPx()
        val inset = sw * 0.5f
        drawRect(
            color = tint,
            topLeft = Offset(inset, inset),
            size = Size(size.width - sw, size.height - sw),
            style = Stroke(width = sw),
        )
        drawLine(tint, Offset(size.width * 0.5f, inset), Offset(size.width * 0.5f, size.height - inset), strokeWidth = sw)
        drawLine(tint, Offset(inset, size.height * 0.5f), Offset(size.width - inset, size.height * 0.5f), strokeWidth = sw)
    }
}

@Composable
private fun PlusLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val sw = 2.dp.toPx()
        drawLine(tint, Offset(size.width * 0.5f, size.height * 0.18f), Offset(size.width * 0.5f, size.height * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.18f, size.height * 0.5f), Offset(size.width * 0.82f, size.height * 0.5f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

@Composable
private fun DuplicateLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val sw = 1.8.dp.toPx()
        val s = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRect(tint, Offset(size.width * 0.34f, size.height * 0.34f), Size(size.width * 0.46f, size.height * 0.46f), style = s)
        val back = Path().apply {
            moveTo(size.width * 0.66f, size.height * 0.24f)
            lineTo(size.width * 0.22f, size.height * 0.24f)
            lineTo(size.width * 0.22f, size.height * 0.68f)
        }
        drawPath(back, color = tint, style = s)
    }
}

@Composable
private fun DeleteLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val sw = 1.8.dp.toPx()
        val s = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(tint, Offset(size.width * 0.20f, size.height * 0.28f), Offset(size.width * 0.80f, size.height * 0.28f), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.40f, size.height * 0.18f), Offset(size.width * 0.60f, size.height * 0.18f), strokeWidth = sw, cap = StrokeCap.Round)
        val body = Path().apply {
            moveTo(size.width * 0.28f, size.height * 0.28f)
            lineTo(size.width * 0.32f, size.height * 0.82f)
            lineTo(size.width * 0.68f, size.height * 0.82f)
            lineTo(size.width * 0.72f, size.height * 0.28f)
        }
        drawPath(body, color = tint, style = s)
    }
}

@Composable
private fun MoreVertLineIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val r = 1.8.dp.toPx()
        val cx = size.width * 0.5f
        drawCircle(tint, r, Offset(cx, size.height * 0.25f))
        drawCircle(tint, r, Offset(cx, size.height * 0.50f))
        drawCircle(tint, r, Offset(cx, size.height * 0.75f))
    }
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

    val safeBounds = remember(canvasWidth, canvasHeight) {
        RectZone(0f, 0f, canvasWidth, canvasHeight)
    }
    val doc = viewModel.document
    val selectedId = viewModel.selectedWidgetId
    val showGrid = viewModel.showGrid

    val widgetLayout = remember(doc, safeBounds) {
        buildEditorWidgetLayout(
            doc = doc,
            safeBounds = safeBounds,
        )
    }
    val processor = remember(widgetLayout) {
        MultiTouchProcessor(widgets = widgetLayout.widgets)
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
            .pointerInput(viewModel, safeBounds, overlayResources.handleTouchRadiusPx, tapSlopPx) {
                if (safeBounds.width <= 0f || safeBounds.height <= 0f) return@pointerInput
                awaitPointerEventScope {
                    var activePointerId: Long? = null
                    var startX = 0f
                    var startY = 0f
                    var isResizing = false
                    var isMoving = false
                    var dragged = false

                    fun resetDrag() {
                        activePointerId = null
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
                                    isResizing = false
                                    isMoving = false

                                    val currentDoc = viewModel.document
                                    val selected = currentDoc.widgets.firstOrNull { it.id == viewModel.selectedWidgetId }
                                    val handle = selected?.let { sel ->
                                        val rect = LayoutTransform.normalizedRectToPixels(sel.x, sel.y, sel.w, sel.h, safeBounds)
                                        hitTestResizeHandle(startX, startY, rect, overlayResources.handleTouchRadiusPx)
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
                                        if (dragged && (isResizing || isMoving)) {
                                            val dxNorm = dx / safeBounds.width
                                            val dyNorm = dy / safeBounds.height
                                            if (isResizing) {
                                                viewModel.resizeActiveWidget(dxNorm, dyNorm)
                                            } else {
                                                viewModel.moveActiveWidget(dxNorm, dyNorm)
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
            },
    ) {
        if (widgetLayout.visuals.isNotEmpty()) {
            drawControllerWidgets(widgetLayout, processor, drawResources, showHitboxes = false)
        }
        drawEditorOverlays(
            doc = doc,
            selectedWidgetId = selectedId,
            safeBounds = safeBounds,
            showGrid = showGrid,
            gridStep = EDITOR_GRID_STEP,
            resources = overlayResources,
        )
    }
}
