package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.pad.PadButtons
import java.lang.management.ManagementFactory
import io.github.adyan5786.phantompad.core.pad.PadState
import io.github.adyan5786.phantompad.core.protocol.AckPayload
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.JsonVal
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MutableFrameHeader
import io.github.adyan5786.phantompad.core.protocol.MutableStatePayload
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange
import io.github.adyan5786.phantompad.core.protocol.ReliablePrefix
import io.github.adyan5786.phantompad.core.protocol.StatePayload
import io.github.adyan5786.phantompad.core.protocol.TestVectors
import io.github.adyan5786.phantompad.core.protocol.asArr
import io.github.adyan5786.phantompad.core.protocol.asObj
import io.github.adyan5786.phantompad.core.protocol.int
import io.github.adyan5786.phantompad.core.protocol.str
import io.github.adyan5786.phantompad.core.protocol.u32
import io.github.adyan5786.phantompad.core.protocol.u64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SecureSessionTests {

    @Test
    fun handshake_XX_pairingSuccess_derivesMatchingHashAnd6DigitCode_andEncryptsBidirectionally() {
        SecureSession.generateStaticKeyPair().use { phoneStatic ->
            SecureSession.generateStaticKeyPair().use { hostStatic ->
                SecureSession.createPairingInitiator(phoneStatic, sessionId = 0x11223344L).use { phone ->
                    SecureSession.createPairingResponder(hostStatic).use { host ->
                        completeHandshake(phone, host)

                        assertTrue(phone.isEstablished)
                        assertTrue(host.isEstablished)
                        assertEquals(0x11223344L, phone.sessionId)
                        assertEquals(0x11223344L, host.sessionId)
                        assertEquals(32, phone.handshakeHash.size)
                        assertArrayEquals(phone.handshakeHash, host.handshakeHash)
                        assertNotNull(phone.comparisonCode)
                        assertEquals(6, phone.comparisonCode!!.length)
                        assertEquals(phone.comparisonCode, host.comparisonCode)
                        assertArrayEquals(hostStatic.publicKey, phone.remoteStaticPublicKey)
                        assertArrayEquals(phoneStatic.publicKey, host.remoteStaticPublicKey)

                        assertRoundTripStateAndAck(phone, host)
                    }
                }
            }
        }
    }

    @Test
    fun handshake_IK_reconnectSuccess_carriesSessionIdAndEncryptsBidirectionally() {
        SecureSession.generateStaticKeyPair().use { phoneStatic ->
            SecureSession.generateStaticKeyPair().use { hostStatic ->
                SecureSession.createReconnectInitiator(phoneStatic, hostStatic.publicKey).use { phone ->
                    SecureSession.createReconnectResponder(
                        hostStatic,
                        expectedRemoteStaticPublicKey = phoneStatic.publicKey,
                        sessionId = 0xAABBCCDDL,
                    ).use { host ->
                        completeHandshake(phone, host)

                        assertTrue(phone.isEstablished)
                        assertTrue(host.isEstablished)
                        assertEquals(0xAABBCCDDL, phone.sessionId)
                        assertEquals(0xAABBCCDDL, host.sessionId)
                        assertNull(phone.comparisonCode)
                        assertNull(host.comparisonCode)
                        assertArrayEquals(phone.handshakeHash, host.handshakeHash)
                        assertArrayEquals(phoneStatic.publicKey, host.remoteStaticPublicKey)

                        assertRoundTripStateAndAck(phone, host)
                    }
                }
            }
        }
    }

    @Test
    fun handshake_IK_versionNegotiation_selectsHighestOverlap_andRejectsMismatch() {
        SecureSession.generateStaticKeyPair().use { phoneStatic ->
            SecureSession.generateStaticKeyPair().use { hostStatic ->
                SecureSession.createReconnectInitiator(
                    phoneStatic,
                    hostStatic.publicKey,
                    versionRange = ProtocolVersionRange(1, 2),
                ).use { phone ->
                    SecureSession.createReconnectResponder(
                        hostStatic,
                        expectedRemoteStaticPublicKey = phoneStatic.publicKey,
                        sessionId = 0x55667788L,
                        versionRange = ProtocolVersionRange(1, 1),
                    ).use { host ->
                        completeHandshake(phone, host)
                        assertEquals(1, phone.negotiatedVersion)
                        assertEquals(1, host.negotiatedVersion)
                    }
                }

                SecureSession.createReconnectInitiator(
                    phoneStatic,
                    hostStatic.publicKey,
                    versionRange = ProtocolVersionRange(2, 3),
                ).use { v2Phone ->
                    SecureSession.createReconnectResponder(
                        hostStatic,
                        expectedRemoteStaticPublicKey = phoneStatic.publicKey,
                        sessionId = 12L,
                        versionRange = ProtocolVersionRange(1, 1),
                    ).use { v1Host ->
                        val frame = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val sRes = MutableSessionResult()
                        val rRes = HandshakeFrameReadResult()
                        assertTrue(v2Phone.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, frame, 0, sRes))
                        assertFalse(v1Host.tryReadHandshakeFrame(frame, 0, sRes.bytesWritten, rRes))
                        assertEquals(ProtocolErrorCode.UNSUPPORTED_VERSION, rRes.error)
                        assertEquals(ProtocolVersionRange(2, 3), v1Host.peerVersionRange)
                    }
                }
            }
        }
    }

    @Test
    fun noiseHandshakeVector_reproducesXxAndIkAndTransportBytesExactly() {
        val root = TestVectors.readJsonFile("noise-handshake.json")
        val keys = root.getValue("keys").asObj()

        val iPriv = TestVectors.hexToBytes(keys.str("initiatorStaticPrivateHex"))
        val rPriv = TestVectors.hexToBytes(keys.str("responderStaticPrivateHex"))
        val iEph = TestVectors.hexToBytes(keys.str("initiatorEphemeralPrivateHex"))
        val rEph = TestVectors.hexToBytes(keys.str("responderEphemeralPrivateHex"))

        SecureSession.createStaticKeyPair(iPriv).use { iKp ->
            SecureSession.createStaticKeyPair(rPriv).use { rKp ->
                assertEquals(keys.str("initiatorStaticPublicHex"), toHex(iKp.publicKey))
                assertEquals(keys.str("responderStaticPublicHex"), toHex(rKp.publicKey))

                val xx = root.getValue("xx").asObj()
                val xxSid = xx.u32("sessionId")
                SecureSession.createPairingInitiator(iKp, xxSid).use { xxI ->
                    SecureSession.createPairingResponder(rKp).use { xxR ->
                        xxI.setFixedEphemeralForTesting(iEph)
                        xxR.setFixedEphemeralForTesting(rEph)

                        verifyHandshakeVector(xx, xxI, xxR)
                        assertEquals(xx.str("comparisonCode"), xxI.comparisonCode)
                        assertEquals(xx.str("comparisonCode"), xxR.comparisonCode)
                        verifyTransportVector(xx.getValue("transportFrames").asArr(), xxI, xxR)
                    }
                }

                val ik = root.getValue("ik").asObj()
                val ikSid = ik.u32("sessionId")
                SecureSession.createReconnectInitiator(iKp, rKp.publicKey).use { ikI ->
                    SecureSession.createReconnectResponder(rKp, expectedRemoteStaticPublicKey = iKp.publicKey, sessionId = ikSid).use { ikR ->
                        ikI.setFixedEphemeralForTesting(iEph)
                        ikR.setFixedEphemeralForTesting(rEph)

                        verifyHandshakeVector(ik, ikI, ikR)
                        verifyTransportVector(ik.getValue("transportFrames").asArr(), ikI, ikR)
                    }
                }
            }
        }
    }

    @Test
    fun wrongKey_rejectedInHandshakeAndTransport() {
        SecureSession.generateStaticKeyPair().use { phoneStatic ->
            SecureSession.generateStaticKeyPair().use { hostStatic ->
                SecureSession.generateStaticKeyPair().use { wrongStatic ->
                    val frame = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                    val sRes = MutableSessionResult()
                    val rRes = HandshakeFrameReadResult()

                    SecureSession.createReconnectInitiator(phoneStatic, wrongStatic.publicKey).use { badPhone ->
                        SecureSession.createReconnectResponder(hostStatic, phoneStatic.publicKey, sessionId = 10L).use { host ->
                            assertTrue(badPhone.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, frame, 0, sRes))
                            assertFalse(host.tryReadHandshakeFrame(frame, 0, sRes.bytesWritten, rRes))
                            assertEquals(ProtocolErrorCode.AUTH_FAILED, rRes.error)
                            assertTrue(host.isFailed)
                            assertFalse(host.isEstablished)
                        }
                    }

                    SecureSession.createReconnectInitiator(wrongStatic, hostStatic.publicKey).use { roguePhone ->
                        SecureSession.createReconnectResponder(hostStatic, phoneStatic.publicKey, sessionId = 11L).use { host ->
                            assertTrue(roguePhone.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, frame, 0, sRes))
                            assertFalse(host.tryReadHandshakeFrame(frame, 0, sRes.bytesWritten, rRes))
                            assertEquals(ProtocolErrorCode.AUTH_FAILED, rRes.error)
                            assertTrue(host.isFailed)
                            assertFalse(host.isEstablished)
                        }
                    }

                    SecureSession.createPairingInitiator(phoneStatic, sessionId = 99L).use { aInit ->
                        SecureSession.createPairingResponder(hostStatic).use { aResp ->
                            completeHandshake(aInit, aResp)
                            SecureSession.createPairingInitiator(phoneStatic, sessionId = 99L).use { bInit ->
                                SecureSession.createPairingResponder(hostStatic).use { bResp ->
                                    completeHandshake(bInit, bResp)

                                    val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                                    val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                                    val dec = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                                    val plainLen = writeTestState(plain, sessionId = 99L, counter = 1L)
                                    assertTrue(aInit.encrypt(plain, 0, plainLen, enc, 0, sRes))

                                    assertFalse(bResp.tryDecrypt(enc, 0, sRes.bytesWritten, dec, 0, sRes))
                                    assertEquals(ProtocolErrorCode.AUTH_FAILED, sRes.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun tamperedHeaderOrPayload_rejectedWithAuthFailed_withoutAdvancingReplayWindow() {
        SecureSession.generateStaticKeyPair().use { phoneStatic ->
            SecureSession.generateStaticKeyPair().use { hostStatic ->
                SecureSession.createPairingInitiator(phoneStatic, sessionId = 0x42424242L).use { phone ->
                    SecureSession.createPairingResponder(hostStatic).use { host ->
                        completeHandshake(phone, host)

                        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val dec = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val res = MutableSessionResult()

                        val plainLen = writeTestState(plain, phone.sessionId, counter = 5L)
                        assertTrue(phone.encrypt(plain, 0, plainLen, enc, 0, res))
                        val encLen = res.bytesWritten

                        // Flip ACK_REQ flag in header (proves header is authenticated as AAD)
                        val tampered = enc.copyOf(encLen)
                        tampered[4] = (tampered[4].toInt() xor FrameFlags.ACK_REQ).toByte()
                        assertFalse(host.tryDecrypt(tampered, dec, res))
                        assertEquals(ProtocolErrorCode.AUTH_FAILED, res.error)

                        // Tamper counter in header to an unseen counter ahead of window
                        enc.copyInto(tampered, endIndex = encLen)
                        writeU64LE(tampered, 9, 5000L)
                        assertFalse(host.tryDecrypt(tampered, dec, res))
                        assertEquals(ProtocolErrorCode.AUTH_FAILED, res.error)

                        // Tamper ciphertext payload
                        enc.copyInto(tampered, endIndex = encLen)
                        tampered[ProtocolConstants.HEADER_SIZE] = (tampered[ProtocolConstants.HEADER_SIZE].toInt() xor 0x01).toByte()
                        assertFalse(host.tryDecrypt(tampered, dec, res))
                        assertEquals(ProtocolErrorCode.AUTH_FAILED, res.error)

                        // Tamper AEAD tag
                        enc.copyInto(tampered, endIndex = encLen)
                        tampered[encLen - 1] = (tampered[encLen - 1].toInt() xor 0x80).toByte()
                        assertFalse(host.tryDecrypt(tampered, dec, res))
                        assertEquals(ProtocolErrorCode.AUTH_FAILED, res.error)

                        // Tamper SessionId in header
                        enc.copyInto(tampered, endIndex = encLen)
                        tampered[5] = (tampered[5].toInt() xor 0x01).toByte()
                        assertFalse(host.tryDecrypt(tampered, dec, res))
                        assertEquals(ProtocolErrorCode.INVALID_SESSION, res.error)

                        // Missing ENC flag
                        enc.copyInto(tampered, endIndex = encLen)
                        tampered[4] = (tampered[4].toInt() and FrameFlags.ENCRYPTED.inv()).toByte()
                        assertFalse(host.tryDecrypt(tampered, dec, res))
                        assertEquals(ProtocolErrorCode.MALFORMED_FRAME, res.error)

                        // Original authentic packet at counter=5 must still succeed
                        assertTrue(host.tryDecrypt(enc, 0, encLen, dec, 0, res))
                        assertEquals(ProtocolErrorCode.NONE, res.error)
                        assertEquals(plainLen, res.bytesWritten)
                        assertArrayEquals(plain.copyOf(plainLen), dec.copyOf(res.bytesWritten))
                    }
                }
            }
        }
    }

    @Test
    fun replay_rejectedWithReplayDetected() {
        SecureSession.generateStaticKeyPair().use { phoneStatic ->
            SecureSession.generateStaticKeyPair().use { hostStatic ->
                SecureSession.createPairingInitiator(phoneStatic, sessionId = 7L).use { phone ->
                    SecureSession.createPairingResponder(hostStatic).use { host ->
                        completeHandshake(phone, host)

                        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val dec = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val res = MutableSessionResult()

                        val plainLen = writeTestState(plain, phone.sessionId, counter = 1L)
                        assertTrue(phone.encrypt(plain, 0, plainLen, enc, 0, res))
                        val encLen = res.bytesWritten
                        assertTrue(host.tryDecrypt(enc, 0, encLen, dec, 0, res))

                        assertFalse(host.tryDecrypt(enc, 0, encLen, dec, 0, res))
                        assertEquals(ProtocolErrorCode.REPLAY_DETECTED, res.error)

                        assertFalse(phone.encrypt(plain, 0, plainLen, enc, 0, res))
                        assertEquals(ProtocolErrorCode.REPLAY_DETECTED, res.error)

                        val zeroCounterEnc = enc.copyOf(encLen)
                        writeU64LE(zeroCounterEnc, 9, 0L)
                        assertFalse(host.tryDecrypt(zeroCounterEnc, dec, res))
                        assertEquals(ProtocolErrorCode.REPLAY_DETECTED, res.error)
                    }
                }
            }
        }
    }

    @Test
    fun reorderWithin64EntryWindow_accepted_outsideWindow_rejected() {
        SecureSession.generateStaticKeyPair().use { phoneStatic ->
            SecureSession.generateStaticKeyPair().use { hostStatic ->
                SecureSession.createPairingInitiator(phoneStatic, sessionId = 88L).use { phone ->
                    SecureSession.createPairingResponder(hostStatic).use { host ->
                        completeHandshake(phone, host)

                        val packets = Array(71) { ByteArray(0) }
                        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val dec = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val res = MutableSessionResult()

                        for (c in 1..70) {
                            val plainLen = writeTestState(plain, phone.sessionId, c.toLong())
                            assertTrue(phone.encrypt(plain, 0, plainLen, enc, 0, res))
                            packets[c] = enc.copyOf(res.bytesWritten)
                        }

                        assertTrue(host.tryDecrypt(packets[1], dec, res))
                        assertTrue(host.tryDecrypt(packets[64], dec, res))
                        assertTrue(host.tryDecrypt(packets[63], dec, res))
                        assertTrue(host.tryDecrypt(packets[32], dec, res))
                        assertTrue(host.tryDecrypt(packets[2], dec, res))

                        assertFalse(host.tryDecrypt(packets[2], dec, res))
                        assertEquals(ProtocolErrorCode.REPLAY_DETECTED, res.error)

                        assertTrue(host.tryDecrypt(packets[70], dec, res))
                        assertTrue(host.tryDecrypt(packets[7], dec, res))
                        assertFalse(host.tryDecrypt(packets[7], dec, res))
                        assertEquals(ProtocolErrorCode.REPLAY_DETECTED, res.error)

                        assertFalse(host.tryDecrypt(packets[6], dec, res))
                        assertEquals(ProtocolErrorCode.REPLAY_DETECTED, res.error)
                    }
                }
            }
        }
    }

    @Test
    fun counterExhaustion_handledCleanlyOnSendAndReceive() {
        SecureSession.generateStaticKeyPair().use { phoneStatic ->
            SecureSession.generateStaticKeyPair().use { hostStatic ->
                SecureSession.createPairingInitiator(phoneStatic, sessionId = 55L).use { phone ->
                    SecureSession.createPairingResponder(hostStatic).use { host ->
                        completeHandshake(phone, host)

                        val maxMinus2 = (ULong.MAX_VALUE - 2uL).toLong()
                        val maxMinus1 = (ULong.MAX_VALUE - 1uL).toLong()
                        val maxVal = ULong.MAX_VALUE.toLong()
                        phone.setTxCounterForTesting(maxMinus2)

                        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val dec = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val res = MutableSessionResult()

                        val plainLen = writeTestState(plain, phone.sessionId, counter = 0L)
                        assertTrue(phone.encrypt(plain, 0, plainLen, enc, 0, res))
                        assertEquals(ProtocolErrorCode.NONE, res.error)
                        val encLen = res.bytesWritten
                        assertEquals(maxMinus1, readI64LE(enc, 9))
                        assertTrue(phone.isCounterExhausted)
                        assertTrue(host.tryDecrypt(enc, 0, encLen, dec, 0, res))

                        assertFalse(phone.encrypt(plain, 0, plainLen, enc, 0, res))
                        assertEquals(ProtocolErrorCode.REPLAY_DETECTED, res.error)

                        val exhaustedPlainLen = writeTestState(plain, phone.sessionId, counter = maxVal)
                        assertFalse(phone.encrypt(plain, 0, exhaustedPlainLen, enc, 0, res))
                        assertEquals(ProtocolErrorCode.REPLAY_DETECTED, res.error)

                        val forgedMaxCounter = enc.copyOf(encLen)
                        writeU64LE(forgedMaxCounter, 9, maxVal)
                        assertFalse(host.tryDecrypt(forgedMaxCounter, dec, res))
                        assertEquals(ProtocolErrorCode.REPLAY_DETECTED, res.error)
                    }
                }
            }
        }
    }

    @Test
    fun stateEncryptAndDecrypt_roundTripsMultiFrameLoop() {
        SecureSession.generateStaticKeyPair().use { phoneStatic ->
            SecureSession.generateStaticKeyPair().use { hostStatic ->
                SecureSession.createPairingInitiator(phoneStatic, sessionId = 0x12345678L).use { phone ->
                    SecureSession.createPairingResponder(hostStatic).use { host ->
                        completeHandshake(phone, host)

                        val plainTx = ByteArray(ProtocolConstants.HEADER_SIZE + ProtocolConstants.STATE_PAYLOAD_SIZE)
                        val wire = ByteArray(plainTx.size + ProtocolConstants.AEAD_TAG_SIZE)
                        val plainRx = ByteArray(plainTx.size)
                        val res = MutableSessionResult()
                        val rxHdr = MutableFrameHeader()
                        val rxState = MutableStatePayload()

                        val payload = StatePayload.fromPadState(
                            PadState(PadButtons.A or PadButtons.RB, -1000, 2000, -3000, 4000, 100, 200),
                            PadButtons.A,
                            500_000L,
                        )

                        for (counter in 1L..200L) {
                            val hdr = FrameHeader(ProtocolConstants.VERSION_1, MessageType.STATE, FrameFlags.ACK_REQ, phone.sessionId, counter)
                            val pLen = FrameWriter.tryWriteState(plainTx, 0, hdr, payload)
                            assertTrue(pLen > 0)
                            assertTrue(phone.encrypt(plainTx, 0, pLen, wire, 0, res))
                            val wLen = res.bytesWritten
                            assertTrue(host.tryDecrypt(wire, 0, wLen, plainRx, 0, res))
                            assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadStateFrame(plainRx, 0, res.bytesWritten, rxHdr, rxState))
                            assertEquals(payload, rxState.toImmutable())
                        }
                    }
                }
            }
        }
    }

    private fun completeHandshake(initiator: SecureSession, responder: SecureSession) {
        val frame = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        val rRes = HandshakeFrameReadResult()
        var msgIdInit = 1
        var msgIdResp = 1
        var counterInit = 1L
        var counterResp = 1L

        while (!initiator.isEstablished || !responder.isEstablished) {
            if (initiator.tryWriteHandshakeFrame(ReliablePrefix(msgIdInit, 0), counterInit, frame, 0, sRes)) {
                msgIdInit++
                counterInit++
                assertTrue(responder.tryReadHandshakeFrame(frame, 0, sRes.bytesWritten, rRes))
            } else if (responder.tryWriteHandshakeFrame(ReliablePrefix(msgIdResp, 0), counterResp, frame, 0, sRes)) {
                msgIdResp++
                counterResp++
                assertTrue(initiator.tryReadHandshakeFrame(frame, 0, sRes.bytesWritten, rRes))
            } else {
                fail("Handshake stalled before establishment.")
            }
        }
    }

    private fun verifyHandshakeVector(patternObj: Map<String, JsonVal>, initiator: SecureSession, responder: SecureSession) {
        val frame = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        val rRes = HandshakeFrameReadResult()

        for (msgVal in patternObj.getValue("messages").asArr()) {
            val msg = msgVal.asObj()
            val initSends = msg.str("direction") == "initiator_to_responder"
            val sender = if (initSends) initiator else responder
            val receiver = if (initSends) responder else initiator

            val relEl = msg.getValue("reliablePrefix").asObj()
            val rel = ReliablePrefix(relEl.int("msgId"), relEl.int("attempt"), relEl.int("reserved"))
            val counter = msg.u64("frameCounter")

            assertTrue(sender.tryWriteHandshakeFrame(rel, counter, frame, 0, sRes))
            assertEquals(ProtocolErrorCode.NONE, sRes.error)

            val expectedFrame = TestVectors.hexToBytes(msg.str("frameHex"))
            assertArrayEquals(expectedFrame, frame.copyOf(sRes.bytesWritten))

            assertTrue(receiver.tryReadHandshakeFrame(frame, 0, sRes.bytesWritten, rRes))
            assertEquals(ProtocolErrorCode.NONE, rRes.error)
            assertEquals(rel, rRes.reliable)
        }

        assertTrue(initiator.isEstablished)
        assertTrue(responder.isEstablished)
        val expectedSid = patternObj.u32("sessionId")
        assertEquals(expectedSid, initiator.sessionId)
        assertEquals(expectedSid, responder.sessionId)

        val expectedHash = TestVectors.hexToBytes(patternObj.str("handshakeHashHex"))
        assertArrayEquals(expectedHash, initiator.handshakeHash)
        assertArrayEquals(expectedHash, responder.handshakeHash)
    }

    private fun verifyTransportVector(frames: List<JsonVal>, initiator: SecureSession, responder: SecureSession) {
        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val dec = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val res = MutableSessionResult()

        for (itemVal in frames) {
            val item = itemVal.asObj()
            val initSends = item.str("direction") == "initiator_to_responder"
            val sender: ISession = if (initSends) initiator else responder
            val receiver: ISession = if (initSends) responder else initiator

            val expectedPlain = TestVectors.hexToBytes(item.str("plaintextFrameHex"))
            val expectedEnc = TestVectors.hexToBytes(item.str("encryptedFrameHex"))

            assertTrue(sender.encrypt(expectedPlain, enc, res))
            assertEquals(ProtocolErrorCode.NONE, res.error)
            assertArrayEquals(expectedEnc, enc.copyOf(res.bytesWritten))

            assertTrue(receiver.tryDecrypt(expectedEnc, dec, res))
            assertEquals(ProtocolErrorCode.NONE, res.error)
            assertArrayEquals(expectedPlain, dec.copyOf(res.bytesWritten))
        }
    }

    private fun assertRoundTripStateAndAck(phone: ISession, host: ISession) {
        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val dec = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val res = MutableSessionResult()

        var pLen = writeTestState(plain, phone.sessionId, counter = 1L)
        assertTrue(phone.encrypt(plain, 0, pLen, enc, 0, res))
        assertTrue((enc[4].toInt() and FrameFlags.ENCRYPTED) != 0)
        assertTrue(host.tryDecrypt(enc, 0, res.bytesWritten, dec, 0, res))
        assertArrayEquals(plain.copyOf(pLen), dec.copyOf(res.bytesWritten))

        val ackHdr = FrameHeader(ProtocolConstants.VERSION_1, MessageType.ACK, FrameFlags.NONE, host.sessionId, 1L)
        val ack = AckPayload(1L, 500_000L, 1L, 0L, 0L, 10, 0, 0)
        pLen = FrameWriter.tryWriteAck(plain, 0, ackHdr, ack)
        assertTrue(pLen > 0)
        assertTrue(host.encrypt(plain, 0, pLen, enc, 0, res))
        assertTrue(phone.tryDecrypt(enc, 0, res.bytesWritten, dec, 0, res))
        assertArrayEquals(plain.copyOf(pLen), dec.copyOf(res.bytesWritten))
    }

    @Test
    fun reportStateEncryptAndDecryptAllocations() {
        SecureSession.generateStaticKeyPair().use { phoneStatic ->
            SecureSession.generateStaticKeyPair().use { hostStatic ->
                SecureSession.createPairingInitiator(phoneStatic, sessionId = 0x12345678L).use { phone ->
                    SecureSession.createPairingResponder(hostStatic).use { host ->
                        completeHandshake(phone, host)

                        val plainTx = ByteArray(ProtocolConstants.HEADER_SIZE + ProtocolConstants.STATE_PAYLOAD_SIZE)
                        val wire = ByteArray(plainTx.size + ProtocolConstants.AEAD_TAG_SIZE)
                        val plainRx = ByteArray(plainTx.size)
                        val res = MutableSessionResult()
                        val state = StatePayload.fromPadState(
                            PadState(PadButtons.A or PadButtons.RB, -1000, 2000, -3000, 4000, 100, 200),
                            PadButtons.A,
                            500_000L,
                        )
                        var counter = 1L

                        for (i in 0 until 20_000) {
                            val hdr = FrameHeader(ProtocolConstants.VERSION_1, MessageType.STATE, FrameFlags.ACK_REQ, phone.sessionId, counter++)
                            val pLen = FrameWriter.tryWriteState(plainTx, 0, hdr, state)
                            assertTrue(pLen > 0)
                            assertTrue(phone.encrypt(plainTx, 0, pLen, wire, 0, res))
                            assertTrue(host.tryDecrypt(wire, 0, res.bytesWritten, plainRx, 0, res))
                        }

                        val mxBean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
                        val measureCount = 2_000
                        val plainFrames = Array(measureCount) { ByteArray(plainTx.size) }
                        val plainLens = IntArray(measureCount)
                        for (i in 0 until measureCount) {
                            val hdr = FrameHeader(ProtocolConstants.VERSION_1, MessageType.STATE, FrameFlags.ACK_REQ, phone.sessionId, counter++)
                            plainLens[i] = FrameWriter.tryWriteState(plainFrames[i], 0, hdr, state)
                            assertTrue(plainLens[i] > 0)
                        }
                        val wires = Array(measureCount) { ByteArray(wire.size) }
                        val wireLens = IntArray(measureCount)

                        val beforeEnc = mxBean.currentThreadAllocatedBytes
                        for (i in 0 until measureCount) {
                            assertTrue(phone.encrypt(plainFrames[i], 0, plainLens[i], wires[i], 0, res))
                            wireLens[i] = res.bytesWritten
                        }
                        val encBytes = mxBean.currentThreadAllocatedBytes - beforeEnc

                        val beforeDec = mxBean.currentThreadAllocatedBytes
                        for (i in 0 until measureCount) {
                            assertTrue(host.tryDecrypt(wires[i], 0, wireLens[i], plainRx, 0, res))
                        }
                        val decBytes = mxBean.currentThreadAllocatedBytes - beforeDec

                        val encPerOp = encBytes / measureCount.toDouble()
                        val decPerOp = decBytes / measureCount.toDouble()
                        println("ANDROID_CRYPTO_ALLOC: encrypt=$encPerOp B/op ($encBytes B / $measureCount), decrypt=$decPerOp B/op ($decBytes B / $measureCount)")
                    }
                }
            }
        }
    }

    private fun writeTestState(destination: ByteArray, sessionId: Long, counter: Long): Int {
        val hdr = FrameHeader(ProtocolConstants.VERSION_1, MessageType.STATE, FrameFlags.ACK_REQ, sessionId, counter)
        val state = StatePayload.fromPadState(
            PadState(PadButtons.A or PadButtons.START, 1000, -2000, 3000, -4000, 128, 255),
            PadButtons.A,
            987654L,
        )
        val written = FrameWriter.tryWriteState(destination, 0, hdr, state)
        assertTrue(written > 0)
        return written
    }

    private fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun writeU64LE(buf: ByteArray, offset: Int, value: Long) {
        for (i in 0..7) buf[offset + i] = (value ushr (i * 8)).toByte()
    }

    private fun readI64LE(buf: ByteArray, offset: Int): Long {
        var acc = 0L
        for (i in 0..7) acc = acc or ((buf[offset + i].toLong() and 0xFFL) shl (i * 8))
        return acc
    }
}
