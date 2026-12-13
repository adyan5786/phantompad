package io.github.adyan5786.phantompad.trust

import io.github.adyan5786.phantompad.core.discovery.HostIdHash
import io.github.adyan5786.phantompad.core.session.EndReason
import io.github.adyan5786.phantompad.core.session.SecureSession
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import io.github.adyan5786.phantompad.core.trust.LinkKind
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32

internal data class EncodedIdentityRecord(
    val publicKey: ByteArray,
    val wrappedPrivateKey: ByteArray,
)

internal object KeyStoreBinaryCodec {
    private val IDENTITY_MAGIC = byteArrayOf('P'.code.toByte(), 'P'.code.toByte(), 'I'.code.toByte(), 'D'.code.toByte())
    private val HOSTS_MAGIC = byteArrayOf('P'.code.toByte(), 'P'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte())
    private const val FORMAT_VERSION: Byte = 1
    private const val HOSTS_FORMAT_VERSION_V2: Byte = 2
    private const val HOSTS_FORMAT_VERSION: Byte = 3
    private const val LEGACY_TRANSPORT_COUNT = 3
    private const val MAX_WRAPPED_KEY_BYTES = 4096
    private const val MAX_HOST_COUNT = 1024
    private const val MAX_STRING_BYTES = 4096
    private const val CRC_SIZE = 4

    fun encodeIdentity(publicKey: ByteArray, wrappedPrivateKey: ByteArray): ByteArray {
        require(publicKey.size == SecureSession.STATIC_KEY_SIZE)
        require(wrappedPrivateKey.isNotEmpty() && wrappedPrivateKey.size <= MAX_WRAPPED_KEY_BYTES)

        val out = ByteArrayOutputStream(IDENTITY_MAGIC.size + 1 + publicKey.size + 4 + wrappedPrivateKey.size + CRC_SIZE)
        out.write(IDENTITY_MAGIC)
        out.write(FORMAT_VERSION.toInt())
        out.write(publicKey)
        writeIntBE(out, wrappedPrivateKey.size)
        out.write(wrappedPrivateKey)
        appendCrc32(out)
        return out.toByteArray()
    }

    fun decodeIdentity(data: ByteArray): EncodedIdentityRecord? {
        val minLen = IDENTITY_MAGIC.size + 1 + SecureSession.STATIC_KEY_SIZE + 4 + CRC_SIZE
        if (data.size < minLen || !verifyCrc32(data)) return null

        val reader = ByteReader(data, data.size - CRC_SIZE)
        if (!reader.expectMagic(IDENTITY_MAGIC) || reader.readByte() != FORMAT_VERSION) return null

        val publicKey = reader.readBytes(SecureSession.STATIC_KEY_SIZE) ?: return null
        val wrappedLen = reader.readIntBE() ?: return null
        if (wrappedLen <= 0 || wrappedLen > MAX_WRAPPED_KEY_BYTES || wrappedLen > reader.remaining()) return null

        val wrapped = reader.readBytes(wrappedLen) ?: return null
        if (reader.remaining() != 0) return null

        return EncodedIdentityRecord(publicKey, wrapped)
    }

    fun encodeHosts(hosts: List<PairedHostRecord>): ByteArray {
        require(hosts.size <= MAX_HOST_COUNT)
        for (host in hosts) {
            require(host.publicKey.size == SecureSession.STATIC_KEY_SIZE) {
                "publicKey must be ${SecureSession.STATIC_KEY_SIZE} bytes"
            }
            require(host.hostId == HostIdHash.hexFromPublicKey(host.publicKey)) {
                "hostId must equal HostIdHash.hexFromPublicKey(publicKey)"
            }
        }
        val out = ByteArrayOutputStream(64 + hosts.size * 96)
        out.write(HOSTS_MAGIC)
        out.write(HOSTS_FORMAT_VERSION.toInt())
        writeIntBE(out, hosts.size)

        for (host in hosts) {
            writeUtf8(out, host.hostId)
            writeUtf8(out, host.name)
            out.write(host.publicKey)
            val hints = LinkKind.entries.filter { !host.lastAddresses[it].isNullOrBlank() }
            out.write(hints.size)
            for (kind in hints) {
                out.write(kind.code)
                writeUtf8(out, host.lastAddresses.getValue(kind))
            }
            val endReason = host.lastEndReason
            if (endReason != null) {
                out.write(1)
                out.write(endReason.code)
            } else {
                out.write(0)
                out.write(0)
            }
            out.write(if (host.revoked) 1 else 0)
        }

        appendCrc32(out)
        return out.toByteArray()
    }

