package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode

class MutableSessionResult(
    var bytesWritten: Int = 0,
    var error: ProtocolErrorCode = ProtocolErrorCode.NONE,
) {
    fun reset() {
        bytesWritten = 0
        error = ProtocolErrorCode.NONE
    }
}

interface ISession : AutoCloseable {
    val sessionId: Long
    val isEstablished: Boolean

    fun encrypt(
        plaintextFrame: ByteArray,
        plainOffset: Int,
        plainLength: Int,
        encryptedFrame: ByteArray,
        encOffset: Int,
        outResult: MutableSessionResult,
    ): Boolean

    fun tryDecrypt(
        encryptedFrame: ByteArray,
        encOffset: Int,
        encLength: Int,
        plaintextFrame: ByteArray,
        plainOffset: Int,
        outResult: MutableSessionResult,
    ): Boolean

    fun encrypt(
        plaintextFrame: ByteArray,
        encryptedFrame: ByteArray,
        outResult: MutableSessionResult,
    ): Boolean = encrypt(plaintextFrame, 0, plaintextFrame.size, encryptedFrame, 0, outResult)

    fun tryDecrypt(
        encryptedFrame: ByteArray,
        plaintextFrame: ByteArray,
        outResult: MutableSessionResult,
    ): Boolean = tryDecrypt(encryptedFrame, 0, encryptedFrame.size, plaintextFrame, 0, outResult)
}
