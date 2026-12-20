package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.protocol.decodeStrictUtf8
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull

sealed class LayoutDecodeResult {
    data class Success(
        val document: LayoutDocument,
        val warnings: List<String> = emptyList(),
    ) : LayoutDecodeResult()

    data class Failure(
        val message: String,
    ) : LayoutDecodeResult()
}

sealed class LayoutEncodeResult {
    data class Success(
        val json: String,
        val warnings: List<String> = emptyList(),
    ) : LayoutEncodeResult()

    data class Failure(
        val message: String,
    ) : LayoutEncodeResult()
}

/**
 * Non-throwing JSON codec for [LayoutDocument] with size limit enforcement,
 * unknown-field tolerance, schema version checks, migration, and validation.
 */
class LayoutCodec(
    private val migrator: LayoutMigrator = LayoutMigrator(),
) {
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        classDiscriminator = "kind"
    }

    fun decode(bytes: ByteArray): LayoutDecodeResult {
        if (bytes.size > MAX_FILE_BYTES) {
            return LayoutDecodeResult.Failure(
                "Layout file size ${bytes.size} bytes exceeds maximum of $MAX_FILE_BYTES bytes (256 KiB).",
            )
        }
        val text = decodeStrictUtf8(bytes, 0, bytes.size)
            ?: return LayoutDecodeResult.Failure("Malformed layout JSON: invalid UTF-8 byte sequence.")
        return decode(text)
    }

    fun decode(jsonText: String): LayoutDecodeResult {
        val byteLen = jsonText.encodeToByteArray().size
        if (byteLen > MAX_FILE_BYTES) {
            return LayoutDecodeResult.Failure(
                "Layout file size $byteLen bytes exceeds maximum of $MAX_FILE_BYTES bytes (256 KiB).",
            )
        }
        val text = if (jsonText.startsWith('\uFEFF')) jsonText.substring(1) else jsonText

        if (!checkJsonDepth(text, MAX_JSON_DEPTH)) {
            return LayoutDecodeResult.Failure(
                "Malformed layout JSON: nesting depth exceeds maximum of $MAX_JSON_DEPTH.",
            )
        }

        val rootElement = try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            return LayoutDecodeResult.Failure("Malformed layout JSON: ${e.message ?: "parse error"}")
        } catch (e: IllegalArgumentException) {
            return LayoutDecodeResult.Failure("Malformed layout JSON: ${e.message ?: "invalid input"}")
        } catch (e: IllegalStateException) {
            return LayoutDecodeResult.Failure("Malformed layout JSON: ${e.message ?: "invalid state"}")
        } catch (e: NumberFormatException) {
            return LayoutDecodeResult.Failure("Malformed layout JSON: ${e.message ?: "invalid number"}")
        }

        val rootObject = rootElement as? JsonObject
            ?: return LayoutDecodeResult.Failure("Layout JSON root must be an object.")

        val versionPrimitive = rootObject["schemaVersion"] as? JsonPrimitive
            ?: return LayoutDecodeResult.Failure("Missing required integer field 'schemaVersion'.")
        val schemaVersion = versionPrimitive.intOrNull
            ?: return LayoutDecodeResult.Failure("Field 'schemaVersion' must be an integer.")

        val migratedObject = when (val mig = migrator.migrate(rootObject, schemaVersion)) {
            is MigrationResult.Failure -> return LayoutDecodeResult.Failure(mig.message)
            is MigrationResult.Success -> mig.json
        }

        val document = try {
            json.decodeFromJsonElement<LayoutDocument>(migratedObject)
        } catch (e: SerializationException) {
            return LayoutDecodeResult.Failure("Invalid layout structure: ${e.message ?: "decode error"}")
        } catch (e: IllegalArgumentException) {
            return LayoutDecodeResult.Failure("Invalid layout structure: ${e.message ?: "decode error"}")
        } catch (e: IllegalStateException) {
            return LayoutDecodeResult.Failure("Invalid layout structure: ${e.message ?: "invalid state"}")
        } catch (e: NumberFormatException) {
            return LayoutDecodeResult.Failure("Invalid layout structure: ${e.message ?: "invalid number"}")
        }

        val validation = LayoutValidator.validate(document)
        if (!validation.isValid) {
            return LayoutDecodeResult.Failure(validation.errors.joinToString(separator = "; "))
        }

        return LayoutDecodeResult.Success(document = document, warnings = validation.warnings)
    }

    fun encode(document: LayoutDocument): LayoutEncodeResult {
        val validation = LayoutValidator.validate(document)
        if (!validation.isValid) {
            return LayoutEncodeResult.Failure(validation.errors.joinToString(separator = "; "))
        }

        val encoded = try {
            json.encodeToString(LayoutDocument.serializer(), document)
        } catch (e: SerializationException) {
            return LayoutEncodeResult.Failure("Failed to encode layout: ${e.message ?: "encode error"}")
        }

        val byteLen = encoded.encodeToByteArray().size
        if (byteLen > MAX_FILE_BYTES) {
            return LayoutEncodeResult.Failure(
                "Encoded layout size $byteLen bytes exceeds maximum of $MAX_FILE_BYTES bytes (256 KiB).",
            )
        }

        return LayoutEncodeResult.Success(json = encoded, warnings = validation.warnings)
    }

    companion object {
        const val MAX_FILE_BYTES: Int = 256 * 1024
        const val MAX_JSON_DEPTH: Int = 64

        /**
         * Non-allocating pre-scan to reject deeply nested JSON before recursive parsing.
         * Respects string literals and backslash escapes.
         */
        internal fun checkJsonDepth(text: String, maxDepth: Int = MAX_JSON_DEPTH): Boolean {
            var depth = 0
            var inString = false
            var escaped = false
            for (i in 0 until text.length) {
                val c = text[i]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        inString = false
                    }
                    continue
                }
                when (c) {
                    '"' -> inString = true
                    '{', '[' -> {
                        depth++
                        if (depth > maxDepth) return false
                    }
                    '}', ']' -> {
                        depth--
                        if (depth < 0) return false
                    }
                }
            }
            return true
        }
    }
}