    fun decodeHosts(data: ByteArray): List<PairedHostRecord>? {
        val minLen = HOSTS_MAGIC.size + 1 + 4 + CRC_SIZE
        if (data.size < minLen || !verifyCrc32(data)) return null

        val reader = ByteReader(data, data.size - CRC_SIZE)
        if (!reader.expectMagic(HOSTS_MAGIC)) return null
        val version = reader.readByte() ?: return null
        if (version != FORMAT_VERSION && version != HOSTS_FORMAT_VERSION_V2 && version != HOSTS_FORMAT_VERSION) return null
        val legacy = version == FORMAT_VERSION

        val count = reader.readIntBE() ?: return null
        if (count < 0 || count > MAX_HOST_COUNT) return null

        val hosts = ArrayList<PairedHostRecord>(count)
        val seenIds = HashSet<String>(count)

        for (i in 0 until count) {
            val storedId = reader.readUtf8() ?: return null
            if (storedId.isBlank()) return null

            val name = reader.readUtf8() ?: return null
            val publicKey = reader.readBytes(SecureSession.STATIC_KEY_SIZE) ?: return null
            val hostId = HostIdHash.hexFromPublicKey(publicKey)
            if (!legacy && storedId != hostId) return null
            if (!seenIds.add(hostId)) return null

            val hints = if (legacy) readLegacyHint(reader) else readHints(reader)
            hints ?: return null

            val hasEndReason = reader.readUnsignedByte() ?: return null
            val endReasonCode = reader.readUnsignedByte() ?: return null
            val endReason = when (hasEndReason) {
                0 -> null
                1 -> EndReason.fromCode(endReasonCode) ?: return null
                else -> return null
            }

            val revokedByte = reader.readUnsignedByte() ?: return null
            val revoked = when (revokedByte) {
                0 -> false
                1 -> true
                else -> return null
            }

            hosts.add(PairedHostRecord(hostId, name, publicKey, hints, endReason, revoked))
        }

        if (reader.remaining() != 0) return null
        return hosts
    }

    /** v1 stored one transport ordinal (UNKNOWN, UDP, BLUETOOTH) and one address; keep it as a WIFI hint. */
    private fun readLegacyHint(reader: ByteReader): Map<LinkKind, String>? {
        val transportOrd = reader.readUnsignedByte() ?: return null
        if (transportOrd >= LEGACY_TRANSPORT_COUNT) return null
        val address = reader.readUtf8() ?: return null
        return if (address.isBlank()) emptyMap() else mapOf(LinkKind.WIFI to address)
    }

    private fun readHints(reader: ByteReader): Map<LinkKind, String>? {
        val hintCount = reader.readUnsignedByte() ?: return null
        if (hintCount > LinkKind.entries.size) return null
        val hints = LinkedHashMap<LinkKind, String>()
        for (k in 0 until hintCount) {
            val kindCode = reader.readUnsignedByte() ?: return null
            val kind = LinkKind.fromCode(kindCode) ?: return null
            val address = reader.readUtf8() ?: return null
            if (hints.put(kind, address) != null) return null
        }
        return hints
    }
    private fun writeUtf8(out: ByteArrayOutputStream, value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= MAX_STRING_BYTES) { "String exceeds $MAX_STRING_BYTES UTF-8 bytes" }
        out.write((bytes.size ushr 8) and 0xFF)
        out.write(bytes.size and 0xFF)
        out.write(bytes)
    }

    private fun writeIntBE(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun appendCrc32(out: ByteArrayOutputStream) {
        val body = out.toByteArray()
        val crc = CRC32().apply { update(body, 0, body.size) }.value.toInt()
        writeIntBE(out, crc)
    }

    private fun verifyCrc32(data: ByteArray): Boolean {
        if (data.size < CRC_SIZE) return false
        val bodyLen = data.size - CRC_SIZE
        val actual = CRC32().apply { update(data, 0, bodyLen) }.value.toInt()
        val expected = ((data[bodyLen].toInt() and 0xFF) shl 24) or
            ((data[bodyLen + 1].toInt() and 0xFF) shl 16) or
            ((data[bodyLen + 2].toInt() and 0xFF) shl 8) or
            (data[bodyLen + 3].toInt() and 0xFF)
        return actual == expected
    }

    private class ByteReader(private val buf: ByteArray, private val limit: Int) {
        private var pos = 0

        fun remaining(): Int = limit - pos

        fun expectMagic(magic: ByteArray): Boolean {
            if (remaining() < magic.size) return false
            for (i in magic.indices) {
                if (buf[pos + i] != magic[i]) return false
            }
            pos += magic.size
            return true
        }

        fun readByte(): Byte? {
            if (remaining() < 1) return null
            return buf[pos++]
        }

        fun readUnsignedByte(): Int? = readByte()?.let { it.toInt() and 0xFF }

        fun readIntBE(): Int? {
            if (remaining() < 4) return null
            val v = ((buf[pos].toInt() and 0xFF) shl 24) or
                ((buf[pos + 1].toInt() and 0xFF) shl 16) or
                ((buf[pos + 2].toInt() and 0xFF) shl 8) or
                (buf[pos + 3].toInt() and 0xFF)
            pos += 4
            return v
        }

        fun readBytes(len: Int): ByteArray? {
            if (len < 0 || remaining() < len) return null
            val out = buf.copyOfRange(pos, pos + len)
            pos += len
            return out
        }

        fun readUtf8(): String? {
            if (remaining() < 2) return null
            val len = ((buf[pos].toInt() and 0xFF) shl 8) or (buf[pos + 1].toInt() and 0xFF)
            pos += 2
            if (len > MAX_STRING_BYTES || remaining() < len) return null
            val str = String(buf, pos, len, StandardCharsets.UTF_8)
            pos += len
            return str
        }
    }
}
