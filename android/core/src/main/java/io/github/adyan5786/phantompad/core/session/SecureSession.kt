package io.github.adyan5786.phantompad.core.session

import com.stonygrey.torann.HandshakeState
import com.stonygrey.torann.KeyPair
import com.stonygrey.torann.NoiseProtocol
import com.stonygrey.torann.TorannException
import com.stonygrey.torann.Transport
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.HsPattern
import io.github.adyan5786.phantompad.core.protocol.MutableHeaderResult
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.security.GeneralSecurityException

fun interface PeerStaticValidator {
    fun validate(remoteStaticPublicKey: ByteArray): Boolean
}

class SecureSession internal constructor(
    val pattern: HsPattern,
    val isInitiator: Boolean,
    internal var handshake: HandshakeState?,
    initialSessionId: Long,
    internal val peerStaticValidator: PeerStaticValidator?,
    internal val localVersionRange: ProtocolVersionRange? = null,
) : ISession {
    internal val hsGate = Any()
    private val sendGate = Any()
    private val recvGate = Any()

    internal val expectedMessages: Int = if (pattern == HsPattern.XX) 3 else 2
    internal var internalSessionId: Long = initialSessionId
    internal var transport: Transport? = null
    internal var sendCipher: Any? = null
    internal var recvCipher: Any? = null
    internal var internalHandshakeHash: ByteArray? = null
    internal var internalRemoteStaticPublicKey: ByteArray? = null
    internal var internalPeerVersionRange: ProtocolVersionRange? = null
    internal var internalNegotiatedVersion: Int = 0
    private val replayWindow = ReplayWindow()
    private var lastTxCounter: Long = 0L
    internal var msgIndex: Int = 0
    internal var isMyTurn: Boolean = isInitiator
    internal var established: Boolean = false
    internal var failed: Boolean = false
    private var counterExhausted: Boolean = false
    internal var disposed: Boolean = false

    private val sendHeaderResult = MutableHeaderResult()
    private val recvHeaderResult = MutableHeaderResult()
    private val sendAad = ByteArray(ProtocolConstants.HEADER_SIZE)
    private val recvAad = ByteArray(ProtocolConstants.HEADER_SIZE)

    override val sessionId: Long
        get() = synchronized(hsGate) { if (established) internalSessionId else 0L }

    override val isEstablished: Boolean
        get() = synchronized(hsGate) { established && !disposed }

    val isFailed: Boolean
        get() = synchronized(hsGate) { failed }

    val isCounterExhausted: Boolean
        get() = synchronized(sendGate) { counterExhausted }

    val nextMsgIndex: Int
        get() = synchronized(hsGate) { msgIndex }

    val handshakeHash: ByteArray
        get() = synchronized(hsGate) { internalHandshakeHash?.copyOf() ?: EMPTY_BYTES }

    val remoteStaticPublicKey: ByteArray
        get() = synchronized(hsGate) { internalRemoteStaticPublicKey?.copyOf() ?: EMPTY_BYTES }

    val negotiatedVersion: Int
        get() = synchronized(hsGate) { internalNegotiatedVersion }

    val peerVersionRange: ProtocolVersionRange?
        get() = synchronized(hsGate) { internalPeerVersionRange }

    val comparisonCode: String?
        get() = synchronized(hsGate) {
            val hash = internalHandshakeHash
            if (pattern == HsPattern.XX && hash != null && hash.size == HANDSHAKE_HASH_SIZE) {
                deriveComparisonCode(hash)
            } else {
                null
            }
        }

    override fun encrypt(
        plaintextFrame: ByteArray,
        plainOffset: Int,
        plainLength: Int,
        encryptedFrame: ByteArray,
        encOffset: Int,
        outResult: MutableSessionResult,
    ): Boolean {
        outResult.reset()

        synchronized(sendGate) {
            val headerErr = FrameReader.tryReadHeader(plaintextFrame, plainOffset, plainLength, sendHeaderResult)
            if (headerErr != ProtocolErrorCode.NONE) {
                outResult.error = headerErr
                return false
            }

            val header = sendHeaderResult.header
            if ((header.flags and FrameFlags.ENCRYPTED) != 0 ||
                plainLength > ProtocolConstants.MAX_FRAME_SIZE - ProtocolConstants.AEAD_TAG_SIZE ||
                !hasRange(encryptedFrame, encOffset, plainLength + ProtocolConstants.AEAD_TAG_SIZE)
            ) {
                outResult.error = ProtocolErrorCode.MALFORMED_FRAME
                return false
            }

            val cipher = sendCipher
            if (disposed || !established || cipher == null) {
                outResult.error = ProtocolErrorCode.INVALID_SESSION
                return false
            }

            if (header.sessionId != 0L && header.sessionId != internalSessionId) {
                outResult.error = ProtocolErrorCode.INVALID_SESSION
                return false
            }

            var counter = header.counter
            if (counter == 0L) {
                if (lastTxCounter.toULong() >= ULong.MAX_VALUE - 1uL) {
                    counterExhausted = true
                    outResult.error = ProtocolErrorCode.REPLAY_DETECTED
                    return false
                }
                counter = (lastTxCounter.toULong() + 1uL).toLong()
            } else if (counter == -1L || counter.toULong() <= lastTxCounter.toULong()) {
                if (counter == -1L) {
                    counterExhausted = true
                }
                outResult.error = ProtocolErrorCode.REPLAY_DETECTED
                return false
            }

            System.arraycopy(plaintextFrame, plainOffset, sendAad, 0, ProtocolConstants.HEADER_SIZE)
            sendAad[4] = ((sendAad[4].toInt() and ProtocolConstants.VALID_FLAGS_MASK) or FrameFlags.ENCRYPTED).toByte()
            writeU32LE(sendAad, 5, internalSessionId)
            writeU64LE(sendAad, 9, counter)
            System.arraycopy(sendAad, 0, encryptedFrame, encOffset, ProtocolConstants.HEADER_SIZE)

            val payloadLen = plainLength - ProtocolConstants.HEADER_SIZE
            val payload = ByteArray(payloadLen)
            System.arraycopy(plaintextFrame, plainOffset + ProtocolConstants.HEADER_SIZE, payload, 0, payloadLen)

            setCipherNonce(cipher, counter)
            val ct = cipherEncryptWithAd(cipher, sendAad, payload)
            System.arraycopy(ct, 0, encryptedFrame, encOffset + ProtocolConstants.HEADER_SIZE, ct.size)

            lastTxCounter = counter
            if (lastTxCounter.toULong() >= ULong.MAX_VALUE - 1uL) {
                counterExhausted = true
            }

            outResult.bytesWritten = ProtocolConstants.HEADER_SIZE + ct.size
            outResult.error = ProtocolErrorCode.NONE
            return true
        }
    }

    override fun tryDecrypt(
        encryptedFrame: ByteArray,
        encOffset: Int,
        encLength: Int,
        plaintextFrame: ByteArray,
        plainOffset: Int,
        outResult: MutableSessionResult,
    ): Boolean {
        outResult.reset()

        val headerErr = FrameReader.tryReadEncryptedHeader(encryptedFrame, encOffset, encLength, recvHeaderResult)
        if (headerErr != ProtocolErrorCode.NONE) {
            outResult.error = headerErr
            return false
        }

        val header = recvHeaderResult.header
        if (header.counter == -1L) {
            outResult.error = ProtocolErrorCode.REPLAY_DETECTED
            return false
        }

        val expectedPlainLen = ProtocolConstants.HEADER_SIZE + recvHeaderResult.cipherLength
        if (!hasRange(plaintextFrame, plainOffset, expectedPlainLen)) {
            outResult.error = ProtocolErrorCode.MALFORMED_FRAME
            return false
        }

        synchronized(recvGate) {
            val cipher = recvCipher
            if (disposed || !established || cipher == null) {
                outResult.error = ProtocolErrorCode.INVALID_SESSION
                return false
            }

            if (header.sessionId != internalSessionId) {
                outResult.error = ProtocolErrorCode.INVALID_SESSION
                return false
            }

            if (!replayWindow.canAccept(header.counter)) {
                outResult.error = ProtocolErrorCode.REPLAY_DETECTED
                return false
            }

            System.arraycopy(encryptedFrame, encOffset, recvAad, 0, ProtocolConstants.HEADER_SIZE)
            val ctLen = encLength - ProtocolConstants.HEADER_SIZE
            val ciphertextWithTag = ByteArray(ctLen)
            System.arraycopy(encryptedFrame, encOffset + ProtocolConstants.HEADER_SIZE, ciphertextWithTag, 0, ctLen)

            val pt = try {
                setCipherNonce(cipher, header.counter)
                cipherDecryptWithAd(cipher, recvAad, ciphertextWithTag)
            } catch (_: TorannException.AuthenticationFailed) {
                outResult.error = ProtocolErrorCode.AUTH_FAILED
                return false
            } catch (_: GeneralSecurityException) {
                outResult.error = ProtocolErrorCode.AUTH_FAILED
                return false
            } catch (_: TorannException) {
                outResult.error = ProtocolErrorCode.MALFORMED_FRAME
                return false
            } catch (_: IllegalArgumentException) {
                outResult.error = ProtocolErrorCode.MALFORMED_FRAME
                return false
            } catch (_: IllegalStateException) {
                outResult.error = ProtocolErrorCode.MALFORMED_FRAME
                return false
            }

            replayWindow.markAccepted(header.counter)
            System.arraycopy(recvAad, 0, plaintextFrame, plainOffset, ProtocolConstants.HEADER_SIZE)
            plaintextFrame[plainOffset + 4] =
                (plaintextFrame[plainOffset + 4].toInt() and FrameFlags.ENCRYPTED.inv()).toByte()
            System.arraycopy(pt, 0, plaintextFrame, plainOffset + ProtocolConstants.HEADER_SIZE, pt.size)

            outResult.bytesWritten = ProtocolConstants.HEADER_SIZE + pt.size
            outResult.error = ProtocolErrorCode.NONE
            return true
        }
    }

    override fun close() {
        val hs: HandshakeState?
        val tx: Transport?
        synchronized(hsGate) {
            if (disposed) return
            disposed = true
            established = false
            hs = handshake
            handshake = null
            tx = transport
            transport = null
            sendCipher = null
            recvCipher = null
            internalHandshakeHash?.fill(0)
            internalHandshakeHash = null
        }

        synchronized(sendGate) { sendCipher = null }
        synchronized(recvGate) { recvCipher = null }

        hs?.close()
        tx?.close()
    }

    internal fun setTxCounterForTesting(lastSentCounter: Long) {
        synchronized(sendGate) {
            lastTxCounter = lastSentCounter
            counterExhausted = lastSentCounter.toULong() >= ULong.MAX_VALUE - 1uL
        }
    }

    companion object {
        const val XX_PROTOCOL_NAME = "Noise_XX_25519_ChaChaPoly_SHA256"
        const val IK_PROTOCOL_NAME = "Noise_IK_25519_ChaChaPoly_SHA256"
        const val STATIC_KEY_SIZE = 32
        const val HANDSHAKE_HASH_SIZE = 32
        const val SESSION_ID_PAYLOAD_SIZE = 4
        const val VERSION_RANGE_PAYLOAD_SIZE = 2
        const val VERSIONED_SESSION_ID_PAYLOAD_SIZE = 7

        private val EMPTY_BYTES = ByteArray(0)
        internal val xxProtocol: NoiseProtocol = NoiseProtocol.parse(XX_PROTOCOL_NAME)
        internal val ikProtocol: NoiseProtocol = NoiseProtocol.parse(IK_PROTOCOL_NAME)

        private val sendStateField: Field = Transport::class.java.getDeclaredField("sendState").apply {
            isAccessible = true
        }
        private val receiveStateField: Field = Transport::class.java.getDeclaredField("receiveState").apply {
            isAccessible = true
        }

        private val cipherStateClass: Class<*> = Class.forName("com.stonygrey.torann.CipherState")
        private val setNonceMethod: Method =
            cipherStateClass.getMethod("setNonce-VKZWuLQ", Long::class.javaPrimitiveType).apply { isAccessible = true }
        private val encryptWithAdMethod: Method =
            cipherStateClass.getMethod("encryptWithAd", ByteArray::class.java, ByteArray::class.java).apply { isAccessible = true }
        private val decryptWithAdMethod: Method =
            cipherStateClass.getMethod("decryptWithAd", ByteArray::class.java, ByteArray::class.java).apply { isAccessible = true }

        internal fun getSendCipher(transport: Transport): Any = sendStateField.get(transport)
        internal fun getReceiveCipher(transport: Transport): Any = receiveStateField.get(transport)

        private fun setCipherNonce(cipher: Any, nonce: Long) {
            try {
                setNonceMethod.invoke(cipher, nonce)
            } catch (ex: InvocationTargetException) {
                throw ex.cause ?: ex
            }
        }

        private fun cipherEncryptWithAd(cipher: Any, ad: ByteArray, plaintext: ByteArray): ByteArray {
            return try {
                encryptWithAdMethod.invoke(cipher, ad, plaintext) as ByteArray
            } catch (ex: InvocationTargetException) {
                throw ex.cause ?: ex
            }
        }

        private fun cipherDecryptWithAd(cipher: Any, ad: ByteArray, ciphertext: ByteArray): ByteArray {
            return try {
                decryptWithAdMethod.invoke(cipher, ad, ciphertext) as ByteArray
            } catch (ex: InvocationTargetException) {
                throw ex.cause ?: ex
            }
        }

        fun generateStaticKeyPair(): KeyPair = xxProtocol.generateKeyPair()

        fun createStaticKeyPair(privateKey: ByteArray): KeyPair = xxProtocol.createKeyPair(privateKey)

        fun deriveComparisonCode(handshakeHash: ByteArray): String {
            require(handshakeHash.size >= 4) { "Handshake hash must be at least 4 bytes." }
            val value = readU32LE(handshakeHash, 0)
            return (value % 1_000_000L).toString().padStart(6, '0')
        }

        fun createPairingInitiator(
            localStatic: KeyPair,
            sessionId: Long = 0L,
            prologue: ByteArray = EMPTY_BYTES,
        ): SecureSession = createPairingInitiatorSession(localStatic, sessionId, prologue)

        fun createPairingResponder(
            localStatic: KeyPair,
            peerStaticValidator: PeerStaticValidator? = null,
            prologue: ByteArray = EMPTY_BYTES,
        ): SecureSession = createPairingResponderSession(localStatic, peerStaticValidator, prologue)

        fun createReconnectInitiator(
            localStatic: KeyPair,
            remoteStaticPublicKey: ByteArray,
            prologue: ByteArray = EMPTY_BYTES,
            versionRange: ProtocolVersionRange? = null,
        ): SecureSession = createReconnectInitiatorSession(localStatic, remoteStaticPublicKey, prologue, versionRange)

        fun createReconnectResponder(
            localStatic: KeyPair,
            peerStaticValidator: PeerStaticValidator? = null,
            sessionId: Long = 0L,
            prologue: ByteArray = EMPTY_BYTES,
            versionRange: ProtocolVersionRange? = null,
        ): SecureSession = createReconnectResponderSession(localStatic, peerStaticValidator, sessionId, prologue, versionRange)

        fun createReconnectResponder(
            localStatic: KeyPair,
            expectedRemoteStaticPublicKey: ByteArray,
            sessionId: Long = 0L,
            prologue: ByteArray = EMPTY_BYTES,
            versionRange: ProtocolVersionRange? = null,
        ): SecureSession = createReconnectResponderExpectedSession(
            localStatic,
            expectedRemoteStaticPublicKey,
            sessionId,
            prologue,
            versionRange,
        )

        private fun hasRange(buf: ByteArray, offset: Int, length: Int): Boolean =
            offset >= 0 && length >= 0 && offset <= buf.size - length

        private fun readU32LE(buf: ByteArray, offset: Int): Long =
            (buf[offset].toLong() and 0xFFL) or
                ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
                ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
                ((buf[offset + 3].toLong() and 0xFFL) shl 24)

        private fun writeU32LE(buf: ByteArray, offset: Int, value: Long) {
            buf[offset] = value.toByte()
            buf[offset + 1] = (value ushr 8).toByte()
            buf[offset + 2] = (value ushr 16).toByte()
            buf[offset + 3] = (value ushr 24).toByte()
        }

        private fun writeU64LE(buf: ByteArray, offset: Int, value: Long) {
            buf[offset] = value.toByte()
            buf[offset + 1] = (value ushr 8).toByte()
            buf[offset + 2] = (value ushr 16).toByte()
            buf[offset + 3] = (value ushr 24).toByte()
            buf[offset + 4] = (value ushr 32).toByte()
            buf[offset + 5] = (value ushr 40).toByte()
            buf[offset + 6] = (value ushr 48).toByte()
            buf[offset + 7] = (value ushr 56).toByte()
        }
    }
}
