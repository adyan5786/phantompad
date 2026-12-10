package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.protocol.LayoutPayload
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

enum class PairingOp(val code: Int) {
    HELLO_NAME(1),
    CONFIRM(2),
    COMMIT(3);

    companion object {
        fun fromCode(code: Int): PairingOp? = entries.firstOrNull { it.code == code }
    }
}

data class DecodedPairingOp(
    val op: PairingOp,
    val name: String = "",
)

object PairingCodec {
    const val PAIRING_LAYOUT_HASH: Long = 0x50414952L // "PAIR"
    const val MAX_ENCODED_BYTES: Int = 2 + ProtocolConstants.MAX_HOST_NAME_BYTES

    fun encodeHelloName(name: String): ByteArray {
        val utf8 = truncateUtf8(name, ProtocolConstants.MAX_HOST_NAME_BYTES)
        val out = ByteArray(2 + utf8.size)
        out[0] = PairingOp.HELLO_NAME.code.toByte()
        out[1] = utf8.size.toByte()
        if (utf8.isNotEmpty()) {
            System.arraycopy(utf8, 0, out, 2, utf8.size)
        }
        return out
    }

    fun encodeOp(op: PairingOp): ByteArray {
        require(op == PairingOp.CONFIRM || op == PairingOp.COMMIT) {
            "encodeOp only supports CONFIRM or COMMIT: $op"
        }
        return byteArrayOf(op.code.toByte())
    }

    fun tryDecode(layout: LayoutPayload): DecodedPairingOp? {
        if (layout.layoutHash != PAIRING_LAYOUT_HASH ||
            layout.chunkIndex != 0 ||
            layout.totalChunks != 1
        ) {
            return null
        }

        val data = layout.chunkData
        if (data.isEmpty()) return null
        val op = PairingOp.fromCode(data[0].toInt() and 0xFF) ?: return null
        return when (op) {
            PairingOp.HELLO_NAME -> {
                if (data.size < 2) return null
                val nameLen = data[1].toInt() and 0xFF
                if (nameLen > ProtocolConstants.MAX_HOST_NAME_BYTES || data.size != 2 + nameLen) {
                    return null
                }
                val name = if (nameLen == 0) "" else decodeStrictUtf8(data, 2, nameLen) ?: return null
                DecodedPairingOp(PairingOp.HELLO_NAME, name)
            }
            PairingOp.CONFIRM, PairingOp.COMMIT -> {
                if (data.size != 1) null else DecodedPairingOp(op)
            }
        }
    }

    private fun truncateUtf8(value: String, maxBytes: Int): ByteArray {
        val full = value.toByteArray(Charsets.UTF_8)
        if (full.size <= maxBytes) return full
        var len = maxBytes
        while (len > 0 && (full[len].toInt() and 0xC0) == 0x80) {
            len--
        }
        return full.copyOf(len)
    }

    private fun decodeStrictUtf8(buf: ByteArray, offset: Int, length: Int): String? {
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(buf, offset, length)).toString()
        } catch (_: Exception) {
            null
        }
    }
}
