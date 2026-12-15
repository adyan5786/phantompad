package io.github.adyan5786.phantompad.core.motion

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

interface IGyroBiasStore {
    fun load(deviceId: String): GyroBias?
    fun save(deviceId: String, bias: GyroBias): Boolean
    fun clear(deviceId: String): Boolean
}

/**
 * Non-throwing, size-capped line codec for per-device [GyroBias] records.
 * Format: `v1\n<deviceId>\t<bx>\t<by>\t<bz>\t<calibratedAtMs>\n`
 */
object GyroBiasCodec {
    const val MAX_FILE_BYTES: Int = 16 * 1024
    private const val HEADER = "v1"

    fun decodeAll(bytes: ByteArray): Map<String, GyroBias> {
        if (bytes.isEmpty() || bytes.size > MAX_FILE_BYTES) return emptyMap()
        val text = try {
            String(bytes, StandardCharsets.UTF_8)
        } catch (_: Exception) {
            return emptyMap()
        }
        val lines = text.split('\n')
        if (lines.isEmpty() || lines[0].trim() != HEADER) return emptyMap()

        val result = LinkedHashMap<String, GyroBias>()
        for (i in 1 until lines.size) {
            val line = lines[i].trim()
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size != 5) return emptyMap()
            val deviceId = sanitizeDeviceId(parts[0]) ?: return emptyMap()
            val bx = parts[1].toFloatOrNull() ?: return emptyMap()
            val by = parts[2].toFloatOrNull() ?: return emptyMap()
            val bz = parts[3].toFloatOrNull() ?: return emptyMap()
            val ts = parts[4].toLongOrNull() ?: return emptyMap()
            if (!bx.isFinite() || !by.isFinite() || !bz.isFinite() || ts < 0L) return emptyMap()
            result[deviceId] = GyroBias(bx = bx, by = by, bz = bz, calibratedAtMs = ts)
        }
        return result
    }

    fun encodeAll(records: Map<String, GyroBias>): ByteArray? {
        val sb = StringBuilder(256)
        sb.append(HEADER).append('\n')
        for ((rawId, bias) in records) {
            val id = sanitizeDeviceId(rawId) ?: continue
            if (!bias.bx.isFinite() || !bias.by.isFinite() || !bias.bz.isFinite()) continue
            sb.append(id).append('\t')
                .append(bias.bx).append('\t')
                .append(bias.by).append('\t')
                .append(bias.bz).append('\t')
                .append(bias.calibratedAtMs.coerceAtLeast(0L))
                .append('\n')
        }
        val bytes = sb.toString().toByteArray(StandardCharsets.UTF_8)
        return if (bytes.size <= MAX_FILE_BYTES) bytes else null
    }

    fun sanitizeDeviceId(deviceId: String): String? {
        val clean = buildString(deviceId.length) {
            for (ch in deviceId.trim()) {
                if (ch != '\t' && ch != '\n' && ch != '\r') {
                    append(ch)
                }
            }
        }
        return clean.takeIf { it.isNotEmpty() && it.length <= 256 }
    }
}

/**
 * Atomic file-backed per-device [IGyroBiasStore].
 */
class FileGyroBiasStore(
    private val file: File,
) : IGyroBiasStore {

    private val lock = Any()

    override fun load(deviceId: String): GyroBias? {
        val id = GyroBiasCodec.sanitizeDeviceId(deviceId) ?: return null
        synchronized(lock) {
            return readAllLocked()[id]
        }
    }

    override fun save(deviceId: String, bias: GyroBias): Boolean {
        val id = GyroBiasCodec.sanitizeDeviceId(deviceId) ?: return false
        synchronized(lock) {
            val map = LinkedHashMap(readAllLocked())
            map[id] = bias
            val encoded = GyroBiasCodec.encodeAll(map) ?: return false
            return writeAtomicLocked(encoded)
        }
    }

    override fun clear(deviceId: String): Boolean {
        val id = GyroBiasCodec.sanitizeDeviceId(deviceId) ?: return false
        synchronized(lock) {
            val map = LinkedHashMap(readAllLocked())
            if (map.remove(id) == null) return true
            val encoded = GyroBiasCodec.encodeAll(map) ?: return false
            return writeAtomicLocked(encoded)
        }
    }

    private fun readAllLocked(): Map<String, GyroBias> {
        if (!file.isFile) return emptyMap()
        val len = file.length()
        if (len <= 0L || len > GyroBiasCodec.MAX_FILE_BYTES) return emptyMap()
        val bytes = try {
            file.readBytes()
        } catch (_: Exception) {
            return emptyMap()
        }
        return GyroBiasCodec.decodeAll(bytes)
    }

    private fun writeAtomicLocked(bytes: ByteArray): Boolean {
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return false
        }
        val tmp = File(parent ?: file.absoluteFile.parentFile, "${file.name}.tmp")
        return try {
            tmp.writeBytes(bytes)
            try {
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            true
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }
}
