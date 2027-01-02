package io.github.adyan5786.phantompad.core.layout.editor

import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutErrorMessages
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.NormalizedRect

/**
 * Active variant being edited when [EditorState.document] has `orientation == LayoutOrientation.AUTO`.
 */
enum class EditorVariant {
    PORTRAIT,
    LANDSCAPE,
}

/**
 * Immutable editor state for pure JVM layout editing.
 *
 * [undoStack] and [redoStack] are ordered oldest-first so the most recent snapshot is `last()`.
 * Selection and [activeVariant] changes never push onto [undoStack] or clear [redoStack].
 */
data class EditorState(
    val document: LayoutDocument,
    val savedDocument: LayoutDocument = document,
    val selectedWidgetId: String? = null,
    val undoStack: List<LayoutDocument> = emptyList(),
    val redoStack: List<LayoutDocument> = emptyList(),
    val lastCoalesceKey: String? = null,
    val selectedIds: Set<String> = if (selectedWidgetId != null) setOf(selectedWidgetId) else emptySet(),
    val activeVariant: EditorVariant = EditorVariant.PORTRAIT,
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
    reason.contains("Too many widgets", ignoreCase = true) ->
        "This layout already has the maximum number of controls."
    reason.contains("motion.", ignoreCase = true) ->
        "That change couldn't be applied."
    else -> LayoutErrorMessages.toPlainLanguage(reason)
}

fun LayoutWidget.rect(): NormalizedRect = NormalizedRect(x = x, y = y, w = w, h = h)

fun LayoutWidget.withRect(rect: NormalizedRect): LayoutWidget =
    copy(x = rect.x, y = rect.y, w = rect.w, h = rect.h)
