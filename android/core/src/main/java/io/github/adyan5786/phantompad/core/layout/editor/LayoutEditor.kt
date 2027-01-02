package io.github.adyan5786.phantompad.core.layout.editor

import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutOrientation
import io.github.adyan5786.phantompad.core.layout.LayoutTransform
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.layout.LayoutVariant
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.NormalizedPoint
import io.github.adyan5786.phantompad.core.layout.NormalizedRect
import io.github.adyan5786.phantompad.core.layout.WidgetType

/**
 * Pure JVM layout editor reducer.
 *
 * Every accepted mutating command is validated with [LayoutValidator.validate] before returning.
 * Rejected commands leave the caller's [EditorState] completely unchanged and never throw.
 * No-op edits (`candidate == state.document`) return [EditorResult.Accepted] with the unchanged state
 * without pushing onto [EditorState.undoStack] or clearing [EditorState.redoStack].
 */
object LayoutEditor {
    private const val MAX_BATCH_DEPTH = 16

    fun createInitialState(document: LayoutDocument): EditorState =
        EditorState(document = document, savedDocument = document)

    fun selectWidget(state: EditorState, widgetId: String?): EditorState {
        if (widgetId == null) {
            return clearSelection(state)
        }
        val exists = activeWidgets(state.document, state.activeVariant).any { it.id == widgetId }
        if (!exists) return state
        val nextIds = setOf(widgetId)
        return if (state.selectedWidgetId == widgetId && state.selectedIds == nextIds) {
            state
        } else {
            state.copy(selectedWidgetId = widgetId, selectedIds = nextIds)
        }
    }

    fun toggleSelectWidget(state: EditorState, widgetId: String): EditorState {
        val exists = activeWidgets(state.document, state.activeVariant).any { it.id == widgetId }
        if (!exists) return state
        val nextIds = if (widgetId in state.selectedIds) {
            state.selectedIds - widgetId
        } else {
            state.selectedIds + widgetId
        }
        return state.copy(
            selectedWidgetId = nextIds.lastOrNull(),
            selectedIds = nextIds,
        )
    }

    fun clearSelection(state: EditorState): EditorState =
        if (state.selectedWidgetId == null && state.selectedIds.isEmpty()) {
            state
        } else {
            state.copy(selectedWidgetId = null, selectedIds = emptySet())
        }

    fun setActiveVariant(state: EditorState, variant: EditorVariant): EditorState {
        if (state.activeVariant == variant) return state
        val widgets = activeWidgets(state.document, variant)
        val nextIds = pruneSelection(state.selectedIds, widgets)
        return state.copy(
            activeVariant = variant,
            selectedIds = nextIds,
            selectedWidgetId = nextIds.lastOrNull(),
            lastCoalesceKey = null,
        )
    }

    fun moveSelected(
        state: EditorState,
        dx: Float,
        dy: Float,
        gridStep: Float? = null,
        clampToBounds: Boolean = true,
        coalesceKey: String? = null,
    ): EditorResult = apply(
        state = state,
        command = EditorCommand.MoveWidgets(
            widgetIds = state.selectedIds,
            dx = dx,
            dy = dy,
            gridStep = gridStep,
            clampToBounds = clampToBounds,
        ),
        coalesceKey = coalesceKey,
    )

    fun deleteSelected(state: EditorState): EditorResult =
        apply(state, EditorCommand.DeleteWidgets(state.selectedIds))

    fun alignSelected(state: EditorState, alignment: AlignmentKind): EditorResult =
        apply(state, EditorCommand.AlignWidgets(state.selectedIds, alignment))

    fun distributeSelected(state: EditorState, axis: DistributionAxis): EditorResult =
        apply(state, EditorCommand.DistributeWidgets(state.selectedIds, axis))

    fun mirrorLayout(state: EditorState): EditorResult =
        apply(state, EditorCommand.MirrorLayout)

    fun setControlScale(
        state: EditorState,
        scale: Float,
        coalesceKey: String? = null,
    ): EditorResult = apply(state, EditorCommand.SetControlScale(scale), coalesceKey = coalesceKey)

    fun setMenuPosition(
        state: EditorState,
        position: NormalizedPoint?,
        coalesceKey: String? = null,
    ): EditorResult = apply(state, EditorCommand.SetMenuPosition(position), coalesceKey = coalesceKey)

