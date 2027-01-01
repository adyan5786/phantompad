package io.github.adyan5786.phantompad.core.layout.editor

import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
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
            return if (state.selectedWidgetId == null) state else state.copy(selectedWidgetId = null)
        }
        val exists = state.document.widgets.any { it.id == widgetId }
        return if (exists) state.copy(selectedWidgetId = widgetId) else state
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
        val nextSelected = state.selectedWidgetId?.takeIf { id -> previous.widgets.any { it.id == id } }
        return state.copy(
            document = previous,
            selectedWidgetId = nextSelected,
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
        val nextSelected = state.selectedWidgetId?.takeIf { id -> next.widgets.any { it.id == id } }
        return state.copy(
            document = next,
            selectedWidgetId = nextSelected,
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
        val candidateResult = applyToDocument(state.document, command, depth = 0)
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
        val nextSelected = state.selectedWidgetId?.takeIf { id -> candidate.widgets.any { it.id == id } }

        return EditorResult.Accepted(
            state.copy(
                document = candidate,
                selectedWidgetId = nextSelected,
                undoStack = nextUndo,
                redoStack = emptyList(),
                lastCoalesceKey = coalesceKey,
            ),
        )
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
