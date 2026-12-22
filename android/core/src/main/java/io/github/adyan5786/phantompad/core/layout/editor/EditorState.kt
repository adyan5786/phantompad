package io.github.adyan5786.phantompad.core.layout.editor

import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.NormalizedRect

/**
 * Immutable editor state for pure JVM layout editing.
 *
 * [undoStack] and [redoStack] are ordered oldest-first so the most recent snapshot is `last()`.
 * Selection changes never push onto [undoStack] or clear [redoStack].
 */
data class EditorState(
    val document: LayoutDocument,
    val savedDocument: LayoutDocument = document,
    val selectedWidgetId: String? = null,
    val undoStack: List<LayoutDocument> = emptyList(),
    val redoStack: List<LayoutDocument> = emptyList(),
    val lastCoalesceKey: String? = null,
) {
    val isDirty: Boolean get() = document != savedDocument
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    companion object {
        const val MAX_UNDO_DEPTH: Int = 100
    }
}

sealed interface EditorResult {
    data class Accepted(val state: EditorState) : EditorResult
    data class Rejected(
        val reason: String,
        val validationErrors: List<String> = emptyList(),
        val message: String = plainRejectionMessage(reason),
    ) : EditorResult
}

internal fun plainRejectionMessage(reason: String): String = when {
    reason.contains("Duplicate stick target", ignoreCase = true) ->
        "Only one stick can be assigned to each side."
    reason.contains("TRIGGER widget requires a Trigger action", ignoreCase = true) ->
        "Triggers need a trigger action."
    reason.contains("Action not allowed for", ignoreCase = true) ->
        "That action can't be used on this control."
    reason.contains("bounds exceed normalized", ignoreCase = true) ||
        reason.contains("(x, y) must be in [0, 1]", ignoreCase = true) ->
        "That control would go outside the screen."
    reason.contains("(w, h) must be in", ignoreCase = true) ||
        reason.contains("width and height must be positive", ignoreCase = true) ->
        "That control is too small."
    reason.contains("Too many widgets", ignoreCase = true) ->
        "This layout already has the maximum number of controls."
    reason.contains("Duplicate widget id", ignoreCase = true) ||
        reason.contains("Duplicate macro id", ignoreCase = true) ->
        "Another control already uses that ID."
    reason.contains("Layout name must", ignoreCase = true) ||
        reason.contains("Layout description must", ignoreCase = true) ->
        "Please enter a valid layout name and description."
    else -> "That change couldn't be applied."
}

fun LayoutWidget.rect(): NormalizedRect = NormalizedRect(x = x, y = y, w = w, h = h)

fun LayoutWidget.withRect(rect: NormalizedRect): LayoutWidget =
    copy(x = rect.x, y = rect.y, w = rect.w, h = rect.h)