    fun activeWidgets(document: LayoutDocument, variant: EditorVariant): List<LayoutWidget> =
        if (document.orientation == LayoutOrientation.AUTO && variant == EditorVariant.LANDSCAPE) {
            document.landscapeVariant?.widgets ?: emptyList()
        } else {
            document.widgets
        }

    fun markSaved(state: EditorState): EditorState =
        if (state.savedDocument == state.document && state.lastCoalesceKey == null) state
        else state.copy(savedDocument = state.document, lastCoalesceKey = null)

    fun undo(state: EditorState): EditorState {
        if (!state.canUndo) {
            return if (state.lastCoalesceKey == null) state else state.copy(lastCoalesceKey = null)
        }
        val previous = state.undoStack.last()
        val nextUndo = state.undoStack.dropLast(1)
        val nextRedo = (state.redoStack + state.document).takeLast(EditorState.MAX_UNDO_DEPTH)
        val widgets = activeWidgets(previous, state.activeVariant)
        val nextIds = pruneSelection(state.selectedIds, widgets)
        return state.copy(
            document = previous,
            selectedWidgetId = nextIds.lastOrNull(),
            selectedIds = nextIds,
            undoStack = nextUndo,
            redoStack = nextRedo,
            lastCoalesceKey = null,
        )
    }

    fun redo(state: EditorState): EditorState {
        if (!state.canRedo) {
            return if (state.lastCoalesceKey == null) state else state.copy(lastCoalesceKey = null)
        }
        val next = state.redoStack.last()
        val nextRedo = state.redoStack.dropLast(1)
        val nextUndo = (state.undoStack + state.document).takeLast(EditorState.MAX_UNDO_DEPTH)
        val widgets = activeWidgets(next, state.activeVariant)
        val nextIds = pruneSelection(state.selectedIds, widgets)
        return state.copy(
            document = next,
            selectedWidgetId = nextIds.lastOrNull(),
            selectedIds = nextIds,
            undoStack = nextUndo,
            redoStack = nextRedo,
            lastCoalesceKey = null,
        )
    }

    fun apply(
        state: EditorState,
        command: EditorCommand,
        coalesceKey: String? = null,
    ): EditorResult {
        val candidateResult = applyWithVariant(state.document, state.activeVariant, command, depth = 0)
        val candidate = when (candidateResult) {
            is DocResult.Failure -> return EditorResult.Rejected(candidateResult.reason)
            is DocResult.Success -> candidateResult.document
        }

        val validation = LayoutValidator.validate(candidate)
        if (!validation.isValid) {
            return EditorResult.Rejected(
                reason = validation.errors.first(),
                validationErrors = validation.errors,
            )
        }

        if (candidate == state.document) {
            return EditorResult.Accepted(state)
        }

        val shouldFold = coalesceKey != null &&
            coalesceKey == state.lastCoalesceKey &&
            state.undoStack.isNotEmpty() &&
            state.redoStack.isEmpty()
        val nextUndo = if (shouldFold) {
            state.undoStack
        } else {
            (state.undoStack + state.document).takeLast(EditorState.MAX_UNDO_DEPTH)
        }
        val widgets = activeWidgets(candidate, state.activeVariant)
        val nextIds = pruneSelection(state.selectedIds, widgets)

        return EditorResult.Accepted(
            state.copy(
                document = candidate,
                selectedWidgetId = nextIds.lastOrNull(),
                selectedIds = nextIds,
                undoStack = nextUndo,
                redoStack = emptyList(),
                lastCoalesceKey = coalesceKey,
            ),
        )
    }

    private fun pruneSelection(selectedIds: Set<String>, widgets: List<LayoutWidget>): Set<String> {
        if (selectedIds.isEmpty()) return emptySet()
        val existing = HashSet<String>(widgets.size)
        for (w in widgets) existing.add(w.id)
        return selectedIds.filterTo(LinkedHashSet()) { it in existing }
    }

    private fun applyWithVariant(
        doc: LayoutDocument,
        variant: EditorVariant,
        command: EditorCommand,
        depth: Int,
    ): DocResult {
        val isLandscapeVariant = doc.orientation == LayoutOrientation.AUTO &&
            variant == EditorVariant.LANDSCAPE &&
            isVariantScopedCommand(command)
        if (!isLandscapeVariant) {
            return applyToDocument(doc, command, depth)
        }
        val lv = doc.landscapeVariant ?: LayoutVariant()
        val proxy = doc.copy(widgets = lv.widgets, menuPosition = lv.menuPosition)
        return when (val res = applyToDocument(proxy, command, depth)) {
            is DocResult.Failure -> res
            is DocResult.Success -> DocResult.Success(
                doc.copy(
                    landscapeVariant = LayoutVariant(
                        widgets = res.document.widgets,
                        menuPosition = res.document.menuPosition,
                    ),
                ),
            )
        }
    }

