package io.github.adyan5786.phantompad.core.layout

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

enum class ImportConflictStrategy {
    RENAME,
    REPLACE,
    FAIL,
}

sealed class LayoutImportResult {
    data class Success(
        val document: LayoutDocument,
        val renamedFromName: String? = null,
        val renamedFromId: String? = null,
        val replacedExisting: Boolean = false,
        val warnings: List<String> = emptyList(),
    ) : LayoutImportResult()

    data class Failure(val message: String) : LayoutImportResult()
}

/**
 * Pure export/import helpers for `.phantomlayout` JSON files.
 * Validates fully before saving, bounds stream reads before buffering, and resolves
 * ID/name collisions against built-in presets and existing user layouts.
 */
object LayoutTransfer {
    const val LAYOUT_FILE_EXTENSION: String = ".phantomlayout"
    const val LAYOUT_MIME_TYPE: String = "application/json"
    const val MAX_EXPORT_FILENAME_BASE_LENGTH: Int = 48

    fun exportBytes(
        document: LayoutDocument,
        codec: LayoutCodec = LayoutCodec(),
    ): LayoutEncodeResult = codec.encode(document)

    fun suggestedExportFilename(document: LayoutDocument): String {
        val base = sanitizeFilenameBase(document.name)
            .ifEmpty { sanitizeFilenameBase(document.id) }
            .ifEmpty { "layout" }
        return "$base$LAYOUT_FILE_EXTENSION"
    }

    fun sanitizeFilenameBase(
        raw: String,
        maxLength: Int = MAX_EXPORT_FILENAME_BASE_LENGTH,
    ): String {
        if (maxLength <= 0 || raw.isEmpty()) return ""
        val sb = StringBuilder(minOf(raw.length, maxLength))
        var prevUnderscore = true
        for (c in raw.lowercase(java.util.Locale.ROOT)) {
            if (c in 'a'..'z' || c in '0'..'9') {
                sb.append(c)
                prevUnderscore = false
            } else if (!prevUnderscore) {
                sb.append('_')
                prevUnderscore = true
            }
            if (sb.length >= maxLength) break
        }
        return sb.toString().trim('_')
    }

    /**
     * Reads at most [maxBytes] bytes from [input]. Returns null if the stream exceeds [maxBytes].
     */
    @Throws(IOException::class)
    fun readBounded(
        input: InputStream,
        maxBytes: Int = LayoutCodec.MAX_FILE_BYTES,
    ): ByteArray? {
        val out = ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buffer = ByteArray(4096)
        var total = 0
        while (true) {
            val remaining = maxBytes - total
            val toRead = if (remaining > 0) minOf(buffer.size, remaining) else 1
            val read = input.read(buffer, 0, toRead)
            if (read == -1) break
            if (remaining <= 0) return null
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    fun importBytes(
        bytes: ByteArray,
        store: ILayoutStore,
        conflictStrategy: ImportConflictStrategy = ImportConflictStrategy.RENAME,
        codec: LayoutCodec = LayoutCodec(),
        presets: List<LayoutDocument> = BuiltinLayouts.ALL,
    ): LayoutImportResult {
        if (bytes.isEmpty()) {
            return LayoutImportResult.Failure("Layout file is empty.")
        }
        if (bytes.size > LayoutCodec.MAX_FILE_BYTES) {
            return LayoutImportResult.Failure(
                "Layout file size ${bytes.size} bytes exceeds maximum of ${LayoutCodec.MAX_FILE_BYTES} bytes (256 KiB).",
            )
        }

        val decoded = when (val result = codec.decode(bytes)) {
            is LayoutDecodeResult.Failure -> return LayoutImportResult.Failure(result.message)
            is LayoutDecodeResult.Success -> result
        }

        val incoming = decoded.document
        if (!FileLayoutStore.isSafeLayoutId(incoming.id)) {
            return LayoutImportResult.Failure("Invalid layout id '${incoming.id}'.")
        }

        val presetIds = presets.mapTo(HashSet()) { it.id }
        val existingUser = store.listUserLayouts()
        val existingUserIds = existingUser.mapTo(HashSet()) { it.id }
        val existingNamesLower = (presets + existingUser).mapTo(HashSet()) { it.name.trim().lowercase() }

        val idConflictsPreset = incoming.id in presetIds
        val idConflictsUser = incoming.id in existingUserIds
        val nameConflicts = incoming.name.trim().lowercase() in existingNamesLower

        var resolvedId = incoming.id
        var resolvedName = incoming.name.trim()
        var replaced = false

        when (conflictStrategy) {
            ImportConflictStrategy.FAIL -> {
                if (idConflictsPreset || idConflictsUser) {
                    return LayoutImportResult.Failure("A layout with id '${incoming.id}' already exists.")
                }
                if (nameConflicts) {
                    return LayoutImportResult.Failure("A layout named '${resolvedName}' already exists.")
                }
            }
            ImportConflictStrategy.REPLACE -> {
                if (idConflictsPreset) {
                    return LayoutImportResult.Failure("Cannot replace built-in preset '${incoming.id}'.")
                }
                if (idConflictsUser) {
                    replaced = true
                    val otherNamesLower = (presets + existingUser.filter { it.id != incoming.id })
                        .mapTo(HashSet()) { it.name.trim().lowercase() }
                    if (resolvedName.lowercase() in otherNamesLower) {
                        resolvedName = uniqueName(resolvedName, otherNamesLower)
                    }
                } else if (nameConflicts) {
                    resolvedName = uniqueName(resolvedName, existingNamesLower)
                }
            }
            ImportConflictStrategy.RENAME -> {
                if (idConflictsPreset || idConflictsUser) {
                    resolvedId = uniqueId(incoming.id, presetIds + existingUserIds)
                }
                if (nameConflicts) {
                    resolvedName = uniqueName(resolvedName, existingNamesLower)
                }
            }
        }

        val finalDoc = incoming.copy(id = resolvedId, name = resolvedName)
        return when (val saved = store.save(finalDoc)) {
            is LayoutSaveResult.Failure -> LayoutImportResult.Failure(saved.message)
            is LayoutSaveResult.Success -> LayoutImportResult.Success(
                document = saved.document,
                renamedFromName = if (resolvedName != incoming.name.trim()) incoming.name.trim() else null,
                renamedFromId = if (resolvedId != incoming.id) incoming.id else null,
                replacedExisting = replaced,
                warnings = decoded.warnings,
            )
        }
    }

    private fun uniqueId(baseId: String, existingIds: Set<String>): String {
        for (n in 2..9999) {
            val suffix = "_$n"
            val maxBase = (LayoutValidator.MAX_ID_LENGTH - suffix.length).coerceAtLeast(1)
            val candidate = "${baseId.take(maxBase)}$suffix"
            if (candidate !in existingIds && FileLayoutStore.isSafeLayoutId(candidate)) {
                return candidate
            }
        }
        return "${baseId.take(LayoutValidator.MAX_ID_LENGTH - 5)}_copy"
    }

    private fun uniqueName(baseName: String, existingNamesLower: Set<String>): String {
        for (n in 2..9999) {
            val suffix = " ($n)"
            val maxBase = (LayoutValidator.MAX_NAME_LENGTH - suffix.length).coerceAtLeast(1)
            val candidate = "${baseName.take(maxBase).trimEnd()}$suffix"
            if (candidate.lowercase() !in existingNamesLower) {
                return candidate
            }
        }
        return "${baseName.take(LayoutValidator.MAX_NAME_LENGTH - 7).trimEnd()} (copy)"
    }
}
