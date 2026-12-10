package io.github.adyan5786.phantompad.core.session

import com.stonygrey.torann.HandshakeReadResult
import com.stonygrey.torann.HandshakeState
import com.stonygrey.torann.HandshakeWriteResult
import com.stonygrey.torann.KeyPair
import com.stonygrey.torann.TorannException
import com.stonygrey.torann.Transport
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.FrameReaderPayloads
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.HsMsgPayload
import io.github.adyan5786.phantompad.core.protocol.HsPattern
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MutableHeaderResult
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange
import io.github.adyan5786.phantompad.core.protocol.ReliablePrefix
import java.security.GeneralSecurityException
import java.security.SecureRandom

private val EMPTY_PAYLOAD = ByteArray(0)
private val sessionRandom = SecureRandom()

class HandshakeWriteMessageResult(
    var msgIndex: Int = 0,
    var noiseBytes: ByteArray = EMPTY_PAYLOAD,
    var error: ProtocolErrorCode = ProtocolErrorCode.NONE,
)

class HandshakeFrameReadResult(
    var reliable: ReliablePrefix? = null,
    var error: ProtocolErrorCode = ProtocolErrorCode.NONE,
)

internal fun createPairingInitiatorSession(
    localStatic: KeyPair,
    sessionId: Long,
    prologue: ByteArray,
): SecureSession {
    val sid = if (sessionId == 0L) nextNonZeroSessionId() else (sessionId and 0xFFFF_FFFFL)
    val hs = SecureSession.xxProtocol.createHandshake(initiator = true, prologue = prologue, localStatic = localStatic)
    return SecureSession(HsPattern.XX, isInitiator = true, handshake = hs, initialSessionId = sid, peerStaticValidator = null)
}

internal fun createPairingResponderSession(
    localStatic: KeyPair,
    peerStaticValidator: PeerStaticValidator?,
    prologue: ByteArray,
): SecureSession {
    val hs = SecureSession.xxProtocol.createHandshake(initiator = false, prologue = prologue, localStatic = localStatic)
    return SecureSession(HsPattern.XX, isInitiator = false, handshake = hs, initialSessionId = 0L, peerStaticValidator = peerStaticValidator)
}

internal fun createReconnectInitiatorSession(
    localStatic: KeyPair,
    remoteStaticPublicKey: ByteArray,
    prologue: ByteArray,
    versionRange: ProtocolVersionRange? = null,
): SecureSession {
    require(remoteStaticPublicKey.size == SecureSession.STATIC_KEY_SIZE) {
        "Remote static public key must be 32 bytes."
    }
    if (versionRange != null) {
        require(versionRange.isValid) { "Invalid protocol version range." }
    }
    val hs = SecureSession.ikProtocol.createHandshake(
        initiator = true,
        prologue = prologue,
        localStatic = localStatic,
        remoteStatic = remoteStaticPublicKey.copyOf(),
    )
    return SecureSession(HsPattern.IK, isInitiator = true, handshake = hs, initialSessionId = 0L, peerStaticValidator = null, localVersionRange = versionRange)
}

internal fun createReconnectResponderSession(
    localStatic: KeyPair,
    peerStaticValidator: PeerStaticValidator?,
    sessionId: Long,
    prologue: ByteArray,
    versionRange: ProtocolVersionRange? = null,
): SecureSession {
    if (versionRange != null) {
        require(versionRange.isValid) { "Invalid protocol version range." }
    }
    val sid = if (sessionId == 0L) nextNonZeroSessionId() else (sessionId and 0xFFFF_FFFFL)
    val hs = SecureSession.ikProtocol.createHandshake(initiator = false, prologue = prologue, localStatic = localStatic)
    return SecureSession(HsPattern.IK, isInitiator = false, handshake = hs, initialSessionId = sid, peerStaticValidator = peerStaticValidator, localVersionRange = versionRange)
}