    private fun isVariantScopedCommand(command: EditorCommand): Boolean = when (command) {
        is EditorCommand.SetMotionConfig,
        is EditorCommand.SetHardwareBindings,
        is EditorCommand.SetMeta,
        is EditorCommand.SetControlScale,
        EditorCommand.MirrorLayout,
        -> false
        is EditorCommand.Batch -> command.commands.isNotEmpty() && command.commands.all(::isVariantScopedCommand)
        else -> true
    }

    private sealed interface DocResult {
        data class Success(val document: LayoutDocument) : DocResult
        data class Failure(val reason: String) : DocResult
    }

    private fun applyToDocument(
        doc: LayoutDocument,
        command: EditorCommand,
        depth: Int,
    ): DocResult {
        return when (command) {
        is EditorCommand.AddWidget -> applyAdd(doc, command)
        is EditorCommand.DeleteWidget -> applyDelete(doc, command)
        is EditorCommand.DuplicateWidget -> applyDuplicate(doc, command)
        is EditorCommand.ReorderWidget -> applyReorder(doc, command)
        is EditorCommand.MoveWidget -> applyMove(doc, command)
        is EditorCommand.ResizeWidget -> applyResize(doc, command)
        is EditorCommand.SetProperty -> applySetProperty(doc, command)
        is EditorCommand.SetAction -> replaceWidget(doc, command.widgetId) { w ->
            if (!isActionCompatible(w.type, command.action)) {
                return DocResult.Failure(incompatibleActionReason(w.type, command.action))
            }
            w.copy(action = command.action)
        }
        is EditorCommand.SetStickOptions -> replaceTypedWidget(doc, command.widgetId, WidgetType.STICK) {
            it.copy(stickOptions = command.options)
        }
        is EditorCommand.SetTriggerOptions -> replaceTypedWidget(doc, command.widgetId, WidgetType.TRIGGER) {
            it.copy(triggerOptions = command.options)
        }
        is EditorCommand.SetButtonOptions -> replaceTypedWidget(doc, command.widgetId, WidgetType.BUTTON) {
            it.copy(buttonOptions = command.options)
        }
        is EditorCommand.SetDpadOptions -> replaceTypedWidget(doc, command.widgetId, WidgetType.DPAD) {
            it.copy(dpadOptions = command.options)
        }
        is EditorCommand.SetTouchpadOptions -> replaceTypedWidget(doc, command.widgetId, WidgetType.TOUCHPAD) {
            it.copy(touchpadOptions = command.options)
        }
        is EditorCommand.SetVisibleWhen -> replaceWidget(doc, command.widgetId) {
            it.copy(visibleWhen = command.visibleWhen)
        }
        is EditorCommand.SetMotionConfig -> DocResult.Success(doc.copy(motion = command.motion))
        is EditorCommand.SetHardwareBindings -> DocResult.Success(doc.copy(hardwareBindings = command.bindings))
        is EditorCommand.SetMeta -> {
            // Trim only ASCII space so leading/trailing control or invisible format chars still fail validation.
            val trimmedName = command.name.trim { it == ' ' }
            DocResult.Success(
                doc.copy(
                    name = trimmedName,
                    description = command.description,
                    author = command.author ?: doc.author,
                ),
            )
        }
        is EditorCommand.MoveWidgets -> applyMoveWidgets(doc, command)
        is EditorCommand.DeleteWidgets -> applyDeleteWidgets(doc, command)
        is EditorCommand.AlignWidgets -> applyAlignWidgets(doc, command, depth)
        is EditorCommand.DistributeWidgets -> applyDistributeWidgets(doc, command, depth)
        EditorCommand.MirrorLayout -> DocResult.Success(LayoutTransform.mirrorDocument(doc))
        is EditorCommand.SetControlScale -> {
            if (!command.scale.isFinite()) {
                DocResult.Failure("controlScale must be finite.")
            } else {
                DocResult.Success(doc.copy(controlScale = command.scale))
            }
        }
        is EditorCommand.SetMenuPosition -> {
            val pos = command.position
            if (pos != null && (!pos.x.isFinite() || !pos.y.isFinite())) {
                DocResult.Failure("menuPosition (x, y) must be finite.")
            } else {
                DocResult.Success(doc.copy(menuPosition = pos))
            }
        }
        is EditorCommand.Batch -> {
            if (depth >= MAX_BATCH_DEPTH) {
                DocResult.Failure("Batch nesting exceeds maximum depth of $MAX_BATCH_DEPTH.")
            } else {
                var current = doc
                for (inner in command.commands) {
                    when (val step = applyToDocument(current, inner, depth + 1)) {
                        is DocResult.Failure -> return step
                        is DocResult.Success -> current = step.document
                    }
                }
                DocResult.Success(current)
            }
        }
        }
    }

