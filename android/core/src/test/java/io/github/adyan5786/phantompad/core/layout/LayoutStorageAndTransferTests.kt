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
}
