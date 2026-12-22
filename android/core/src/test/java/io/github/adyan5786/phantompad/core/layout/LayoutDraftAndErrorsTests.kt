package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class LayoutDraftAndErrorsTests {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleDoc(id: String = "custom_pad", name: String = "Custom Pad"): LayoutDocument =
        LayoutDocument(
            schemaVersion = 1,
            id = id,
            name = name,
            description = "Draft test",
            widgets = listOf(
                LayoutWidget(
                    id = "ls",
                    type = WidgetType.STICK,
                    x = 0.1f,
                    y = 0.4f,
                    w = 0.2f,
                    h = 0.3f,
                    label = "LS",
                    stickOptions = StickOptions(target = StickTarget.LEFT),
                ),
                LayoutWidget(
                    id = "btn_a",
                    type = WidgetType.BUTTON,
                    x = 0.75f,
                    y = 0.55f,
                    w = 0.12f,
                    h = 0.2f,
                    label = "A",
                    action = LayoutAction.GamepadButton(GamepadButtonId.A),
                ),
            ),
        )

    @Test
    fun draftStoreSavesAtomicallyRecoversAndSweepsTmpFiles() {
        val dir = tempFolder.newFolder("drafts")
        File(dir, "custom_pad.draft.phantomlayout.abc.tmp").writeText("{partial")

        val store = FileLayoutDraftStore(dir)
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })

        val doc = sampleDoc()
        assertTrue(store.saveDraft(doc.id, doc))
        assertEquals(listOf("custom_pad"), store.listDraftIds())
        assertEquals(doc, store.loadDraft("custom_pad"))

        // Simulate crash mid-write on next save: previous draft remains intact.
        val failingWriter = object : AtomicFileWriter {
            override fun writeAtomic(dir: File, targetName: String, bytes: ByteArray) {
                throw IOException("Simulated crash before rename")
            }
        }
        val crashingStore = FileLayoutDraftStore(dir, writer = failingWriter)
        assertFalse(crashingStore.saveDraft(doc.id, doc.copy(name = "Broken Edit")))
        assertEquals(doc, store.loadDraft("custom_pad"))

        assertTrue(store.clearDraft("custom_pad"))
        assertNull(store.loadDraft("custom_pad"))
        assertTrue(store.listDraftIds().isEmpty())
    }

    @Test
    fun draftStoreRejectsPresetAndTraversalIdsAndCorruptDrafts() {
        val dir = tempFolder.newFolder("drafts_guards")
        val store = FileLayoutDraftStore(dir)

        assertFalse(store.saveDraft(BuiltinLayouts.SWITCH_ID, sampleDoc(id = BuiltinLayouts.SWITCH_ID)))
        assertFalse(store.saveDraft("../escape", sampleDoc(id = "safe_id")))
        assertNull(store.loadDraft("../escape"))
        assertFalse(store.clearDraft(BuiltinLayouts.SWITCH_ID))

        File(dir, "corrupt_one.draft.phantomlayout").writeText("{not json")
        assertNull(store.loadDraft("corrupt_one"))
    }

    @Test
    fun draftAutosaverBatchesWithoutChurningAndFlushesLatestDocument() {
        val dir = tempFolder.newFolder("drafts_debounce")
        val store = FileLayoutDraftStore(dir)
        val clock = FakeClock()
        val doc = sampleDoc()
        val autosaver = DraftAutosaver(doc.id, store, clock, debounceMs = 500L)

        autosaver.schedule(doc.copy(name = "Edit 1"))
        clock.advanceMs(200L)
        assertNull("Should not write before debounce elapses", store.loadDraft(doc.id))

        autosaver.schedule(doc.copy(name = "Edit 2"))
        clock.advanceMs(299L)
        assertNull("Should not write before original scheduled window elapses", store.loadDraft(doc.id))

        clock.advanceMs(1L)
        val recovered = store.loadDraft(doc.id)
        assertNotNull(recovered)
        assertEquals("Edit 2", recovered!!.name)

        autosaver.schedule(doc.copy(name = "Edit 3"))
        assertTrue(autosaver.flushNow())
        assertEquals("Edit 3", store.loadDraft(doc.id)?.name)

        autosaver.schedule(doc.copy(name = "Edit 4"))
        assertTrue(autosaver.cancelAndClear())
        clock.advanceMs(1_000L)
        assertNull(store.loadDraft(doc.id))
    }

    @Test
    fun draftAutosaverStaleGenerationWriteDoesNotRecreateDraftAfterCancelAndClear() {
        val dir = tempFolder.newFolder("drafts_race")
        val store = FileLayoutDraftStore(dir)
        val clock = FakeClock()
        val doc = sampleDoc()
        val autosaver = DraftAutosaver(doc.id, store, clock, debounceMs = 500L)

        val staleGen = autosaver.currentGeneration()
        autosaver.schedule(doc.copy(name = "Stale Edit"))
        autosaver.cancelAndClear()

        // A stale write captured before cancelAndClear must be ignored.
        assertFalse(autosaver.writeIfCurrent(doc.copy(name = "Stale Edit"), staleGen))
        assertNull(store.loadDraft(doc.id))

        // A fresh edit after cancelAndClear uses the new generation and succeeds.
        val freshGen = autosaver.currentGeneration()
        assertTrue(freshGen > staleGen)
        assertTrue(autosaver.writeIfCurrent(doc.copy(name = "Fresh Edit"), freshGen))
        assertEquals("Fresh Edit", store.loadDraft(doc.id)?.name)
    }

    @Test
    fun errorMessagesTranslateValidationAndCodecFailuresToPlainLanguage() {
        val samples = listOf(
            "Malformed layout JSON: nesting depth exceeds maximum of 64." to "too complex",
            "Malformed layout JSON: invalid UTF-8 byte sequence." to "readable text",
            "Missing required integer field 'schemaVersion'." to "version number",
            "Unsupported schemaVersion 99; expected 1." to "unsupported version",
            "widgets[0] bounds exceed normalized [0, 1] canvas." to "outside the screen",
            "widgets[1] (w, h) must be in [0.02, 1]." to "too small",
            "Duplicate stick target 'LEFT'; at most one STICK may use each target." to "one stick",
            "widgets[0] TRIGGER widget requires a Trigger action." to "trigger action",
            "widgets[0].action references unknown macroId 'm1'." to "macro",
            "Too many widgets (90); maximum is 80." to "too many controls",
            "Layout file size 300000 bytes exceeds maximum of 262144 bytes (256 KiB)." to "too large",
            "Cannot overwrite built-in preset 'xbox'." to "built-in layouts",
        )
        for ((raw, expectedSnippet) in samples) {
            val plain = LayoutErrorMessages.toPlainLanguage(raw)
            assertTrue(
                "Expected '$plain' (from '$raw') to contain '$expectedSnippet'",
                plain.lowercase().contains(expectedSnippet),
            )
            assertFalse("Should not leak serialization class names: $plain", plain.contains("kotlinx."))
        }

        val summary = LayoutErrorMessages.summarizeValidationErrors(
            listOf(
                "widgets[0] bounds exceed normalized [0, 1] canvas.",
                "Duplicate stick target 'LEFT'; at most one STICK may use each target.",
                "widgets[2].opacity must be in [0, 1].",
            ),
        )
        assertTrue(summary.contains("outside the screen"))
        assertTrue(summary.contains("2 more issues"))

        // Unmapped developer/validator strings must return the safe generic sentence.
        val unmapped = listOf(
            "widgets[2] has unexpected state fooBarBaz",
            "Target index 5 out of range for list",
            "AddWidget internal invariant violated",
        )
        for (raw in unmapped) {
            val plain = LayoutErrorMessages.toPlainLanguage(raw)
            assertEquals("That change couldn't be applied.", plain)
        }

        // "already exists" must never leak the raw layout id.
        val idConflict = LayoutErrorMessages.toPlainLanguage("A layout with id 'secret_raw_id_123' already exists.")
        assertFalse(idConflict.contains("secret_raw_id_123"))
        assertEquals("A layout with that ID already exists.", idConflict)

        val nameConflict = LayoutErrorMessages.toPlainLanguage("A layout named 'My Pad' already exists.")
        assertEquals("A layout named \"My Pad\" already exists.", nameConflict)
    }
}