    private fun applyAdd(doc: LayoutDocument, cmd: EditorCommand.AddWidget): DocResult {
        val hasWidget = cmd.widget != null
        val hasType = cmd.type != null
        if (hasWidget == hasType) {
            return DocResult.Failure("AddWidget requires exactly one of 'widget' or 'type'.")
        }
        val toAdd = cmd.widget ?: WidgetDefaults.createDefaultWidget(
            doc = doc,
            type = cmd.type!!,
            rect = cmd.rect,
        ) ?: return DocResult.Failure("No valid default configuration available for widget type ${cmd.type}.")
        if (!isActionCompatible(toAdd.type, toAdd.action)) {
            return DocResult.Failure(incompatibleActionReason(toAdd.type, toAdd.action))
        }
        return DocResult.Success(doc.copy(widgets = doc.widgets + toAdd))
    }

    private fun applyDelete(doc: LayoutDocument, cmd: EditorCommand.DeleteWidget): DocResult {
        val idx = doc.widgets.indexOfFirst { it.id == cmd.widgetId }
        if (idx < 0) return DocResult.Failure("Unknown widgetId '${cmd.widgetId}'.")
        val updated = doc.widgets.toMutableList().apply { removeAt(idx) }
        return DocResult.Success(doc.copy(widgets = updated))
    }

    private fun applyMoveWidgets(doc: LayoutDocument, cmd: EditorCommand.MoveWidgets): DocResult {
        if (!cmd.dx.isFinite() || !cmd.dy.isFinite()) {
            return DocResult.Failure("MoveWidgets offsets must be finite.")
        }
        if (cmd.widgetIds.isEmpty()) return DocResult.Success(doc)
        val existing = doc.widgets.mapTo(HashSet()) { it.id }
        val missing = cmd.widgetIds.firstOrNull { it !in existing }
        if (missing != null) return DocResult.Failure("Unknown widgetId '$missing'.")
        val updated = doc.widgets.map { w ->
            if (w.id !in cmd.widgetIds) {
                w
            } else {
                val rawX = snapValue(w.x + cmd.dx, cmd.gridStep)
                val rawY = snapValue(w.y + cmd.dy, cmd.gridStep)
                val rect = if (cmd.clampToBounds) {
                    clampRectToCanvas(NormalizedRect(rawX, rawY, w.w, w.h))
                } else {
                    NormalizedRect(rawX, rawY, w.w, w.h)
                }
                w.withRect(rect)
            }
        }
        return DocResult.Success(doc.copy(widgets = updated))
    }

    private fun applyDeleteWidgets(doc: LayoutDocument, cmd: EditorCommand.DeleteWidgets): DocResult {
        if (cmd.widgetIds.isEmpty()) return DocResult.Success(doc)
        val existing = doc.widgets.mapTo(HashSet()) { it.id }
        val missing = cmd.widgetIds.firstOrNull { it !in existing }
        if (missing != null) return DocResult.Failure("Unknown widgetId '$missing'.")
        val updated = doc.widgets.filter { it.id !in cmd.widgetIds }
        return DocResult.Success(doc.copy(widgets = updated))
    }

    private fun applyAlignWidgets(doc: LayoutDocument, cmd: EditorCommand.AlignWidgets, depth: Int): DocResult {
        if (cmd.widgetIds.size < 2) {
            return DocResult.Failure("AlignWidgets requires at least 2 selected widgets.")
        }
        val batch = EditorGeometry.alignWidgets(doc, cmd.widgetIds.toList(), cmd.alignment)
        return applyToDocument(doc, batch, depth + 1)
    }

