package io.github.adyan5786.phantompad.ui

import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.DraftAutosaver
import io.github.adyan5786.phantompad.core.layout.FileLayoutStore
import io.github.adyan5786.phantompad.core.layout.GamepadButtonId
import io.github.adyan5786.phantompad.core.layout.ILayoutDraftStore
import io.github.adyan5786.phantompad.core.layout.ILayoutStore
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutSaveResult
import io.github.adyan5786.phantompad.core.layout.LayoutTransform
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.NormalizedRect
import io.github.adyan5786.phantompad.core.layout.StickOptions
import io.github.adyan5786.phantompad.core.layout.WidgetType
import io.github.adyan5786.phantompad.core.layout.editor.EditorCommand
import io.github.adyan5786.phantompad.core.layout.editor.rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LayoutEditorViewModelTests {

    private class FakeLayoutStore(
        initial: List<LayoutDocument> = emptyList(),
    ) : ILayoutStore {
        val docs = LinkedHashMap<String, LayoutDocument>().apply {
            for (d in initial) put(d.id, d)
        }
        var saveCount: Int = 0
        var lastSaved: LayoutDocument? = null
        var nextSaveFailure: String? = null

        override fun listUserLayouts(): List<LayoutDocument> = docs.values.toList()
        override fun load(id: String): LayoutDocument? = docs[id]
        override fun save(document: LayoutDocument): LayoutSaveResult {
            val fail = nextSaveFailure
            if (fail != null) {
                nextSaveFailure = null
                return LayoutSaveResult.Failure(fail)
            }
            saveCount++
            lastSaved = document
            docs[document.id] = document
            return LayoutSaveResult.Success(document)
        }

        override fun rename(id: String, newName: String, takenNamesLower: Set<String>): LayoutSaveResult {
            val existing = docs[id] ?: return LayoutSaveResult.Failure("Not found")
            val updated = existing.copy(name = newName.trim())
            docs[id] = updated
            return LayoutSaveResult.Success(updated)
        }

        override fun delete(id: String): Boolean = docs.remove(id) != null
    }

    private fun baseDoc(id: String = "custom_1", name: String = "Custom Pad"): LayoutDocument =
        LayoutDocument(
            id = id,
            name = name,
            description = "Test pad",
            widgets = listOf(
                LayoutWidget(
                    id = "btn_a",
                    type = WidgetType.BUTTON,
                    x = 0.44f,
                    y = 0.42f,
                    w = 0.12f,
                    h = 0.16f,
                    label = "A",
                    action = LayoutAction.GamepadButton(io.github.adyan5786.phantompad.core.layout.GamepadButtonId.A),
                ),
                LayoutWidget(
                    id = "stick_l",
                    type = WidgetType.STICK,
                    x = 0.10f,
                    y = 0.50f,
                    w = 0.18f,
                    h = 0.30f,
                    label = "L",
                    stickOptions = StickOptions(target = StickTarget.LEFT, originMode = StickOriginMode.FIXED),
                ),
            ),
        )

    @Test
    fun selectionAndClearDoNotPolluteUndoStack() {
        val doc = baseDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))
        assertNull(vm.selectedWidgetId)
        assertFalse(vm.canUndo)

        vm.selectWidget("btn_a")
        assertEquals("btn_a", vm.selectedWidgetId)
        assertFalse(vm.canUndo)
        assertFalse(vm.isDirty)

        vm.selectWidget(null)
        assertNull(vm.selectedWidgetId)
        assertFalse(vm.canUndo)
    }

    @Test
    fun moveAndResizeGesturesCoalescePerGesture() {
        val doc = baseDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))

        vm.beginMoveGesture("btn_a")
        assertTrue(vm.moveActiveWidget(0.05f, 0.02f))
        assertTrue(vm.moveActiveWidget(0.10f, 0.04f))
        assertTrue(vm.moveActiveWidget(0.15f, 0.06f))
        vm.endGesture()
        assertEquals(1, vm.state.undoStack.size)

        vm.beginMoveGesture("btn_a")
        assertTrue(vm.moveActiveWidget(0.02f, 0.01f))
        vm.endGesture()
        assertEquals(2, vm.state.undoStack.size)

        vm.beginResizeGesture("btn_a", ResizeHandle.BOTTOM_RIGHT)
        assertTrue(vm.resizeActiveWidget(0.02f, 0.02f))
        assertTrue(vm.resizeActiveWidget(0.05f, 0.04f))
        vm.endGesture()
        assertEquals(3, vm.state.undoStack.size)

        vm.undo()
        assertEquals(2, vm.state.undoStack.size)
        vm.undo()
        assertEquals(1, vm.state.undoStack.size)
        vm.undo()
        assertFalse(vm.isDirty)
        assertEquals(doc.widgets.first(), vm.document.widgets.first())
    }

    @Test
    fun gridSnappingOnVsOff() {
        val doc = baseDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))

        // Grid OFF: raw offset preserved
        vm.beginMoveGesture("btn_a")
        assertTrue(vm.moveActiveWidget(0.013f, 0.011f))
        vm.endGesture()
        val offWidget = vm.document.widgets.first { it.id == "btn_a" }
        assertEquals(0.453f, offWidget.x, 1e-4f)
        assertEquals(0.431f, offWidget.y, 1e-4f)

        // Grid ON: snapped to EDITOR_GRID_STEP (0.025)
        vm.undo()
        vm.toggleGrid()
        assertTrue(vm.showGrid)
        vm.beginMoveGesture("btn_a")
        assertTrue(vm.moveActiveWidget(0.013f, 0.011f))
        vm.endGesture()
        val onWidget = vm.document.widgets.first { it.id == "btn_a" }
        val remX = abs((onWidget.x / EDITOR_GRID_STEP) - Math.round(onWidget.x / EDITOR_GRID_STEP))
        val remY = abs((onWidget.y / EDITOR_GRID_STEP) - Math.round(onWidget.y / EDITOR_GRID_STEP))
        assertTrue("Expected snapped x=${onWidget.x}", remX < 1e-3f)
        assertTrue("Expected snapped y=${onWidget.y}", remY < 1e-3f)
    }

    @Test
    fun addWidgetFindsNonOverlappingPlacementAndBlocksThirdStick() {
        val doc = baseDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))
        val existingRect = doc.widgets.first { it.id == "btn_a" }.rect()

        assertTrue(vm.addWidget(WidgetType.BUTTON))
        val addedId = vm.selectedWidgetId
        assertNotNull(addedId)
        val addedRect = vm.document.widgets.first { it.id == addedId }.rect()
        val overlapX = minOf(addedRect.x + addedRect.w, existingRect.x + existingRect.w) - maxOf(addedRect.x, existingRect.x)
        val overlapY = minOf(addedRect.y + addedRect.h, existingRect.y + existingRect.h) - maxOf(addedRect.y, existingRect.y)
        assertFalse("New widget should not overlap center button", overlapX > 0.002f && overlapY > 0.002f)

        assertTrue(vm.canAddStick)
        assertTrue(vm.addWidget(WidgetType.STICK))
        assertFalse(vm.canAddStick)
        assertTrue(vm.stickDisabledReason.isNotBlank())

        val countBefore = vm.document.widgets.size
        assertFalse(vm.addWidget(WidgetType.STICK))
        assertEquals(countBefore, vm.document.widgets.size)
        assertNotNull(vm.snackbarMessage)
    }

    @Test
    fun deleteClearsSelectionAndDuplicateHandlesHappyAndRejectedStick() {
        val doc = baseDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))

        vm.selectWidget("btn_a")
        assertTrue(vm.duplicateSelected())
        assertEquals(3, vm.document.widgets.size)
        assertNotEquals("btn_a", vm.selectedWidgetId)

        assertTrue(vm.deleteSelected())
        assertNull(vm.selectedWidgetId)
        assertEquals(2, vm.document.widgets.size)

        // Add right stick, then duplicating a stick must reject with plain message.
        assertTrue(vm.addWidget(WidgetType.STICK))
        vm.selectWidget("stick_l")
        val snapshot = vm.state
        assertFalse(vm.duplicateSelected())
        assertEquals(snapshot, vm.state)
        assertEquals("Only one stick can be assigned to each side.", vm.snackbarMessage)
    }

    @Test
    fun savePersistsPreservesIdMarksSavedCallsCallbackAndDetectsNameCollision() {
        val doc = baseDoc(id = "custom_1", name = "My Pad")
        val other = baseDoc(id = "custom_2", name = "Other Pad")
        val store = FakeLayoutStore(listOf(doc, other))
        var refreshed: LayoutDocument? = null
        val vm = LayoutEditorViewModel(
            initialDocument = doc,
            store = store,
            presets = BuiltinLayouts.ALL,
            onSaved = { refreshed = it },
        )

        vm.beginMoveGesture("btn_a")
        vm.moveActiveWidget(0.05f, 0.0f)
        vm.endGesture()
        assertTrue(vm.isDirty)

        assertTrue(vm.save())
        assertEquals(1, store.saveCount)
        assertEquals("custom_1", store.lastSaved?.id)
        assertFalse(vm.isDirty)
        assertEquals("custom_1", refreshed?.id)

        // Name collision against sibling layout keeps details dialog open with inline error.
        assertFalse(vm.updateMeta("Other Pad", "desc"))
        assertNotNull(vm.detailsErrorMessage)
        assertTrue(vm.detailsErrorMessage!!.contains("already exists", ignoreCase = true))

        // Store-reported collision on save keeps editor open and shows details dialog error.
        vm.beginMoveGesture("btn_a")
        vm.moveActiveWidget(0.02f, 0.0f)
        vm.endGesture()
        store.nextSaveFailure = "A layout named \"My Pad\" already exists."
        assertFalse(vm.save())
        assertTrue(vm.isDirty)
        assertTrue(vm.showDetailsDialog)
        assertEquals("A layout named \"My Pad\" already exists.", vm.detailsErrorMessage)
    }

    @Test
    fun discardAndDirtyExitGuard() {
        val doc = baseDoc()
        var exited = false
        val vm = LayoutEditorViewModel(
            initialDocument = doc,
            store = FakeLayoutStore(listOf(doc)),
            onExit = { exited = true },
        )

        // Clean exit closes directly.
        vm.requestExit()
        assertTrue(exited)

        // Dirty exit prompts instead of exiting immediately.
        exited = false
        vm.beginMoveGesture("btn_a")
        vm.moveActiveWidget(0.05f, 0.0f)
        vm.endGesture()
        assertTrue(vm.isDirty)

        vm.requestExit()
        assertFalse(exited)
        assertTrue(vm.showDirtyExitDialog)

        // Cancel keeps editing.
        vm.dismissDirtyExitDialog()
        assertFalse(vm.showDirtyExitDialog)
        assertTrue(vm.isDirty)

        // Discard reverts to savedDocument.
        vm.discardChanges()
        assertFalse(vm.isDirty)
        assertEquals(doc, vm.document)

        // Dirty discard-and-exit exits without saving.
        vm.beginMoveGesture("btn_a")
        vm.moveActiveWidget(0.05f, 0.0f)
        vm.endGesture()
        vm.requestExit()
        vm.discardAndExit()
        assertTrue(exited)
    }

    @Test
    fun rejectedCommandShowsPlainMessageAndLeavesStateUnchanged() {
        val doc = baseDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))
        val before = vm.state

        val accepted = vm.applyCommand(
            EditorCommand.SetProperty.Rect(
                widgetId = "btn_a",
                rect = NormalizedRect(x = 0.95f, y = 0.95f, w = 0.20f, h = 0.20f),
            ),
        )
        assertFalse(accepted)
        assertEquals(before, vm.state)
        assertEquals("That control would go outside the screen.", vm.snackbarMessage)
    }

    @Test
    fun movingWidgetOverAnotherKeepsExactOverlapAndMatchesOverlayRect() {
        val doc = LayoutDocument(
            id = "overlap_test",
            name = "Overlap Test",
            widgets = listOf(
                LayoutWidget(
                    id = "btn_first",
                    type = WidgetType.BUTTON,
                    x = 0.20f,
                    y = 0.30f,
                    w = 0.14f,
                    h = 0.18f,
                    label = "LB",
                    action = LayoutAction.GamepadButton(GamepadButtonId.LB),
                ),
                LayoutWidget(
                    id = "btn_second",
                    type = WidgetType.BUTTON,
                    x = 0.60f,
                    y = 0.30f,
                    w = 0.14f,
                    h = 0.18f,
                    label = "RB",
                    action = LayoutAction.GamepadButton(GamepadButtonId.RB),
                ),
            ),
        )
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))

        // Move btn_second directly on top of btn_first (100% overlap).
        vm.beginMoveGesture("btn_second")
        assertTrue(vm.moveActiveWidget(-0.40f, 0.0f))
        vm.endGesture()

        assertEquals("btn_second", vm.selectedWidgetId)
        val moved = vm.document.widgets.first { it.id == "btn_second" }
        assertEquals(0.20f, moved.x, 1e-4f)
        assertEquals(0.30f, moved.y, 1e-4f)

        val safeBounds = RectZone(0f, 0f, 1000f, 500f)
        val expectedRect = LayoutTransform.normalizedRectToPixels(moved.x, moved.y, moved.w, moved.h, safeBounds)
        val editorLayout = buildEditorWidgetLayout(vm.document, safeBounds)
        val drawnSecond = editorLayout.visuals[1].shape as RectZone
        assertEquals(expectedRect.left, drawnSecond.left, 1e-3f)
        assertEquals(expectedRect.top, drawnSecond.top, 1e-3f)
        assertEquals(expectedRect.right, drawnSecond.right, 1e-3f)
        assertEquals(expectedRect.bottom, drawnSecond.bottom, 1e-3f)
    }

    @Test
    fun stickAvailabilityForZeroOneAndTwoSticks() {
        val emptyDoc = LayoutDocument(id = "empty", name = "Empty", widgets = emptyList())
        val vm = LayoutEditorViewModel(emptyDoc, FakeLayoutStore(listOf(emptyDoc)))

        assertEquals(listOf(StickTarget.LEFT, StickTarget.RIGHT), vm.availableStickTargets)
        assertTrue(vm.canAddStick)

        assertTrue(vm.addStick(StickTarget.LEFT))
        assertEquals(listOf(StickTarget.RIGHT), vm.availableStickTargets)
        assertTrue(vm.canAddStick)

        assertTrue(vm.addStick(StickTarget.RIGHT))
        assertTrue(vm.availableStickTargets.isEmpty())
        assertFalse(vm.canAddStick)
        assertEquals("Both sticks already placed", vm.stickDisabledReason)

        assertFalse(vm.addStick(StickTarget.LEFT))
        assertNotNull(vm.snackbarMessage)
    }

    @Test
    fun addChosenButtonTriggerAndStickThroughAddWidget() {
        val emptyDoc = LayoutDocument(id = "palette_test", name = "Palette Test", widgets = emptyList())
        val vm = LayoutEditorViewModel(emptyDoc, FakeLayoutStore(listOf(emptyDoc)))

        assertTrue(vm.addButton(ButtonPaletteChoice.B))
        val btnB = vm.document.widgets.first { it.id == vm.selectedWidgetId }
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.B), btnB.action)
        assertEquals("B", btnB.label)

        assertTrue(vm.addButton(ButtonPaletteChoice.LB))
        val btnLb = vm.document.widgets.first { it.id == vm.selectedWidgetId }
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.LB), btnLb.action)
        assertEquals("LB", btnLb.label)

        assertTrue(vm.addButton(ButtonPaletteChoice.GYRO))
        val btnGyro = vm.document.widgets.first { it.id == vm.selectedWidgetId }
        assertEquals(LayoutAction.MotionSwitch, btnGyro.action)
        assertEquals("Gyro", btnGyro.label)

        assertTrue(vm.addTrigger(TriggerTarget.RIGHT))
        val rt = vm.document.widgets.first { it.id == vm.selectedWidgetId }
        assertEquals(LayoutAction.Trigger(TriggerTarget.RIGHT), rt.action)
        assertEquals("RT", rt.label)

        assertTrue(vm.addTrigger(TriggerTarget.LEFT))
        val lt = vm.document.widgets.first { it.id == vm.selectedWidgetId }
        assertEquals(LayoutAction.Trigger(TriggerTarget.LEFT), lt.action)
        assertEquals("LT", lt.label)

        assertTrue(vm.addStick(StickTarget.RIGHT))
        val rightStick = vm.document.widgets.first { it.id == vm.selectedWidgetId }
        assertEquals(StickTarget.RIGHT, rightStick.stickOptions?.target)
        assertEquals("R", rightStick.label)

        assertTrue(vm.addStick(StickTarget.LEFT))
        val leftStick = vm.document.widgets.first { it.id == vm.selectedWidgetId }
        assertEquals(StickTarget.LEFT, leftStick.stickOptions?.target)
        assertEquals("L", leftStick.label)
    }

    private class FakeDraftStore : ILayoutDraftStore {
        val drafts = LinkedHashMap<String, LayoutDocument>()
        var saveCount = 0
        var clearCount = 0

        override fun saveDraft(layoutId: String, document: LayoutDocument): Boolean {
            saveCount++
            drafts[layoutId] = document
            return true
        }

        override fun loadDraft(layoutId: String): LayoutDocument? = drafts[layoutId]
        override fun clearDraft(layoutId: String): Boolean {
            clearCount++
            return drafts.remove(layoutId) != null
        }

        override fun listDraftIds(): List<String> = drafts.keys.toList()
    }

    private class FakeEditorClock : IClock {
        private var nowNs = 0L
        var scheduleCount = 0
        var cancelCount = 0
        private val tasks = mutableListOf<Entry>()

        private class Entry(val runAtNs: Long, val callback: Runnable, var cancelled: Boolean = false)

        override fun nowNs(): Long = nowNs

        override fun schedule(delayNs: Long, callback: Runnable): ScheduledTask {
            scheduleCount++
            val entry = Entry(nowNs + delayNs.coerceAtLeast(0L), callback)
            tasks += entry
            return ScheduledTask {
                if (!entry.cancelled) {
                    cancelCount++
                    entry.cancelled = true
                }
            }
        }

        fun advanceMs(ms: Long) {
            val target = nowNs + ms * 1_000_000L
            while (true) {
                val next = tasks
                    .filter { !it.cancelled && it.runAtNs <= target }
                    .minByOrNull { it.runAtNs }
                    ?: break
                next.cancelled = true
                nowNs = next.runAtNs
                next.callback.run()
            }
            nowNs = target
        }
    }

    @Test
    fun autosavesDraftDebouncedAndClearsOnUndoToCleanOrSave() {
        val doc = baseDoc()
        val store = FakeLayoutStore(listOf(doc))
        val draftStore = FakeDraftStore()
        val clock = FakeEditorClock()
        val autosaver = DraftAutosaver(doc.id, draftStore, clock, debounceMs = 500L)
        val vm = LayoutEditorViewModel(doc, store, draftAutosaver = autosaver)

        assertTrue(vm.setLabel("btn_a", "Jump"))
        clock.advanceMs(250L)
        assertEquals(0, draftStore.saveCount)

        assertTrue(vm.setLabel("btn_a", "Confirm"))
        clock.advanceMs(249L)
        assertEquals(0, draftStore.saveCount)

        clock.advanceMs(1L)
        assertEquals(1, draftStore.saveCount)
        assertEquals(1, clock.scheduleCount)
        assertEquals("Confirm", draftStore.loadDraft(doc.id)?.widgets?.first { it.id == "btn_a" }?.label)

        // Undo back to original clean doc clears draft immediately.
        vm.undo()
        vm.undo()
        assertFalse(vm.isDirty)
        assertNull(draftStore.loadDraft(doc.id))

        // Dirty edit followed by explicit save clears draft.
        assertTrue(vm.setLabel("btn_a", "Fire"))
        clock.advanceMs(500L)
        assertNotNull(draftStore.loadDraft(doc.id))
        assertTrue(vm.save())
        assertNull(draftStore.loadDraft(doc.id))
    }

    @Test
    fun recoveryDraftAcceptAndDiscardFlowsWork() {
        val saved = baseDoc()
        val crashedDraft = saved.copy(name = "Recovered Pad")
        val draftStore = FakeDraftStore().apply { drafts[saved.id] = crashedDraft }
        val clock = FakeEditorClock()
        val autosaver = DraftAutosaver(saved.id, draftStore, clock)

        val vmAccept = LayoutEditorViewModel(
            initialDocument = saved,
            store = FakeLayoutStore(listOf(saved)),
            draftAutosaver = autosaver,
            recoveredDraft = crashedDraft,
        )
        assertEquals(crashedDraft, vmAccept.pendingRecoveryDraft)
        vmAccept.acceptRecoveredDraft()
        assertNull(vmAccept.pendingRecoveryDraft)
        assertEquals("Recovered Pad", vmAccept.document.name)
        assertTrue(vmAccept.isDirty)
        assertTrue(vmAccept.canUndo)

        val vmDiscard = LayoutEditorViewModel(
            initialDocument = saved,
            store = FakeLayoutStore(listOf(saved)),
            draftAutosaver = autosaver,
            recoveredDraft = crashedDraft,
        )
        vmDiscard.discardRecoveredDraft()
        assertNull(vmDiscard.pendingRecoveryDraft)
        assertEquals(saved.name, vmDiscard.document.name)
        assertFalse(vmDiscard.isDirty)
        assertNull(draftStore.loadDraft(saved.id))
    }

    @Test
    fun discardConfirmAndDirtyExitDialogsClearDraftAndRespectCancel() {
        val doc = baseDoc()
        val draftStore = FakeDraftStore()
        val clock = FakeEditorClock()
        val autosaver = DraftAutosaver(doc.id, draftStore, clock)
        var exited = false
        val vm = LayoutEditorViewModel(
            initialDocument = doc,
            store = FakeLayoutStore(listOf(doc)),
            draftAutosaver = autosaver,
            onExit = { exited = true },
        )

        assertTrue(vm.setLabel("btn_a", "Boost"))
        clock.advanceMs(500L)
        assertNotNull(draftStore.loadDraft(doc.id))

        vm.requestDiscard()
        assertTrue(vm.showDiscardConfirmDialog)
        vm.cancelDiscardDialog()
        assertFalse(vm.showDiscardConfirmDialog)
        assertTrue(vm.isDirty)

        vm.requestDiscard()
        vm.discardChanges()
        assertFalse(vm.isDirty)
        assertNull(draftStore.loadDraft(doc.id))

        assertTrue(vm.setLabel("btn_a", "Dash"))
        clock.advanceMs(500L)
        vm.requestExit()
        assertTrue(vm.showDirtyExitDialog)
        assertFalse(exited)
        vm.discardAndExit()
        assertTrue(exited)
        assertNull(draftStore.loadDraft(doc.id))
    }

    @Test
    fun saveAndCommandErrorsSurfaceInPlainLanguage() {
        val doc = baseDoc()
        val store = FakeLayoutStore(listOf(doc))
        val vm = LayoutEditorViewModel(doc, store)

        store.nextSaveFailure = "Failed to save layout: ENOSPC"
        assertTrue(vm.setLabel("btn_a", "Jump"))
        assertFalse(vm.save())
        assertTrue(vm.snackbarMessage.orEmpty().contains("Couldn't save the layout"))

        assertFalse(vm.addStick(StickTarget.LEFT))
        assertEquals("Only one stick can be assigned to each side.", vm.snackbarMessage)
    }

    @Test
    fun pendingRecoveryDraftIsClearedOnSaveDiscardAndDiscardAndExit() {
        val saved = baseDoc()
        val draft = saved.copy(name = "Crashed Draft")
        val draftStore = FakeDraftStore()
        val clock = FakeEditorClock()
        val autosaver = DraftAutosaver(saved.id, draftStore, clock)

        // Save clears pendingRecoveryDraft so a late accept is a no-op.
        val vmSave = LayoutEditorViewModel(
            initialDocument = saved,
            store = FakeLayoutStore(listOf(saved)),
            draftAutosaver = autosaver,
            recoveredDraft = draft,
        )
        assertNotNull(vmSave.pendingRecoveryDraft)
        assertFalse("Edits must be blocked while recovery draft is pending", vmSave.setLabel("btn_a", "Blocked"))
        assertTrue(vmSave.save())
        assertNull(vmSave.pendingRecoveryDraft)
        vmSave.acceptRecoveredDraft()
        assertEquals(saved.name, vmSave.document.name)

        // discardChanges clears pendingRecoveryDraft.
        val vmDiscard = LayoutEditorViewModel(
            initialDocument = saved,
            store = FakeLayoutStore(listOf(saved)),
            draftAutosaver = autosaver,
            recoveredDraft = draft,
        )
        assertNotNull(vmDiscard.pendingRecoveryDraft)
        vmDiscard.discardChanges()
        assertNull(vmDiscard.pendingRecoveryDraft)
        vmDiscard.acceptRecoveredDraft()
        assertEquals(saved.name, vmDiscard.document.name)

        // discardAndExit clears pendingRecoveryDraft.
        var exited = false
        val vmExit = LayoutEditorViewModel(
            initialDocument = saved,
            store = FakeLayoutStore(listOf(saved)),
            draftAutosaver = autosaver,
            recoveredDraft = draft,
            onExit = { exited = true },
        )
        assertNotNull(vmExit.pendingRecoveryDraft)
        vmExit.discardAndExit()
        assertTrue(exited)
        assertNull(vmExit.pendingRecoveryDraft)
    }

    @Test
    fun deletedBaseDraftRecoversAsNewUnsavedLayoutAndEnforcesMaxUserLayouts() {
        val orphanDraft = baseDoc(id = "orphan_layout", name = "Orphan Pad")
        val draftStore = FakeDraftStore().apply { drafts[orphanDraft.id] = orphanDraft }
        val clock = FakeEditorClock()
        val autosaver = DraftAutosaver(orphanDraft.id, draftStore, clock)

        val fullLayouts = (1..FileLayoutStore.MAX_USER_LAYOUTS).map { idx ->
            baseDoc(id = "existing_$idx", name = "Existing $idx")
        }
        val fullStore = FakeLayoutStore(fullLayouts)
        val vmFull = LayoutEditorViewModel(
            initialDocument = orphanDraft,
            store = fullStore,
            draftAutosaver = autosaver,
            recoveredDraft = orphanDraft,
            isRecoveredNewLayout = true,
        )
        assertEquals(orphanDraft, vmFull.pendingRecoveryDraft)
        assertTrue(vmFull.isDirty)
        vmFull.acceptRecoveredDraft()
        assertNull(vmFull.pendingRecoveryDraft)
        assertTrue(vmFull.isDirty)
        assertFalse(vmFull.save())
        assertEquals(FileLayoutStore.MAX_USER_LAYOUTS_MESSAGE, vmFull.snackbarMessage)

        // With capacity available, Save persists the recovered orphan layout.
        val openStore = FakeLayoutStore()
        val vmOpen = LayoutEditorViewModel(
            initialDocument = orphanDraft,
            store = openStore,
            draftAutosaver = autosaver,
            recoveredDraft = orphanDraft,
            isRecoveredNewLayout = true,
        )
        vmOpen.acceptRecoveredDraft()
        assertTrue(vmOpen.save())
        assertNotNull(openStore.load(orphanDraft.id))
        assertNull(draftStore.loadDraft(orphanDraft.id))
    }

    @Test
    fun coalescedDragRejectionEmitsSingleSnackbarPerKeyAndReusesAutosaveTask() {
        val doc = baseDoc()
        val draftStore = FakeDraftStore()
        val clock = FakeEditorClock()
        val autosaver = DraftAutosaver(doc.id, draftStore, clock, debounceMs = 500L)
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)), draftAutosaver = autosaver)

        val badRect = NormalizedRect(x = 0.95f, y = 0.95f, w = 0.20f, h = 0.20f)
        val key = "drag:btn_a:1"
        assertFalse(vm.applyCommand(EditorCommand.SetProperty.Rect("btn_a", badRect), coalesceKey = key))
        assertEquals("That control would go outside the screen.", vm.snackbarMessage)

        vm.clearSnackbar()
        assertFalse(vm.applyCommand(EditorCommand.SetProperty.Rect("btn_a", badRect), coalesceKey = key))
        assertNull("Repeated rejection with same coalesceKey should suppress snackbar", vm.snackbarMessage)

        // Rapid drag updates reuse a single pending autosave task instead of churning futures.
        vm.beginMoveGesture("btn_a")
        for (step in 1..10) {
            assertTrue(vm.moveActiveWidget(step * 0.005f, step * 0.002f))
        }
        vm.endGesture()
        assertEquals(1, clock.scheduleCount)
        assertEquals(0, clock.cancelCount)
        clock.advanceMs(500L)
        assertEquals(1, draftStore.saveCount)
    }
}
