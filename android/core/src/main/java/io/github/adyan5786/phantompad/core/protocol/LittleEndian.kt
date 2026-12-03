package io.github.adyan5786.phantompad.core.protocol

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

internal fun hasRange(buf: ByteArray, offset: Int, length: Int): Boolean =
    offset >= 0 && length >= 0 && offset <= buf.size - length

internal fun readU8(buf: ByteArray, offset: Int): Int = buf[offset].toInt() and 0xFF

internal fun readU16LE(buf: ByteArray, offset: Int): Int =
    (buf[offset].toInt() and 0xFF) or
        ((buf[offset + 1].toInt() and 0xFF) shl 8)

internal fun readI16LE(buf: ByteArray, offset: Int): Short =
    readU16LE(buf, offset).toShort()

internal fun readU32LE(buf: ByteArray, offset: Int): Long =
    (buf[offset].toLong() and 0xFFL) or
        ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
        ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
        ((buf[offset + 3].toLong() and 0xFFL) shl 24)

internal fun readI64LE(buf: ByteArray, offset: Int): Long =
    (buf[offset].toLong() and 0xFFL) or
        ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
        ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
        ((buf[offset + 3].toLong() and 0xFFL) shl 24) or
        ((buf[offset + 4].toLong() and 0xFFL) shl 32) or
        ((buf[offset + 5].toLong() and 0xFFL) shl 40) or
        ((buf[offset + 6].toLong() and 0xFFL) shl 48) or
        ((buf[offset + 7].toLong() and 0xFFL) shl 56)

internal fun writeU8(buf: ByteArray, offset: Int, value: Int) {
    buf[offset] = value.toByte()
}

internal fun writeU16LE(buf: ByteArray, offset: Int, value: Int) {
    buf[offset] = value.toByte()
    buf[offset + 1] = (value ushr 8).toByte()
}

internal fun writeI16LE(buf: ByteArray, offset: Int, value: Short) {
    writeU16LE(buf, offset, value.toInt())
}

internal fun writeU32LE(buf: ByteArray, offset: Int, value: Long) {
    buf[offset] = value.toByte()
    buf[offset + 1] = (value ushr 8).toByte()
    buf[offset + 2] = (value ushr 16).toByte()
    buf[offset + 3] = (value ushr 24).toByte()
}

internal fun writeU64LE(buf: ByteArray, offset: Int, value: Long) {
    buf[offset] = value.toByte()
    buf[offset + 1] = (value ushr 8).toByte()
    buf[offset + 2] = (value ushr 16).toByte()
    buf[offset + 3] = (value ushr 24).toByte()
    buf[offset + 4] = (value ushr 32).toByte()
    buf[offset + 5] = (value ushr 40).toByte()
    buf[offset + 6] = (value ushr 48).toByte()
    buf[offset + 7] = (value ushr 56).toByte()
}

internal fun decodeStrictUtf8(buf: ByteArray, offset: Int, length: Int): String? {
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
        decoder.decode(ByteBuffer.wrap(buf, offset, length)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