internal fun createReconnectResponderExpectedSession(
    localStatic: KeyPair,
    expectedRemoteStaticPublicKey: ByteArray,
    sessionId: Long,
    prologue: ByteArray,
    versionRange: ProtocolVersionRange? = null,
): SecureSession {
    require(expectedRemoteStaticPublicKey.size == SecureSession.STATIC_KEY_SIZE) {
        "Expected remote static public key must be 32 bytes."
    }
    val expectedCopy = expectedRemoteStaticPublicKey.copyOf()
    return createReconnectResponderSession(
        localStatic = localStatic,
        peerStaticValidator = { peerKey -> peerKey.contentEquals(expectedCopy) },
        sessionId = sessionId,
        prologue = prologue,
        versionRange = versionRange,
    )
}

fun SecureSession.tryWriteHandshakeMessage(outResult: HandshakeWriteMessageResult): Boolean {
    outResult.msgIndex = 0
    outResult.noiseBytes = EMPTY_PAYLOAD
    outResult.error = ProtocolErrorCode.NONE

    synchronized(hsGate) {
        val hs = handshake
        if (disposed || failed || established || !isMyTurn || hs == null) {
            outResult.error = ProtocolErrorCode.INVALID_SESSION
            return false
        }

        val currentIdx = msgIndex
        val isFinal = currentIdx == expectedMessages - 1
        val localRange = localVersionRange
        val payload = if (pattern == HsPattern.IK && localRange != null) {
            if (!isFinal) {
                byteArrayOf(localRange.minVersion.toByte(), localRange.maxVersion.toByte())
            } else {
                ByteArray(SecureSession.VERSIONED_SESSION_ID_PAYLOAD_SIZE).also {
                    writeSessionIdLE(it, internalSessionId)
                    it[4] = internalNegotiatedVersion.toByte()
                    it[5] = localRange.minVersion.toByte()
                    it[6] = localRange.maxVersion.toByte()
                }
            }
        } else if (isFinal) {
            ByteArray(SecureSession.SESSION_ID_PAYLOAD_SIZE).also { writeSessionIdLE(it, internalSessionId) }
        } else {
            EMPTY_PAYLOAD
        }

        val writeRes: HandshakeWriteResult = try {
            hs.writeMessage(payload)
        } catch (ex: TorannException.AuthenticationFailed) {
            failLocked()
            outResult.error = ProtocolErrorCode.AUTH_FAILED
            return false
        } catch (ex: GeneralSecurityException) {
            failLocked()
            outResult.error = ProtocolErrorCode.AUTH_FAILED
            return false
        } catch (ex: Exception) {
            if (ex is TorannException || ex is IllegalArgumentException || ex is IllegalStateException) {
                failLocked()
                outResult.error = ProtocolErrorCode.MALFORMED_FRAME
                return false
            }
            throw ex
        }

        if (writeRes.message.size > ProtocolConstants.MAX_HS_MSG_NOISE_BYTES) {
            writeRes.transport?.close()
            failLocked()
            outResult.error = ProtocolErrorCode.MALFORMED_FRAME
            return false
        }

        msgIndex++
        isMyTurn = false
        outResult.msgIndex = currentIdx
        outResult.noiseBytes = writeRes.message

        val tx = writeRes.transport
        if (tx != null) {
            completeHandshakeLocked(writeRes.handshakeHash!!, tx, internalSessionId)
        }

        outResult.error = ProtocolErrorCode.NONE
        return true
    }
}

