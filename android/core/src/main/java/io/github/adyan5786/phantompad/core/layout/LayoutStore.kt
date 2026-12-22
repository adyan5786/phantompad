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
        if (load(document.id) == null && listUserLayouts().size >= MAX_USER_LAYOUTS) {
            return LayoutSaveResult.Failure(MAX_USER_LAYOUTS_MESSAGE)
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
        const val MAX_USER_LAYOUTS: Int = 100
        const val MAX_USER_LAYOUTS_MESSAGE: String =
            "You can save up to $MAX_USER_LAYOUTS custom layouts. Delete one before creating, duplicating, or importing another."

        private val SAFE_ID_REGEX = Regex("^[a-z0-9._-]{1,64}$")

        fun isSafeLayoutId(id: String): Boolean =
            SAFE_ID_REGEX.matches(id) &&
                !id.contains("..") &&
                !id.contains('/') &&
                !id.contains('\\')

        fun fileNameFor(id: String): String = "$id${LayoutTransfer.LAYOUT_FILE_EXTENSION}"
    }
}

/**
 * Shared pure/store creation and duplication helpers used by New, Duplicate,
 * Duplicate to edit, and Import so ID generation, collision-safe display naming,
 * and the [FileLayoutStore.MAX_USER_LAYOUTS] cap behave identically everywhere.
 */
object LayoutCreationHelper {
    const val DEFAULT_BLANK_NAME: String = "New layout"
    const val DEFAULT_BLANK_ID_BASE: String = "new_layout"

    fun nextUniqueId(baseId: String, existingIds: Set<String>): String {
        val sanitizedBase = LayoutTransfer.sanitizeFilenameBase(baseId, LayoutValidator.MAX_ID_LENGTH)
            .ifEmpty { DEFAULT_BLANK_ID_BASE }
        if (sanitizedBase !in existingIds &&
            !BuiltinLayouts.isPreset(sanitizedBase) &&
            FileLayoutStore.isSafeLayoutId(sanitizedBase)
        ) {
            return sanitizedBase
        }
        for (n in 2..9999) {
            val suffix = "_$n"
            val maxBase = (LayoutValidator.MAX_ID_LENGTH - suffix.length).coerceAtLeast(1)
            val candidate = "${sanitizedBase.take(maxBase).trimEnd('_', '.', '-')}$suffix"
            if (candidate !in existingIds &&
                !BuiltinLayouts.isPreset(candidate) &&
                FileLayoutStore.isSafeLayoutId(candidate)
            ) {
                return candidate
            }
        }
        return "${sanitizedBase.take(LayoutValidator.MAX_ID_LENGTH - 5)}_copy"
    }

    fun nextUniqueName(baseName: String, existingNamesLower: Set<String>): String {
        val trimmed = baseName.trim().ifEmpty { DEFAULT_BLANK_NAME }
        if (trimmed.lowercase() !in existingNamesLower) {
            return trimmed.take(LayoutValidator.MAX_NAME_LENGTH).trimEnd()
        }
        for (n in 2..9999) {
            val suffix = " ($n)"
            val maxBase = (LayoutValidator.MAX_NAME_LENGTH - suffix.length).coerceAtLeast(1)
            val candidate = "${trimmed.take(maxBase).trimEnd()}$suffix"
            if (candidate.lowercase() !in existingNamesLower) {
                return candidate
            }
        }
        return "${trimmed.take(LayoutValidator.MAX_NAME_LENGTH - 7).trimEnd()} (copy)"
    }

    fun createAndSaveBlank(
        store: ILayoutStore,
        requestedName: String? = null,
        presets: List<LayoutDocument> = BuiltinLayouts.ALL,
    ): LayoutSaveResult {
        val existingUser = store.listUserLayouts()
        if (existingUser.size >= FileLayoutStore.MAX_USER_LAYOUTS) {
            return LayoutSaveResult.Failure(FileLayoutStore.MAX_USER_LAYOUTS_MESSAGE)
        }
        val existingIds = (presets + existingUser).mapTo(HashSet()) { it.id }
        val existingNamesLower = (presets + existingUser).mapTo(HashSet()) { it.name.trim().lowercase() }
        val resolvedName = resolveRequestedName(requestedName, DEFAULT_BLANK_NAME, existingNamesLower)
            ?: return LayoutSaveResult.Failure(validateCustomName(requestedName.orEmpty(), existingNamesLower)!!)
        val newId = nextUniqueId(DEFAULT_BLANK_ID_BASE, existingIds)
        val doc = LayoutDocument(
            schemaVersion = LayoutDocument.CURRENT_SCHEMA_VERSION,
            id = newId,
            name = resolvedName,
            description = "Blank custom layout",
            widgets = emptyList(),
        )
        return store.save(doc)
    }

    fun duplicateAndSave(
        source: LayoutDocument,
        store: ILayoutStore,
        requestedName: String? = null,
        presets: List<LayoutDocument> = BuiltinLayouts.ALL,
    ): LayoutSaveResult {
        val existingUser = store.listUserLayouts()
        if (existingUser.size >= FileLayoutStore.MAX_USER_LAYOUTS) {
            return LayoutSaveResult.Failure(FileLayoutStore.MAX_USER_LAYOUTS_MESSAGE)
        }
        val existingIds = (presets + existingUser).mapTo(HashSet()) { it.id }
        val existingNamesLower = (presets + existingUser).mapTo(HashSet()) { it.name.trim().lowercase() }
        val resolvedName = resolveRequestedName(requestedName, source.name, existingNamesLower)
            ?: return LayoutSaveResult.Failure(validateCustomName(requestedName.orEmpty(), existingNamesLower)!!)
        val newId = nextUniqueId(source.id, existingIds)
        val copy = source.copy(id = newId, name = resolvedName)
        return store.save(copy)
    }

    fun validateCustomName(
        rawName: String,
        existingNamesLower: Set<String>,
        allowCurrentLower: String? = null,
    ): String? {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) {
            return "Layout name cannot be blank."
        }
        if (trimmed.length > LayoutValidator.MAX_NAME_LENGTH) {
            return "Layout name must be at most ${LayoutValidator.MAX_NAME_LENGTH} characters."
        }
        if (rawName.any { ch ->
                Character.isISOControl(ch) || Character.getType(ch) == Character.FORMAT.toInt()
            }
        ) {
            return "Layout name must not contain control or invisible format characters."
        }
        val lower = trimmed.lowercase()
        if (lower != allowCurrentLower && lower in existingNamesLower) {
            return "A layout named \"$trimmed\" already exists."
        }
        return null
    }

    private fun resolveRequestedName(
        requestedName: String?,
        defaultBaseName: String,
        existingNamesLower: Set<String>,
    ): String? {
        val trimmed = requestedName?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return nextUniqueName(defaultBaseName, existingNamesLower)
        }
        return if (validateCustomName(requestedName!!, existingNamesLower) == null) trimmed else null
    }
}
