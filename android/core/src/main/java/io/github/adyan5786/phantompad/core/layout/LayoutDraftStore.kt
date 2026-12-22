package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import java.io.File
import java.io.IOException

/**
 * Storage seam for unsaved layout editor drafts, kept separate from saved user layouts
 * so a crash or process kill can recover in-progress edits without corrupting saved files.
 */
interface ILayoutDraftStore {
    fun saveDraft(layoutId: String, document: LayoutDocument): Boolean
    fun loadDraft(layoutId: String): LayoutDocument?
    fun clearDraft(layoutId: String): Boolean
    fun listDraftIds(): List<String>
}

/**
 * App-private file store for layout editor drafts (`<id>.draft.phantomlayout`).
 * Uses [AtomicFileWriter] so a crash mid-write never leaves a half-written draft file.
 */
class FileLayoutDraftStore(
    private val directory: File,
    private val codec: LayoutCodec = LayoutCodec(),
    private val writer: AtomicFileWriter = DefaultAtomicFileWriter(),
) : ILayoutDraftStore {

    init {
        sweepTempFiles()
    }

    private fun sweepTempFiles() {
        if (!directory.isDirectory) return
        val files = directory.listFiles() ?: return
        for (file in files) {
            if (file.isFile && file.name.endsWith(".tmp")) {
                try {
                    file.delete()
                } catch (_: SecurityException) {
                    // Ignore individual cleanup failures safely.
                }
            }
        }
    }

    override fun saveDraft(layoutId: String, document: LayoutDocument): Boolean {
        if (!FileLayoutStore.isSafeLayoutId(layoutId) || BuiltinLayouts.isPreset(layoutId)) {
            return false
        }
        val normalizedDoc = if (document.id == layoutId) document else document.copy(id = layoutId)
        val encoded = when (val result = codec.encode(normalizedDoc)) {
            is LayoutEncodeResult.Failure -> return false
            is LayoutEncodeResult.Success -> result.json.encodeToByteArray()
        }
        if (encoded.size > LayoutCodec.MAX_FILE_BYTES) {
            return false
        }
        return try {
            writer.writeAtomic(directory, fileNameFor(layoutId), encoded)
            true
        } catch (_: IOException) {
            false
        }
    }

    override fun loadDraft(layoutId: String): LayoutDocument? {
        if (!FileLayoutStore.isSafeLayoutId(layoutId) || BuiltinLayouts.isPreset(layoutId)) {
            return null
        }
        val file = File(directory, fileNameFor(layoutId))
        if (!file.isFile) return null
        val len = file.length()
        if (len <= 0L || len > LayoutCodec.MAX_FILE_BYTES) return null
        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            return null
        }
        return when (val decoded = codec.decode(bytes)) {
            is LayoutDecodeResult.Success -> decoded.document.takeIf { it.id == layoutId }
            is LayoutDecodeResult.Failure -> null
        }
    }

    override fun clearDraft(layoutId: String): Boolean {
        if (!FileLayoutStore.isSafeLayoutId(layoutId) || BuiltinLayouts.isPreset(layoutId)) {
            return false
        }
        val file = File(directory, fileNameFor(layoutId))
        return file.isFile && try {
            file.delete()
        } catch (_: SecurityException) {
            false
        }
    }

    override fun listDraftIds(): List<String> {
        if (!directory.isDirectory) return emptyList()
        val files = directory.listFiles() ?: return emptyList()
        val ids = mutableListOf<String>()
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            if (!name.endsWith(DRAFT_FILE_EXTENSION) || name.endsWith(".tmp")) continue
            val id = name.removeSuffix(DRAFT_FILE_EXTENSION)
            if (FileLayoutStore.isSafeLayoutId(id) && !BuiltinLayouts.isPreset(id)) {
                ids += id
            }
        }
        return ids.sorted()
    }

    companion object {
        const val DRAFT_FILE_EXTENSION: String = ".draft${LayoutTransfer.LAYOUT_FILE_EXTENSION}"

        fun fileNameFor(layoutId: String): String = "$layoutId$DRAFT_FILE_EXTENSION"
    }
}

/**
 * Debounced draft writer using an injectable [IClock].
 * Repeated edits within [debounceMs] collapse into a single atomic draft write
 * without cancelling and reallocating the scheduled task on every frame.
 * Draft writes and clears are serialized under [ioLock] and guarded by a
 * monotonic [generation] counter so a stale write can never recreate a draft
 * after [cancelAndClear].
 */
class DraftAutosaver(
    val layoutId: String,
    private val store: ILayoutDraftStore,
    private val clock: IClock,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
) {
    private val stateLock = Any()
    private val ioLock = Any()
    private var generation: Long = 0L
    private var pendingDocument: LayoutDocument? = null
    private var pendingGeneration: Long = 0L
    private var scheduledTask: ScheduledTask? = null

    fun schedule(document: LayoutDocument) {
        synchronized(stateLock) {
            pendingDocument = document
            pendingGeneration = generation
            if (scheduledTask == null) {
                scheduledTask = clock.schedule(debounceMs * NANOS_PER_MS) {
                    flushNow()
                }
            }
        }
    }

    fun flushNow(): Boolean {
        val doc: LayoutDocument?
        val capturedGen: Long
        val toCancel: ScheduledTask?
        synchronized(stateLock) {
            doc = pendingDocument
            capturedGen = pendingGeneration
            pendingDocument = null
            toCancel = scheduledTask
            scheduledTask = null
        }
        toCancel?.cancel()
        if (doc == null) return false
        return writeIfCurrent(doc, capturedGen)
    }

    internal fun writeIfCurrent(document: LayoutDocument, capturedGeneration: Long): Boolean {
        synchronized(ioLock) {
            val currentGen = synchronized(stateLock) { generation }
            if (capturedGeneration < currentGen) return false
            return store.saveDraft(layoutId, document)
        }
    }

    internal fun currentGeneration(): Long = synchronized(stateLock) { generation }

    fun cancelAndClear(): Boolean {
        val toCancel: ScheduledTask?
        synchronized(stateLock) {
            generation++
            pendingDocument = null
            toCancel = scheduledTask
            scheduledTask = null
        }
        toCancel?.cancel()
        synchronized(ioLock) {
            return store.clearDraft(layoutId)
        }
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS: Long = 500L
        private const val NANOS_PER_MS: Long = 1_000_000L
    }
}