fun SecureSession.tryReadHandshakeMessage(
    pattern: HsPattern,
    msgIndex: Int,
    noiseBytes: ByteArray,
): ProtocolErrorCode {
    synchronized(hsGate) {
        val hs = handshake
        if (disposed || failed || established || isMyTurn || hs == null) {
            return ProtocolErrorCode.INVALID_SESSION
        }

        if (pattern != this.pattern || msgIndex != this.msgIndex || noiseBytes.size > ProtocolConstants.MAX_HS_MSG_NOISE_BYTES) {
            return ProtocolErrorCode.MALFORMED_FRAME
        }

        val readRes: HandshakeReadResult = try {
            hs.readMessage(noiseBytes)
        } catch (_: TorannException.AuthenticationFailed) {
            failLocked()
            return ProtocolErrorCode.AUTH_FAILED
        } catch (_: GeneralSecurityException) {
            failLocked()
            return ProtocolErrorCode.AUTH_FAILED
        } catch (ex: Exception) {
            if (ex is TorannException || ex is IllegalArgumentException || ex is IllegalStateException) {
                failLocked()
                return ProtocolErrorCode.MALFORMED_FRAME
            }
            throw ex
        }

        val remoteStatic = hs.remoteStaticPublicKey
        if (remoteStatic != null && internalRemoteStaticPublicKey == null) {
            internalRemoteStaticPublicKey = remoteStatic
            val validator = peerStaticValidator
            if (validator != null && !validator.validate(remoteStatic)) {
                readRes.transport?.close()
                failLocked()
                return ProtocolErrorCode.AUTH_FAILED
            }
        }

        val tx = readRes.transport
        val localRange = localVersionRange
        if (tx != null) {
            val negotiatedSessionId: Long
            if (pattern == HsPattern.IK && localRange != null) {
                if (readRes.payload.size != SecureSession.VERSIONED_SESSION_ID_PAYLOAD_SIZE) {
                    tx.close()
                    failLocked()
                    return ProtocolErrorCode.MALFORMED_FRAME
                }
                negotiatedSessionId = readSessionIdLE(readRes.payload)
                val selectedVersion = readRes.payload[4].toInt() and 0xFF
                val peerRange = ProtocolVersionRange(
                    readRes.payload[5].toInt() and 0xFF,
                    readRes.payload[6].toInt() and 0xFF,
                )
                internalPeerVersionRange = peerRange
                if (!peerRange.isValid ||
                    selectedVersion == 0 ||
                    selectedVersion !in localRange.minVersion..localRange.maxVersion ||
                    selectedVersion !in peerRange.minVersion..peerRange.maxVersion
                ) {
                    tx.close()
                    failLocked()
                    return ProtocolErrorCode.UNSUPPORTED_VERSION
                }
                internalNegotiatedVersion = selectedVersion
            } else {
                if (readRes.payload.size != SecureSession.SESSION_ID_PAYLOAD_SIZE) {
                    tx.close()
                    failLocked()
                    return ProtocolErrorCode.MALFORMED_FRAME
                }
                negotiatedSessionId = readSessionIdLE(readRes.payload)
                if (internalNegotiatedVersion == 0) {
                    internalNegotiatedVersion = ProtocolConstants.VERSION_1
                }
            }

            if (negotiatedSessionId == 0L) {
                tx.close()
                failLocked()
                return ProtocolErrorCode.INVALID_SESSION
            }

            this.msgIndex++
            isMyTurn = false
            completeHandshakeLocked(readRes.handshakeHash!!, tx, negotiatedSessionId)
        } else {
            if (pattern == HsPattern.IK && localRange != null) {
                if (readRes.payload.size != SecureSession.VERSION_RANGE_PAYLOAD_SIZE) {
                    failLocked()
                    return ProtocolErrorCode.MALFORMED_FRAME
                }
                val peerRange = ProtocolVersionRange(
                    readRes.payload[0].toInt() and 0xFF,
                    readRes.payload[1].toInt() and 0xFF,
                )
                if (!peerRange.isValid) {
                    failLocked()
                    return ProtocolErrorCode.MALFORMED_FRAME
                }
                internalPeerVersionRange = peerRange
                val selected = localRange.negotiate(peerRange)
                if (selected == null) {
                    failLocked()
                    return ProtocolErrorCode.UNSUPPORTED_VERSION
                }
                internalNegotiatedVersion = selected
            } else if (readRes.payload.isNotEmpty()) {
                failLocked()
                return ProtocolErrorCode.MALFORMED_FRAME
            }

            this.msgIndex++
            isMyTurn = true
        }

        return ProtocolErrorCode.NONE
    }
}

fun SecureSession.tryWriteHandshakeFrame(
    reliable: ReliablePrefix,
    frameCounter: Long,
    destination: ByteArray,
    destOffset: Int = 0,
    outResult: MutableSessionResult,
): Boolean {
    outResult.reset()
    val msgRes = HandshakeWriteMessageResult()
    if (!tryWriteHandshakeMessage(msgRes)) {
        outResult.error = msgRes.error
        return false
    }

    val header = FrameHeader(ProtocolConstants.VERSION_1, MessageType.HS_MSG, FrameFlags.RELIABLE, 0L, frameCounter)
    val written = FrameWriter.tryWriteHsMsg(
        destination,
        destOffset,
        header,
        reliable,
        HsMsgPayload(pattern, msgRes.msgIndex, msgRes.noiseBytes),
    )
    if (written < 0) {
        outResult.error = ProtocolErrorCode.MALFORMED_FRAME
        return false
    }

    outResult.bytesWritten = written
    outResult.error = ProtocolErrorCode.NONE
    return true
}

