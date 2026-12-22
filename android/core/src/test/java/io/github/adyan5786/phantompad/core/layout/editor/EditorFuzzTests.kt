package io.github.adyan5786.phantompad.core.layout.editor

import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.layout.NormalizedRect
import io.github.adyan5786.phantompad.core.layout.StickOptions
import io.github.adyan5786.phantompad.core.layout.WidgetType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class EditorFuzzTests {

    private fun emptyDoc(): LayoutDocument = LayoutDocument(id = "fuzz_test", name = "Fuzz Test")

    private fun accept(state: EditorState, cmd: EditorCommand, coalesceKey: String? = null): EditorState {
        val result = LayoutEditor.apply(state, cmd, coalesceKey)
        assertTrue("Expected Accepted for $cmd but got $result", result is EditorResult.Accepted)
        val next = (result as EditorResult.Accepted).state
        assertTrue(LayoutValidator.validate(next.document).isValid)
        return next
    }

    @Test
    fun dirtyFlagSelectionAndNoOpSemantics() {
        var s = createInitialState(emptyDoc())
        assertFalse(s.isDirty)
        assertFalse(s.canUndo)
        assertFalse(s.canRedo)

        s = accept(s, EditorCommand.AddWidget(WidgetType.BUTTON))
        val btnId = s.document.widgets.first().id
        assertTrue(s.isDirty)

        s = selectWidget(s, btnId)
        assertEquals(btnId, s.selectedWidgetId)
        assertEquals(1, s.undoStack.size)
        assertEquals(s, selectWidget(s, "does_not_exist"))

        // No-op edit must not push undo stack.
        val beforeNoOp = s
        s = accept(s, EditorCommand.SetProperty.Label(btnId, s.document.widgets.first().label))
        assertEquals(beforeNoOp, s)

        s = markSaved(s)
        assertFalse(s.isDirty)

        // Undo restores pre-edit doc -> dirty again, selectedWidgetId cleared because widget is gone.
        s = undo(s)
        assertTrue(s.isDirty)
        assertNull(s.selectedWidgetId)
        assertTrue(s.canRedo)

        s = redo(s)
        assertFalse(s.isDirty)
        s = selectWidget(s, btnId)
        s = accept(s, EditorCommand.DeleteWidget(btnId))
        assertNull(s.selectedWidgetId)
    }

    @Test
    fun undoDepthCapIs100() {
        var s = createInitialState(emptyDoc())
        s = accept(s, EditorCommand.AddWidget(WidgetType.BUTTON))
        val btnId = s.document.widgets.first().id
        repeat(115) { i ->
            s = accept(s, EditorCommand.SetProperty.Label(btnId, "L$i"))
        }
        assertEquals(EditorState.MAX_UNDO_DEPTH, s.undoStack.size)
        var steps = 0
        while (s.canUndo) {
            s = undo(s)
            steps++
        }
        assertEquals(EditorState.MAX_UNDO_DEPTH, steps)
    }

    @Test
    fun atomicBatchAndCoalesceBehavior() {
        var s = createInitialState(emptyDoc())
        s = accept(s, EditorCommand.AddWidget(WidgetType.STICK))
        s = accept(s, EditorCommand.AddWidget(WidgetType.STICK))
        val (leftId, rightId) = s.document.widgets.map { it.id }

        // Atomic swap of stick targets succeeds as one undo step.
        val swapped = accept(
            s,
            EditorCommand.Batch(
                listOf(
                    EditorCommand.SetStickOptions(leftId, StickOptions(target = StickTarget.RIGHT)),
                    EditorCommand.SetStickOptions(rightId, StickOptions(target = StickTarget.LEFT)),
                ),
            ),
        )
        assertEquals(s.undoStack.size + 1, swapped.undoStack.size)
        assertEquals(StickTarget.RIGHT, swapped.document.widgets.first { it.id == leftId }.stickOptions?.target)
        assertEquals(s.document, undo(swapped).document)

        // Failing inner command rolls back whole batch.
        val badBatch = LayoutEditor.apply(
            s,
            EditorCommand.Batch(
                listOf(
                    EditorCommand.SetMeta("Should Roll Back", "desc"),
                    EditorCommand.DeleteWidget("missing"),
                ),
            ),
        )
        assertTrue(badBatch is EditorResult.Rejected)

        // Gesture-keyed coalescing folds continuous drags with the same key into 1 undo step.
        s = accept(s, EditorCommand.AddWidget(WidgetType.BUTTON, rect = NormalizedRect(0.1f, 0.1f, 0.1f, 0.1f)))
        val btnId = s.document.widgets.last().id
        val undoBeforeDrag = s.undoStack.size
        s = accept(s, EditorCommand.MoveWidget(btnId, 0.2f, 0.2f), coalesceKey = "drag-1")
        assertEquals(undoBeforeDrag + 1, s.undoStack.size)
        assertEquals("drag-1", s.lastCoalesceKey)
        // No-op move (same snapped coordinates) preserves lastCoalesceKey.
        s = accept(s, EditorCommand.MoveWidget(btnId, 0.2f, 0.2f), coalesceKey = "drag-1")
        assertEquals("drag-1", s.lastCoalesceKey)
        // Rejected move leaves full state including lastCoalesceKey untouched.
        val rejectedMove = LayoutEditor.apply(s, EditorCommand.MoveWidget(btnId, -0.5f, 0.2f), coalesceKey = "drag-other")
        assertTrue(rejectedMove is EditorResult.Rejected)
        assertEquals("drag-1", s.lastCoalesceKey)
        // Next move with same key still folds.
        s = accept(s, EditorCommand.MoveWidget(btnId, 0.3f, 0.3f), coalesceKey = "drag-1")
        s = accept(s, EditorCommand.MoveWidget(btnId, 0.4f, 0.4f), coalesceKey = "drag-1")
        assertEquals(undoBeforeDrag + 1, s.undoStack.size)
        assertEquals(0.1f, undo(s).document.widgets.last().x, 1e-6f)

        // Changing key pushes a new undo step.
        s = accept(s, EditorCommand.MoveWidget(btnId, 0.5f, 0.4f), coalesceKey = "drag-2")
        assertEquals(undoBeforeDrag + 2, s.undoStack.size)
        assertEquals("drag-2", s.lastCoalesceKey)

        // Null key pushes a new undo step and clears lastCoalesceKey.
        s = accept(s, EditorCommand.MoveWidget(btnId, 0.6f, 0.4f), coalesceKey = null)
        assertEquals(undoBeforeDrag + 3, s.undoStack.size)
        assertNull(s.lastCoalesceKey)

        // markSaved clears lastCoalesceKey so a subsequent move with the same key does not fold.
        s = accept(s, EditorCommand.MoveWidget(btnId, 0.62f, 0.4f), coalesceKey = "drag-3")
        val undoAfterDrag3 = s.undoStack.size
        s = markSaved(s)
        assertNull(s.lastCoalesceKey)
        s = accept(s, EditorCommand.MoveWidget(btnId, 0.65f, 0.4f), coalesceKey = "drag-3")
        assertEquals(undoAfterDrag3 + 1, s.undoStack.size)

        // undo and redo clear lastCoalesceKey.
        s = undo(s)
        assertNull(s.lastCoalesceKey)
        s = redo(s)
        assertNull(s.lastCoalesceKey)
        s = accept(s, EditorCommand.MoveWidget(btnId, 0.68f, 0.4f), coalesceKey = "drag-3")
        assertEquals(undoAfterDrag3 + 2, s.undoStack.size)

        // Batch folds atomically using only the outer coalesceKey.
        val batchStart = s.undoStack.size
        s = accept(
            s,
            EditorCommand.Batch(
                listOf(
                    EditorCommand.MoveWidget(btnId, 0.70f, 0.4f),
                    EditorCommand.SetProperty.Label(btnId, "B1"),
                ),
            ),
            coalesceKey = "batch-1",
        )
        assertEquals(batchStart + 1, s.undoStack.size)
        s = accept(
            s,
            EditorCommand.Batch(
                listOf(
                    EditorCommand.MoveWidget(btnId, 0.72f, 0.4f),
                    EditorCommand.SetProperty.Label(btnId, "B2"),
                ),
            ),
            coalesceKey = "batch-1",
        )
        assertEquals(batchStart + 1, s.undoStack.size)
    }

    @Test
    fun seededPrngPropertyTest() {
        val rng = Random(0x50313131L)
        var state = createInitialState(emptyDoc())
        val expectedHistory = ArrayDeque<LayoutDocument>()
        expectedHistory.addLast(state.document)

        fun randomCommand(doc: LayoutDocument): EditorCommand {
            val ids = doc.widgets.map { it.id }
            return when (rng.nextInt(10)) {
                0 -> EditorCommand.AddWidget(WidgetType.entries[rng.nextInt(WidgetType.entries.size)])
                1 -> if (ids.isEmpty()) EditorCommand.DeleteWidget("missing") else EditorCommand.DeleteWidget(ids[rng.nextInt(ids.size)])
                2 -> {
                    val id = if (ids.isEmpty()) "missing" else ids[rng.nextInt(ids.size)]
                    val x = (rng.nextFloat() * 1.4f) - 0.2f
                    val y = (rng.nextFloat() * 1.4f) - 0.2f
                    EditorCommand.MoveWidget(id, x, y, clampToBounds = rng.nextBoolean())
                }
                3 -> {
                    val id = if (ids.isEmpty()) "missing" else ids[rng.nextInt(ids.size)]
                    val w = (rng.nextFloat() * 0.4f) - 0.05f
                    val h = (rng.nextFloat() * 0.4f) - 0.05f
                    EditorCommand.ResizeWidget(id, w = w, h = h, clampToBounds = rng.nextBoolean())
                }
                4 -> {
                    val id = if (ids.isEmpty()) "missing" else ids[rng.nextInt(ids.size)]
                    EditorCommand.SetProperty.Label(id, "Btn${rng.nextInt(99)}")
                }
                5 -> {
                    val id = if (ids.isEmpty()) "missing" else ids[rng.nextInt(ids.size)]
                    EditorCommand.SetProperty.Opacity(id, (rng.nextFloat() * 1.4f) - 0.2f)
                }
                6 -> {
                    val name = when (rng.nextInt(3)) {
                        0 -> "Layout ${rng.nextInt(1000)}"
                        1 -> "   "
                        else -> "bad\u200Bname"
                    }
                    EditorCommand.SetMeta(name, "Desc ${rng.nextInt(100)}")
                }
                7 -> if (ids.isEmpty()) EditorCommand.DuplicateWidget("missing") else EditorCommand.DuplicateWidget(ids[rng.nextInt(ids.size)])
                8 -> {
                    val id = if (ids.isEmpty()) "missing" else ids[rng.nextInt(ids.size)]
                    EditorCommand.SetStickOptions(id, StickOptions(target = StickTarget.entries[rng.nextInt(2)]))
                }
                else -> EditorCommand.Batch(listOf(randomCommand(doc), randomCommand(doc)))
            }
        }

        repeat(600) {
            when (rng.nextInt(12)) {
                0 -> {
                    val prev = state
                    val undone = undo(state)
                    if (prev.canUndo) {
                        assertEquals(prev.document, redo(undone).document)
                    }
                    state = undone
                }
                1 -> {
                    val prev = state
                    val redone = redo(state)
                    if (prev.canRedo) {
                        assertEquals(prev.document, undo(redone).document)
                    }
                    state = redone
                }
                2 -> {
                    val id = state.document.widgets.randomOrNull(rng)?.id
                    state = selectWidget(state, id)
                }
                3 -> state = markSaved(state)
                else -> {
                    val before = state
                    val cmd = randomCommand(state.document)
                    val key = if (rng.nextInt(4) == 0) "drag" else null
                    when (val res = LayoutEditor.apply(state, cmd, coalesceKey = key)) {
                        is EditorResult.Accepted -> {
                            val next = res.state
                            assertTrue(LayoutValidator.validate(next.document).isValid)
                            state = next
                        }
                        is EditorResult.Rejected -> {
                            assertEquals(before, state)
                        }
                    }
                }
            }
            if (state.canUndo) {
                var walk = state
                val snapshots = ArrayList<LayoutDocument>(state.undoStack.size)
                while (walk.canUndo) {
                    snapshots.add(walk.undoStack.last())
                    walk = undo(walk)
                }
                assertEquals(state.undoStack.asReversed(), snapshots)
            }
        }
    }
}