    private fun applyDistributeWidgets(doc: LayoutDocument, cmd: EditorCommand.DistributeWidgets, depth: Int): DocResult {
        if (cmd.widgetIds.size < 3) {
            return DocResult.Failure("DistributeWidgets requires at least 3 selected widgets.")
        }
        val batch = EditorGeometry.distributeWidgets(doc, cmd.widgetIds.toList(), cmd.axis)
        return applyToDocument(doc, batch, depth + 1)
    }

    private fun applyDuplicate(doc: LayoutDocument, cmd: EditorCommand.DuplicateWidget): DocResult {
        val src = doc.widgets.firstOrNull { it.id == cmd.sourceId }
            ?: return DocResult.Failure("Unknown source widgetId '${cmd.sourceId}'.")
        if (!cmd.dx.isFinite() || !cmd.dy.isFinite()) {
            return DocResult.Failure("DuplicateWidget offsets must be finite.")
        }
        val newId = cmd.newId ?: generateUniqueWidgetId(doc, "${src.id}_copy")
        val newRect = clampRectToCanvas(NormalizedRect(src.x + cmd.dx, src.y + cmd.dy, src.w, src.h))
        val newStickOpts = src.stickOptions?.let { opts ->
            opts.touchZone?.let { tz ->
                opts.copy(touchZone = clampRectToCanvas(NormalizedRect(tz.x + cmd.dx, tz.y + cmd.dy, tz.w, tz.h)))
            } ?: opts
        }
        if (!isActionCompatible(src.type, src.action)) {
            return DocResult.Failure(incompatibleActionReason(src.type, src.action))
        }
        val copy = src.withRect(newRect).copy(id = newId, stickOptions = newStickOpts)
        return DocResult.Success(doc.copy(widgets = doc.widgets + copy))
    }

    private fun isActionCompatible(type: WidgetType, action: LayoutAction?): Boolean = when (type) {
        WidgetType.BUTTON -> action == null ||
            action is LayoutAction.GamepadButton ||
            action is LayoutAction.Macro ||
            action is LayoutAction.MotionSwitch ||
            action is LayoutAction.TiltSwitch ||
            action is LayoutAction.Recenter ||
            action is LayoutAction.Key ||
            action is LayoutAction.MouseButton ||
            action is LayoutAction.MouseMove ||
            action.isReserved
        WidgetType.TRIGGER -> action is LayoutAction.Trigger
        WidgetType.STICK, WidgetType.DPAD, WidgetType.TOUCHPAD -> action == null
    }

    private fun incompatibleActionReason(type: WidgetType, action: LayoutAction?): String =
        if (type == WidgetType.TRIGGER && action !is LayoutAction.Trigger) {
            "TRIGGER widget requires a Trigger action."
        } else {
            "Action not allowed for $type: ${action?.let { it::class.simpleName } ?: "null"}."
        }

    private fun applyReorder(doc: LayoutDocument, cmd: EditorCommand.ReorderWidget): DocResult {
        val fromIndex = doc.widgets.indexOfFirst { it.id == cmd.widgetId }
        if (fromIndex < 0) return DocResult.Failure("Unknown widgetId '${cmd.widgetId}'.")
        if (cmd.toIndex !in doc.widgets.indices) {
            return DocResult.Failure("Target index ${cmd.toIndex} out of bounds for ${doc.widgets.size} widgets.")
        }
        if (fromIndex == cmd.toIndex) return DocResult.Success(doc)
        val updated = doc.widgets.toMutableList()
        val moved = updated.removeAt(fromIndex)
        updated.add(cmd.toIndex, moved)
        return DocResult.Success(doc.copy(widgets = updated))
    }

    private fun applyMove(doc: LayoutDocument, cmd: EditorCommand.MoveWidget): DocResult {
        if (!cmd.x.isFinite() || !cmd.y.isFinite()) {
            return DocResult.Failure("MoveWidget coordinates must be finite.")
        }
        return replaceWidget(doc, cmd.widgetId) { w ->
            val rawX = snapValue(cmd.x, cmd.gridStep)
            val rawY = snapValue(cmd.y, cmd.gridStep)
            val rect = if (cmd.clampToBounds) {
                clampRectToCanvas(NormalizedRect(rawX, rawY, w.w, w.h))
            } else {
                NormalizedRect(rawX, rawY, w.w, w.h)
            }
            w.withRect(rect)
        }
    }

