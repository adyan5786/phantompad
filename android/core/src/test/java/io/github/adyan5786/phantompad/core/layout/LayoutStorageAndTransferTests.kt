package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.StickTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class LayoutStorageAndTransferTests {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val codec = LayoutCodec()

    private fun sampleLayout(
        id: String = "custom_pad",
        name: String = "Custom Pad",
        description: String = "User test layout",
    ): LayoutDocument = LayoutDocument(
        schemaVersion = 1,
        id = id,
        name = name,
        description = description,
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
    fun atomicWriteInterruptionPreservesPreviousFileAndCleansTemp() {
        val dir = tempFolder.newFolder("layouts_atomic")
        val realStore = FileLayoutStore(dir, codec)
        val original = sampleLayout(id = "my_layout", name = "Original Name")
        assertTrue(realStore.save(original) is LayoutSaveResult.Success)

        val failingWriter = object : AtomicFileWriter {
            override fun writeAtomic(dir: File, targetName: String, bytes: ByteArray) {
                val tmp = File(dir, "$targetName.interrupted.tmp")
                tmp.writeBytes(bytes.copyOfRange(0, bytes.size / 2))
                try {
                    throw IOException("Simulated power loss before rename")
                } finally {
                    tmp.delete()
                }
            }
        }

        val interruptedStore = FileLayoutStore(dir, codec, failingWriter)
        val update = original.copy(name = "Should Not Persist")
        val saveResult = interruptedStore.save(update)
        assertTrue(saveResult is LayoutSaveResult.Failure)

        val loaded = realStore.load("my_layout")
        assertNotNull(loaded)
        assertEquals("Original Name", loaded!!.name)
        val leftovers = dir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
        assertTrue("Expected no stray .tmp files", leftovers.isEmpty())
    }

    @Test
    fun listUserLayoutsIgnoresStrayTmpAndCorruptAndOversizeFiles() {
        val dir = tempFolder.newFolder("layouts_filter")
        val store = FileLayoutStore(dir, codec)
        val valid = sampleLayout(id = "good_one", name = "Good One")
        assertTrue(store.save(valid) is LayoutSaveResult.Success)

        File(dir, "good_one.phantomlayout.1234.tmp").writeText("{partial")
        File(dir, "corrupt.phantomlayout").writeText("{not valid json")
        File(dir, "oversize.phantomlayout").writeBytes(ByteArray(LayoutCodec.MAX_FILE_BYTES + 1) { 'x'.code.toByte() })

        val listed = store.listUserLayouts()
        assertEquals(1, listed.size)
        assertEquals("good_one", listed[0].id)
    }

    @Test
    fun storeRejectsPresetOverwriteAndPathTraversalIds() {
        val dir = tempFolder.newFolder("layouts_guard")
        val store = FileLayoutStore(dir, codec)

        val presetAttempt = sampleLayout(id = BuiltinLayouts.SWITCH_ID, name = "Hack Switch")
        assertTrue(store.save(presetAttempt) is LayoutSaveResult.Failure)

        val traversalAttempt = sampleLayout(id = "../escape", name = "Escape")
        assertTrue(store.save(traversalAttempt) is LayoutSaveResult.Failure)
        assertNull(store.load("../escape"))
        assertTrue(!store.delete("../escape"))
        assertTrue(store.listUserLayouts().isEmpty())
    }

    @Test
    fun exportImportRoundTripPersistsToStore() {
        val dir = tempFolder.newFolder("layouts_roundtrip")
        val store = FileLayoutStore(dir, codec)
        val doc = sampleLayout(id = "roundtrip_pad", name = "Roundtrip Pad")

        val filename = LayoutTransfer.suggestedExportFilename(doc)
        assertTrue(filename.endsWith(".phantomlayout"))

        val exported = LayoutTransfer.exportBytes(doc, codec)
        assertTrue(exported is LayoutEncodeResult.Success)
        val bytes = (exported as LayoutEncodeResult.Success).json.encodeToByteArray()

        val imported = LayoutTransfer.importBytes(bytes, store)
        assertTrue(imported is LayoutImportResult.Success)
        val success = imported as LayoutImportResult.Success
        assertEquals(doc, success.document)
        assertNull(success.renamedFromId)
        assertNull(success.renamedFromName)

        val reloaded = store.load("roundtrip_pad")
        assertEquals(doc, reloaded)
    }

    @Test
    fun importHandlesCollisionsWithPresetsAndUserLayoutsAndMaxLength() {
        val dir = tempFolder.newFolder("layouts_collisions")
        val store = FileLayoutStore(dir, codec)

        // 1. Collision with built-in preset id & name (RENAME)
        val presetClone = sampleLayout(id = BuiltinLayouts.SWITCH_ID, name = BuiltinLayouts.SWITCH.name)
        val cloneBytes = (LayoutTransfer.exportBytes(presetClone, codec) as LayoutEncodeResult.Success).json.encodeToByteArray()

        val r1 = LayoutTransfer.importBytes(cloneBytes, store, ImportConflictStrategy.RENAME)
        assertTrue(r1 is LayoutImportResult.Success)
        val s1 = r1 as LayoutImportResult.Success
        assertNotEquals(BuiltinLayouts.SWITCH_ID, s1.document.id)
        assertNotEquals(BuiltinLayouts.SWITCH.name, s1.document.name)
        assertEquals(BuiltinLayouts.SWITCH.name + " (2)", s1.document.name)

        // 2. Repeated import of same bytes creates (3)
        val r2 = LayoutTransfer.importBytes(cloneBytes, store, ImportConflictStrategy.RENAME)
        assertTrue(r2 is LayoutImportResult.Success)
        val s2 = r2 as LayoutImportResult.Success
        assertEquals(BuiltinLayouts.SWITCH.name + " (3)", s2.document.name)

        // 3. REPLACE refuses to overwrite built-in preset
        val rPresetReplace = LayoutTransfer.importBytes(cloneBytes, store, ImportConflictStrategy.REPLACE)
        assertTrue(rPresetReplace is LayoutImportResult.Failure)

        // 4. FAIL rejects collision
        val rFail = LayoutTransfer.importBytes(cloneBytes, store, ImportConflictStrategy.FAIL)
        assertTrue(rFail is LayoutImportResult.Failure)

        // 5. REPLACE overwrites existing user layout
        val userDoc = sampleLayout(id = "user_one", name = "User One", description = "v1")
        assertTrue(store.save(userDoc) is LayoutSaveResult.Success)
        val updatedBytes = (LayoutTransfer.exportBytes(userDoc.copy(description = "v2"), codec) as LayoutEncodeResult.Success).json.encodeToByteArray()
        val rReplace = LayoutTransfer.importBytes(updatedBytes, store, ImportConflictStrategy.REPLACE)
        assertTrue(rReplace is LayoutImportResult.Success)
        assertTrue((rReplace as LayoutImportResult.Success).replacedExisting)
        assertEquals("v2", store.load("user_one")?.description)

        // 6. Case-insensitive name collision & 64-char max length truncation
        val maxId = "a".repeat(LayoutValidator.MAX_ID_LENGTH)
        val maxName = "N".repeat(LayoutValidator.MAX_NAME_LENGTH)
        val longDoc = sampleLayout(id = maxId, name = maxName)
        assertTrue(store.save(longDoc) is LayoutSaveResult.Success)
        val longBytes = (LayoutTransfer.exportBytes(longDoc, codec) as LayoutEncodeResult.Success).json.encodeToByteArray()
        val rLong = LayoutTransfer.importBytes(longBytes, store, ImportConflictStrategy.RENAME)
        assertTrue(rLong is LayoutImportResult.Success)
        val sLong = rLong as LayoutImportResult.Success
        assertTrue(sLong.document.id.length <= LayoutValidator.MAX_ID_LENGTH)
        assertTrue(sLong.document.name.length <= LayoutValidator.MAX_NAME_LENGTH)
        assertTrue(sLong.document.name.endsWith(" (2)"))
    }

    @Test
    fun importRejectsHostileFilesWithoutCrashingOrSaving() {
        val dir = tempFolder.newFolder("layouts_hostile")
        val store = FileLayoutStore(dir, codec)

        val deepNested = "{".repeat(5000) + "}".repeat(5000)
        val deepArray = "[".repeat(5000) + "]".repeat(5000)
        val hugeFloat = """{"schemaVersion":1,"id":"h1","name":"Huge","widgets":[{"id":"w","type":"BUTTON","x":1e9999,"y":0,"w":0.1,"h":0.1}]}"""
        val hugeInt = """{"schemaVersion":999999999999999999999999999999,"id":"h2","name":"HugeInt","widgets":[]}"""
        val badTypes = """{"schemaVersion":"one","id":123,"name":true,"widgets":"nope"}"""
        val badRoot = """[1,2,3]"""
        val binaryGarbage = byteArrayOf(0x00, 0xFF.toByte(), 0xFE.toByte(), 0x1A, 0x07)
        val oversize = ByteArray(LayoutCodec.MAX_FILE_BYTES + 10) { ' '.code.toByte() }
        val traversalId = """{"schemaVersion":1,"id":"../evil","name":"Evil","widgets":[]}"""

        val hostilePayloads = listOf(
            "empty" to ByteArray(0),
            "deepNested" to deepNested.encodeToByteArray(),
            "deepArray" to deepArray.encodeToByteArray(),
            "hugeFloat" to hugeFloat.encodeToByteArray(),
            "hugeInt" to hugeInt.encodeToByteArray(),
            "badTypes" to badTypes.encodeToByteArray(),
            "badRoot" to badRoot.encodeToByteArray(),
            "binary" to binaryGarbage,
            "oversize" to oversize,
            "traversalId" to traversalId.encodeToByteArray(),
        )

        for ((label, payload) in hostilePayloads) {
            val result = LayoutTransfer.importBytes(payload, store)
            assertTrue("Expected failure for hostile payload '$label'", result is LayoutImportResult.Failure)
        }

        // readBounded refuses stream larger than limit
        val overStream = ByteArrayInputStream(ByteArray(LayoutCodec.MAX_FILE_BYTES + 1) { 'a'.code.toByte() })
        assertNull(LayoutTransfer.readBounded(overStream, LayoutCodec.MAX_FILE_BYTES))

        // Nothing should have been persisted
        assertTrue(store.listUserLayouts().isEmpty())
    }

    @Test
    fun renameUpdatesNamePreservesFieldsAndPersistsAcrossReload() {
        val dir = tempFolder.newFolder("layouts_rename")
        val store = FileLayoutStore(dir, codec)
        val original = sampleLayout(id = "my_custom", name = "Old Name").copy(
            motion = LayoutMotionConfig(
                gyroMode = io.github.adyan5786.phantompad.core.motion.GyroMode.HOLD,
                sensitivityX = 1.75f,
                sensitivityY = 1.25f,
                tiltEnabled = true,
            ),
        )
        assertTrue(store.save(original) is LayoutSaveResult.Success)

        val result = store.rename("my_custom", "  New Name  ")
        assertTrue(result is LayoutSaveResult.Success)
        val renamed = (result as LayoutSaveResult.Success).document
        assertEquals("my_custom", renamed.id)
        assertEquals("New Name", renamed.name)
        assertEquals(original.widgets, renamed.widgets)
        assertEquals(original.motion, renamed.motion)
        assertEquals(original.description, renamed.description)

        val reloadedStore = FileLayoutStore(dir, codec)
        val reloaded = reloadedStore.load("my_custom")
        assertNotNull(reloaded)
        assertEquals("New Name", reloaded!!.name)
        assertEquals(original.id, reloaded.id)
        assertEquals(original.widgets, reloaded.widgets)
        assertEquals(original.motion, reloaded.motion)
    }

    @Test
    fun renameRejectsInvalidNamesAndReadOnlyPresetsWithoutModifyingFile() {
        val dir = tempFolder.newFolder("layouts_rename_guard")
        val store = FileLayoutStore(dir, codec)
        val original = sampleLayout(id = "guard_layout", name = "Original")
        assertTrue(store.save(original) is LayoutSaveResult.Success)

        assertTrue(store.rename("guard_layout", "") is LayoutSaveResult.Failure)
        assertTrue(store.rename("guard_layout", "   ") is LayoutSaveResult.Failure)
        assertTrue(
            store.rename("guard_layout", "X".repeat(LayoutValidator.MAX_NAME_LENGTH + 1))
                is LayoutSaveResult.Failure,
        )
        assertTrue(store.rename(BuiltinLayouts.SWITCH_ID, "Renamed Switch") is LayoutSaveResult.Failure)
        assertTrue(store.rename("../escape", "Renamed Escape") is LayoutSaveResult.Failure)
        assertTrue(store.rename("does_not_exist", "Nope") is LayoutSaveResult.Failure)

        val loaded = store.load("guard_layout")
        assertNotNull(loaded)
        assertEquals("Original", loaded!!.name)
    }

    @Test
    fun codecDepthBoundaryAndStrictUtf8AndReadBounded() {
        val depth64 = "[".repeat(64) + "]".repeat(64)
        val depth65 = "[".repeat(65) + "]".repeat(65)
        assertTrue(LayoutCodec.checkJsonDepth(depth64, LayoutCodec.MAX_JSON_DEPTH))
        assertTrue(!LayoutCodec.checkJsonDepth(depth65, LayoutCodec.MAX_JSON_DEPTH))
        val d65Res = codec.decode(depth65)
        assertTrue(d65Res is LayoutDecodeResult.Failure)
        assertTrue((d65Res as LayoutDecodeResult.Failure).message.contains("depth", ignoreCase = true))

        val invalidUtf8 = byteArrayOf('{'.code.toByte(), 0xC3.toByte(), 0x28.toByte(), '}'.code.toByte())
        val utf8Res = codec.decode(invalidUtf8)
        assertTrue(utf8Res is LayoutDecodeResult.Failure)
        assertTrue((utf8Res as LayoutDecodeResult.Failure).message.contains("UTF-8", ignoreCase = true))

        val exact = ByteArray(LayoutCodec.MAX_FILE_BYTES) { 'a'.code.toByte() }
        val exactRead = LayoutTransfer.readBounded(ByteArrayInputStream(exact), LayoutCodec.MAX_FILE_BYTES)
        assertNotNull(exactRead)
        assertEquals(LayoutCodec.MAX_FILE_BYTES, exactRead!!.size)

        val over = ByteArray(LayoutCodec.MAX_FILE_BYTES + 1) { 'a'.code.toByte() }
        assertNull(LayoutTransfer.readBounded(ByteArrayInputStream(over), LayoutCodec.MAX_FILE_BYTES))

        var bytesRead = 0L
        val endlessStream = object : java.io.InputStream() {
            override fun read(): Int {
                bytesRead++
                return 'x'.code
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = minOf(len, 4096)
                b.fill('x'.code.toByte(), off, off + n)
                bytesRead += n
                return n
            }
        }
        assertNull(LayoutTransfer.readBounded(endlessStream, LayoutCodec.MAX_FILE_BYTES))
        assertTrue(
            "Expected bounded read from endless stream, read $bytesRead bytes",
            bytesRead <= LayoutCodec.MAX_FILE_BYTES + 8192L,
        )
    }

    @Test
    fun renameEnforcesDuplicatesAndControlCharsAllowsSelfAndSweepsTmpOnInit() {
        val dir = tempFolder.newFolder("layouts_hardening")
        val staleTmp1 = File(dir, "a.phantomlayout.111.tmp").apply { writeText("partial") }
        val staleTmp2 = File(dir, "b.tmp").apply { writeText("partial") }
        val keepFile = File(dir, "keep.phantomlayout").apply { writeText("{}") }

        val store = FileLayoutStore(dir, codec)
        assertTrue(!staleTmp1.exists())
        assertTrue(!staleTmp2.exists())
        assertTrue(keepFile.exists())

        val docA = sampleLayout(id = "layout_a", name = "Alpha")
        val docB = sampleLayout(id = "layout_b", name = "Beta")
        assertTrue(store.save(docA) is LayoutSaveResult.Success)
        assertTrue(store.save(docB) is LayoutSaveResult.Success)

        // Duplicate name rejected (case-insensitive) via takenNamesLower and sibling check
        assertTrue(store.rename("layout_a", "SWITCH", setOf("switch")) is LayoutSaveResult.Failure)
        assertTrue(store.rename("layout_a", "beta") is LayoutSaveResult.Failure)

        // Control and invisible format chars rejected
        assertTrue(store.rename("layout_a", "Switch\u200B") is LayoutSaveResult.Failure)
        assertTrue(store.rename("layout_a", "Alpha\u0007") is LayoutSaveResult.Failure)
        assertTrue(store.rename("layout_a", "Alpha\u202E") is LayoutSaveResult.Failure)

        // Renaming to its own current name (same or different case) succeeds
        val selfRename = store.rename("layout_a", "alpha", setOf("alpha", "switch"))
        assertTrue(selfRename is LayoutSaveResult.Success)
        assertEquals("alpha", (selfRename as LayoutSaveResult.Success).document.name)
    }

    @Test
    fun suggestedExportFilenameSanitizesDisplayNameAndFallsBackToId() {
        val renamed = sampleLayout(id = "fps", name = "My FPS")
        assertEquals("my_fps.phantomlayout", LayoutTransfer.suggestedExportFilename(renamed))

        val encoded = LayoutTransfer.exportBytes(renamed, codec) as LayoutEncodeResult.Success
        val decoded = codec.decode(encoded.json) as LayoutDecodeResult.Success
        assertEquals("fps", decoded.document.id)
        assertEquals("My FPS", decoded.document.name)

        val messy = sampleLayout(id = "pad_1", name = "  My: Cool/Layout! (v2)  ")
        assertEquals("my_cool_layout_v2.phantomlayout", LayoutTransfer.suggestedExportFilename(messy))

        val longName = "Very Long Layout Name " + "A".repeat(40)
        val longBase = LayoutTransfer.suggestedExportFilename(sampleLayout(id = "long_id", name = longName))
            .removeSuffix(LayoutTransfer.LAYOUT_FILE_EXTENSION)
        assertTrue(longBase.length <= LayoutTransfer.MAX_EXPORT_FILENAME_BASE_LENGTH)
        assertTrue(!longBase.startsWith('_') && !longBase.endsWith('_'))

        assertEquals(
            "fallback_id.phantomlayout",
            LayoutTransfer.suggestedExportFilename(sampleLayout(id = "fallback_id", name = "日本語 🎮")),
        )
        assertEquals(
            "fallback_id.phantomlayout",
            LayoutTransfer.suggestedExportFilename(sampleLayout(id = "fallback_id", name = "   ")),
        )
        assertEquals(
            "layout.phantomlayout",
            LayoutTransfer.suggestedExportFilename(sampleLayout(id = "!!!", name = "")),
        )
    }
}
