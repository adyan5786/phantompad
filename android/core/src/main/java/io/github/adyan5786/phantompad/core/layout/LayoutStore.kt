package io.github.adyan5786.phantompad.core.layout

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

sealed class LayoutSaveResult {
    data class Success(val document: LayoutDocument) : LayoutSaveResult()
    data class Failure(val message: String) : LayoutSaveResult()
}

interface ILayoutStore {
    fun listUserLayouts(): List<LayoutDocument>
    fun load(id: String): LayoutDocument?
    fun save(document: LayoutDocument): LayoutSaveResult
    fun rename(id: String, newName: String, takenNamesLower: Set<String> = emptySet()): LayoutSaveResult
    fun delete(id: String): Boolean
}

interface AtomicFileWriter {
    @Throws(IOException::class)
    fun writeAtomic(dir: File, targetName: String, bytes: ByteArray)
}

/**
 * Writes bytes to `<targetName>.<uuid>.tmp`, fsyncs via [FileOutputStream.getFD],
 * and renames over `<targetName>` using `ATOMIC_MOVE` with a replace fallback.
 * Always removes the temp file on failure.
 */
class DefaultAtomicFileWriter : AtomicFileWriter {
    override fun writeAtomic(dir: File, targetName: String, bytes: ByteArray) {
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Could not create directory: ${dir.name}")
        }
        val tmp = File(dir, "$targetName.${UUID.randomUUID()}.tmp")
        val target = File(dir, targetName)
        var moved = false
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            moved = true
        } finally {
            if (!moved && tmp.exists()) {
                tmp.delete()
            }
        }
    }
}

/**
 * App-private file store for user layouts (`<id>.phantomlayout`).
 * Rejects built-in preset IDs, invalid/path-traversal IDs, and oversize/corrupt files.
 */
class FileLayoutStore(
    private val directory: File,
    private val codec: LayoutCodec = LayoutCodec(),
    private val writer: AtomicFileWriter = DefaultAtomicFileWriter(),
) : ILayoutStore {

    private val lock = Any()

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
                    // Ignore individual delete failures safely.
                }
            }
        }
    }

    override fun listUserLayouts(): List<LayoutDocument> = synchronized(lock) {
        if (!directory.isDirectory) return emptyList()
        val files = directory.listFiles() ?: return emptyList()
        val results = mutableListOf<LayoutDocument>()
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            if (!name.endsWith(LayoutTransfer.LAYOUT_FILE_EXTENSION)) continue
            if (name.endsWith(".tmp")) continue
            val doc = readLayoutFile(file) ?: continue
            if (BuiltinLayouts.isPreset(doc.id)) continue
            val expectedName = fileNameFor(doc.id)
            if (name != expectedName) continue
            results += doc
        }
        results.sortedBy { it.name.lowercase() }
    }

    override fun load(id: String): LayoutDocument? = synchronized(lock) {
        if (!isSafeLayoutId(id) || BuiltinLayouts.isPreset(id)) return null
        val file = File(directory, fileNameFor(id))
        if (!file.isFile) return null
        val doc = readLayoutFile(file) ?: return null
        if (doc.id != id) return null
        doc
    }

    override fun save(document: LayoutDocument): LayoutSaveResult = synchronized(lock) {
        if (!isSafeLayoutId(document.id)) {
            return LayoutSaveResult.Failure("Invalid layout id '${document.id}'.")
        }
        if (BuiltinLayouts.isPreset(document.id)) {
            return LayoutSaveResult.Failure("Cannot overwrite built-in preset '${document.id}'.")
        }
        val encoded = when (val result = codec.encode(document)) {
            is LayoutEncodeResult.Failure -> return LayoutSaveResult.Failure(result.message)
            is LayoutEncodeResult.Success -> result.json.encodeToByteArray()
        }
        if (encoded.size > LayoutCodec.MAX_FILE_BYTES) {
            return LayoutSaveResult.Failure(
                "Encoded layout exceeds maximum size of ${LayoutCodec.MAX_FILE_BYTES} bytes.",
            )
        }
        val targetName = fileNameFor(document.id)
        try {
            writer.writeAtomic(directory, targetName, encoded)
        } catch (e: IOException) {
            return LayoutSaveResult.Failure("Failed to save layout: ${e.message ?: "I/O error"}")
        }
        LayoutSaveResult.Success(document)
    }

    override fun rename(
        id: String,
        newName: String,
        takenNamesLower: Set<String>,
    ): LayoutSaveResult = synchronized(lock) {
        if (!isSafeLayoutId(id)) {
            return LayoutSaveResult.Failure("Invalid layout id '$id'.")
        }
        if (BuiltinLayouts.isPreset(id)) {
            return LayoutSaveResult.Failure("Cannot rename built-in preset '$id'.")
        }
        val existing = load(id)
            ?: return LayoutSaveResult.Failure("Layout '$id' not found.")
        val trimmed = newName.trim()
        val updated = existing.copy(name = trimmed)
        val validation = LayoutValidator.validate(updated)
        if (!validation.isValid) {
            return LayoutSaveResult.Failure(validation.errors.first())
        }
        val currentLower = existing.name.trim().lowercase()
        val candidateLower = trimmed.lowercase()
        if (candidateLower != currentLower) {
            if (candidateLower in takenNamesLower) {
                return LayoutSaveResult.Failure("A layout named \"$trimmed\" already exists.")
            }
            val siblingConflict = listUserLayouts().any {
                it.id != id && it.name.trim().lowercase() == candidateLower
            }
            if (siblingConflict) {
                return LayoutSaveResult.Failure("A layout named \"$trimmed\" already exists.")
            }
        }
        save(updated)
    }

    override fun delete(id: String): Boolean = synchronized(lock) {
        if (!isSafeLayoutId(id) || BuiltinLayouts.isPreset(id)) return false
        val file = File(directory, fileNameFor(id))
        file.isFile && file.delete()
    }

    private fun readLayoutFile(file: File): LayoutDocument? {
        val len = file.length()
        if (len <= 0L || len > LayoutCodec.MAX_FILE_BYTES) return null
        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            return null
        }
        return when (val decoded = codec.decode(bytes)) {
            is LayoutDecodeResult.Success -> decoded.document
            is LayoutDecodeResult.Failure -> null
        }
    }

    companion object {
        private val SAFE_ID_REGEX = Regex("^[a-z0-9._-]{1,64}$")

        fun isSafeLayoutId(id: String): Boolean =
            SAFE_ID_REGEX.matches(id) &&
                !id.contains("..") &&
                !id.contains('/') &&
                !id.contains('\\')

        fun fileNameFor(id: String): String = "$id${LayoutTransfer.LAYOUT_FILE_EXTENSION}"
    }
}