    private fun applyResize(doc: LayoutDocument, cmd: EditorCommand.ResizeWidget): DocResult {
        val hasRect = cmd.rect != null
        val hasSize = cmd.w != null || cmd.h != null
        if (hasRect == hasSize) {
            return DocResult.Failure("ResizeWidget requires either 'rect' or both 'w' and 'h'.")
        }
        if (hasSize && (cmd.w == null || cmd.h == null)) {
            return DocResult.Failure("ResizeWidget requires both 'w' and 'h' when 'rect' is omitted.")
        }
        return replaceWidget(doc, cmd.widgetId) { w ->
            val raw = cmd.rect ?: NormalizedRect(w.x, w.y, cmd.w!!, cmd.h!!)
            if (!raw.x.isFinite() || !raw.y.isFinite() || !raw.w.isFinite() || !raw.h.isFinite()) {
                return DocResult.Failure("ResizeWidget geometry must be finite.")
            }
            if (raw.w <= 0f || raw.h <= 0f) {
                return DocResult.Failure("ResizeWidget width and height must be positive.")
            }
            val next = if (cmd.gridStep != null && cmd.gridStep.isFinite() && cmd.gridStep > 0f) {
                snapRect(raw, cmd.gridStep, clampToCanvas = cmd.clampToBounds)
            } else if (cmd.clampToBounds) {
                clampRectToCanvas(raw)
            } else {
                raw
            }
            w.withRect(next)
        }
    }

    private fun applySetProperty(doc: LayoutDocument, cmd: EditorCommand.SetProperty): DocResult {
        return when (cmd) {
            is EditorCommand.SetProperty.Rect -> replaceWidget(doc, cmd.widgetId) { it.withRect(cmd.rect) }
            is EditorCommand.SetProperty.TouchZone -> replaceTypedWidget(doc, cmd.widgetId, WidgetType.STICK) { w ->
                val opts = w.stickOptions ?: return DocResult.Failure("Widget '${w.id}' is missing stickOptions.")
                w.copy(stickOptions = opts.copy(touchZone = cmd.touchZone))
            }
            is EditorCommand.SetProperty.HitPadding -> replaceWidget(doc, cmd.widgetId) { it.copy(hitPadding = cmd.hitPadding) }
            is EditorCommand.SetProperty.Opacity -> replaceWidget(doc, cmd.widgetId) { it.copy(opacity = cmd.opacity) }
            is EditorCommand.SetProperty.Label -> replaceWidget(doc, cmd.widgetId) { it.copy(label = cmd.label) }
            is EditorCommand.SetProperty.ColorToken -> replaceWidget(doc, cmd.widgetId) { it.copy(colorToken = cmd.colorToken) }
            is EditorCommand.SetProperty.IconId -> replaceWidget(doc, cmd.widgetId) { it.copy(iconId = cmd.iconId) }
        }
    }

    private inline fun replaceWidget(
        doc: LayoutDocument,
        widgetId: String,
        transform: (LayoutWidget) -> LayoutWidget,
    ): DocResult {
        val idx = doc.widgets.indexOfFirst { it.id == widgetId }
        if (idx < 0) return DocResult.Failure("Unknown widgetId '$widgetId'.")
        val updated = doc.widgets.toMutableList()
        updated[idx] = transform(updated[idx])
        return DocResult.Success(doc.copy(widgets = updated))
    }

    private inline fun replaceTypedWidget(
        doc: LayoutDocument,
        widgetId: String,
        expectedType: WidgetType,
        transform: (LayoutWidget) -> LayoutWidget,
    ): DocResult {
        val idx = doc.widgets.indexOfFirst { it.id == widgetId }
        if (idx < 0) return DocResult.Failure("Unknown widgetId '$widgetId'.")
        val existing = doc.widgets[idx]
        if (existing.type != expectedType) {
            return DocResult.Failure("Widget '$widgetId' has type ${existing.type}; expected $expectedType.")
        }
        val updated = doc.widgets.toMutableList()
        updated[idx] = transform(existing)
        return DocResult.Success(doc.copy(widgets = updated))
    }
}

fun createInitialState(document: LayoutDocument): EditorState = LayoutEditor.createInitialState(document)
fun selectWidget(state: EditorState, widgetId: String?): EditorState = LayoutEditor.selectWidget(state, widgetId)
fun markSaved(state: EditorState): EditorState = LayoutEditor.markSaved(state)
fun undo(state: EditorState): EditorState = LayoutEditor.undo(state)
fun redo(state: EditorState): EditorState = LayoutEditor.redo(state)