fun SecureSession.tryReadHandshakeFrame(
    frame: ByteArray,
    offset: Int = 0,
    length: Int = frame.size - offset,
    outResult: HandshakeFrameReadResult,
): Boolean {
    outResult.reliable = null
    val headerResult = MutableHeaderResult()
    val headerErr = FrameReader.tryReadHeader(frame, offset, length, headerResult)
    if (headerErr != ProtocolErrorCode.NONE) {
        outResult.error = headerErr
        return false
    }

    val header = headerResult.header
    if (header.typeCode != MessageType.HS_MSG.code ||
        (header.flags and FrameFlags.ENCRYPTED) != 0 ||
        header.sessionId != 0L
    ) {
        outResult.error = ProtocolErrorCode.MALFORMED_FRAME
        return false
    }

    val unwrapErr = FrameReader.tryUnwrapReliable(frame, headerResult)
    if (unwrapErr != ProtocolErrorCode.NONE) {
        outResult.error = unwrapErr
        return false
    }

    val hsMsgRes = FrameReaderPayloads.tryReadHsMsg(frame, headerResult.bodyOffset, headerResult.bodyLength)
    if (!hsMsgRes.isOk) {
        outResult.error = hsMsgRes.error
        return false
    }

    outResult.reliable = headerResult.reliable.toImmutable()
    val hsMsg = hsMsgRes.value!!
    val err = tryReadHandshakeMessage(hsMsg.hsPattern, hsMsg.msgIndex, hsMsg.noiseBytes)
    outResult.error = err
    return err == ProtocolErrorCode.NONE
}

internal fun SecureSession.setFixedEphemeralForTesting(ephemeralPrivateKey: ByteArray) {
    synchronized(hsGate) {
        val hs = handshake ?: error("Handshake is not active.")
        val field = HandshakeState::class.java.getDeclaredField("fixedEphemeral")
        field.isAccessible = true
        field.set(hs, ephemeralPrivateKey.copyOf())
    }
}

private fun SecureSession.completeHandshakeLocked(handshakeHash: ByteArray, tx: Transport, sid: Long) {
    if (pattern == HsPattern.IK) {
        val rs = handshake?.remoteStaticPublicKey
        if (rs != null && internalRemoteStaticPublicKey == null) {
            internalRemoteStaticPublicKey = rs
        }
    }

    if (internalNegotiatedVersion == 0) {
        internalNegotiatedVersion = ProtocolConstants.VERSION_1
    }
    internalSessionId = sid
    internalHandshakeHash = handshakeHash
    transport = tx
    sendCipher = SecureSession.getSendCipher(tx)
    recvCipher = SecureSession.getReceiveCipher(tx)
    established = true
    handshake?.close()
    handshake = null
}

private fun SecureSession.failLocked() {
    failed = true
    established = false
    handshake?.close()
    handshake = null
}

private fun nextNonZeroSessionId(): Long {
    val bytes = ByteArray(4)
    sessionRandom.nextBytes(bytes)
    val id = readSessionIdLE(bytes)
    return if (id == 0L) 1L else id
}

private fun writeSessionIdLE(buf: ByteArray, value: Long) {
    buf[0] = value.toByte()
    buf[1] = (value ushr 8).toByte()
    buf[2] = (value ushr 16).toByte()
    buf[3] = (value ushr 24).toByte()
}

private fun readSessionIdLE(buf: ByteArray): Long =
    (buf[0].toLong() and 0xFFL) or
        ((buf[1].toLong() and 0xFFL) shl 8) or
        ((buf[2].toLong() and 0xFFL) shl 16) or
        ((buf[3].toLong() and 0xFFL) shl 24)
