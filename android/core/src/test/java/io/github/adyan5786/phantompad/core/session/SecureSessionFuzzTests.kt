package io.github.adyan5786.phantompad.core.session

import com.stonygrey.torann.KeyPair
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.PadState
import io.github.adyan5786.phantompad.core.protocol.AckPayload
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.HsPattern
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange
import io.github.adyan5786.phantompad.core.protocol.ReliablePrefix
import io.github.adyan5786.phantompad.core.protocol.StatePayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.Random

class SecureSessionFuzzTests {

    @Test
    fun handshakeMessageParsing_randomAndMutated_neverThrowsHangsOrOverAllocates() {
        SecureSession.generateStaticKeyPair().use { phoneKp ->
            SecureSession.generateStaticKeyPair().use { hostKp ->
                val validFrames = captureValidHandshakeFrames(phoneKp, hostKp)
                val rng = Random(20261211L)
                val work = ByteArray(2048)
                val readRes = HandshakeFrameReadResult()
                val iterations = 1_000

                for (i in 0 until 40) {
                    createFreshSessionForStep(i % 5, phoneKp, hostKp).use { s ->
                        val len = prepareMutatedHsInput(rng, validFrames, work)
                        s.tryReadHandshakeFrame(work, 0, len, readRes)
                        s.tryReadHandshakeMessage(
                            if (i % 2 == 0) HsPattern.XX else HsPattern.IK,
                            i % 4,
                            work.copyOf(minOf(len, 600)),
                        )
                    }
                }

                val mxBean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
                val measureAlloc = mxBean != null && mxBean.isThreadAllocatedMemorySupported
                var parserAlloc = 0L
                val t0 = System.nanoTime()

                for (i in 0 until iterations) {
                    val step = i % 5
                    createFreshSessionForStep(step, phoneKp, hostKp).use { s ->
                        val len = prepareMutatedHsInput(rng, validFrames, work)
                        val noiseCopy = work.copyOf(minOf(len, 600))
                        val before = if (measureAlloc) mxBean!!.currentThreadAllocatedBytes else 0L
                        s.tryReadHandshakeFrame(work, 0, len, readRes)
                        s.tryReadHandshakeMessage(
                            if (step < 3) HsPattern.XX else HsPattern.IK,
                            if (step < 3) step else step - 3,
                            noiseCopy,
                        )
                        if (measureAlloc) {
                            parserAlloc += maxOf(0L, mxBean!!.currentThreadAllocatedBytes - before)
                        }
                    }
                }

                val elapsedNs = System.nanoTime() - t0
                assertTrue("Handshake fuzz took ${elapsedNs / 1_000_000} ms", elapsedNs < 5_000_000_000L)
                if (measureAlloc) {
                    assertTrue("Handshake parser allocated $parserAlloc bytes", parserAlloc <= iterations * 16_384L)
                }
            }
        }
    }

    @Test
    fun tryDecrypt_bothSides_randomAndMutated_neverThrowsHangsOrOverAllocates() {
        SecureSession.generateStaticKeyPair().use { phoneKp ->
            SecureSession.generateStaticKeyPair().use { hostKp ->
                SecureSession.generateStaticKeyPair().use { otherKp ->
                    SecureSession.createReconnectInitiator(phoneKp, hostKp.publicKey, versionRange = ProtocolVersionRange.CURRENT).use { phone ->
                        SecureSession.createReconnectResponder(hostKp, expectedRemoteStaticPublicKey = phoneKp.publicKey, sessionId = 0x13572468L, versionRange = ProtocolVersionRange.CURRENT).use { host ->
                            completeIkHandshake(phone, host)

                            SecureSession.createPairingInitiator(otherKp, sessionId = 0x13572468L).use { otherPhone ->
                                SecureSession.createPairingResponder(hostKp).use { otherHost ->
                                    completeXxHandshake(otherPhone, otherHost)

                                    val validPhoneToHost = encryptSampleState(phone, phone.sessionId, 1L)
                                    val validHostToPhone = encryptSampleAck(host, host.sessionId, 1L)
                                    val crossPhoneToHost = encryptSampleState(otherPhone, otherPhone.sessionId, 1L)
                                    val crossHostToPhone = encryptSampleAck(otherHost, otherHost.sessionId, 1L)

                                    val postPhoneToHost = encryptSampleState(phone, phone.sessionId, 2L)
                                    val postHostToPhone = encryptSampleAck(host, host.sessionId, 2L)

                                    val rng = Random(20261211L)
                                    val work = ByteArray(2048)
                                    val plainOut = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                                    val res = MutableSessionResult()
                                    val iterations = 4_000

                                    for (i in 0 until 100) {
                                        var len = prepareMutatedEncryptedInput(rng, validPhoneToHost, crossPhoneToHost, work)
                                        host.tryDecrypt(work, 0, len, plainOut, 0, res)
                                        len = prepareMutatedEncryptedInput(rng, validHostToPhone, crossHostToPhone, work)
                                        phone.tryDecrypt(work, 0, len, plainOut, 0, res)
                                    }

                                    val mxBean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
                                    val measureAlloc = mxBean != null && mxBean.isThreadAllocatedMemorySupported
                                    val t0 = System.nanoTime()
                                    val before = if (measureAlloc) mxBean!!.currentThreadAllocatedBytes else 0L

                                    for (i in 0 until iterations) {
                                        val toHost = (i and 1) == 0
                                        val seed = if (toHost) validPhoneToHost else validHostToPhone
                                        val cross = if (toHost) crossPhoneToHost else crossHostToPhone
                                        val receiver = if (toHost) host else phone

                                        val len = prepareMutatedEncryptedInput(rng, seed, cross, work)
                                        val plainOff = if (i % 17 == 0) plainOut.size - rng.nextInt(ProtocolConstants.HEADER_SIZE + 1) else 0
                                        val ok = receiver.tryDecrypt(work, 0, len, plainOut, plainOff, res)
                                        assertFalse(ok)
                                        assertNotEquals(ProtocolErrorCode.NONE, res.error)
                                    }

                                    val allocated = if (measureAlloc) mxBean!!.currentThreadAllocatedBytes - before else 0L
                                    val elapsedNs = System.nanoTime() - t0

                                    assertTrue("tryDecrypt fuzz took ${elapsedNs / 1_000_000} ms", elapsedNs < 5_000_000_000L)
                                    if (measureAlloc) {
                                        assertTrue("tryDecrypt allocated $allocated bytes", allocated <= iterations * 8192L)
                                    }

                                    assertTrue(host.tryDecrypt(postPhoneToHost, 0, postPhoneToHost.size, plainOut, 0, res))
                                    assertEquals(ProtocolErrorCode.NONE, res.error)
                                    assertTrue(phone.tryDecrypt(postHostToPhone, 0, postHostToPhone.size, plainOut, 0, res))
                                    assertEquals(ProtocolErrorCode.NONE, res.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun prepareMutatedHsInput(rng: Random, validFrames: Array<ByteArray>, work: ByteArray): Int {
        val mode = rng.nextInt(4)
        if (mode == 0) {
            val len = rng.nextInt(work.size + 1)
            for (i in 0 until len) work[i] = rng.nextInt(256).toByte()
            return len
        }
        val seed = validFrames[rng.nextInt(validFrames.size)]
        System.arraycopy(seed, 0, work, 0, seed.size)
        var lenOut = seed.size
        repeat(rng.nextInt(4) + 1) {
            val idx = rng.nextInt(lenOut)
            work[idx] = (work[idx].toInt() xor (1 shl rng.nextInt(8))).toByte()
        }
        if (mode == 2) lenOut = rng.nextInt(lenOut)
        else if (mode == 3) {
            val extra = rng.nextInt(600) + 1
            for (i in lenOut until lenOut + extra) work[i] = rng.nextInt(256).toByte()
            lenOut += extra
        }
        return lenOut
    }

    private fun prepareMutatedEncryptedInput(rng: Random, validSeed: ByteArray, crossSeed: ByteArray, work: ByteArray): Int {
        val mode = rng.nextInt(6)
        if (mode == 0) {
            val len = rng.nextInt(work.size + 1)
            for (i in 0 until len) work[i] = rng.nextInt(256).toByte()
            return len
        }
        val seed = if (mode == 5) crossSeed else validSeed
        System.arraycopy(seed, 0, work, 0, seed.size)
        var lenOut = seed.size
        when (mode) {
            1 -> {
                val pos = rng.nextInt(lenOut)
                work[pos] = (work[pos].toInt() xor (1 shl rng.nextInt(8))).toByte()
            }
            2 -> {
                val badCounter = when (rng.nextInt(3)) {
                    0 -> 0L
                    1 -> -1L
                    else -> 999999L
                }
                for (b in 0..7) work[9 + b] = (badCounter ushr (b * 8)).toByte()
            }
            3 -> lenOut = rng.nextInt(lenOut)
            4 -> {
                val extra = rng.nextInt(600) + 1
                for (i in lenOut until lenOut + extra) work[i] = rng.nextInt(256).toByte()
                lenOut += extra
            }
        }
        return lenOut
    }

    private fun createFreshSessionForStep(step: Int, phoneKp: KeyPair, hostKp: KeyPair): SecureSession {
        val tmp = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        val rRes = HandshakeFrameReadResult()
        return when (step) {
            0 -> SecureSession.createPairingResponder(hostKp)
            1 -> SecureSession.createPairingInitiator(phoneKp, sessionId = 1L).also {
                assertTrue(it.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, tmp, 0, sRes))
            }
            2 -> {
                val resp = SecureSession.createPairingResponder(hostKp)
                SecureSession.createPairingInitiator(phoneKp, sessionId = 1L).use { init ->
                    assertTrue(init.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, tmp, 0, sRes))
                    assertTrue(resp.tryReadHandshakeFrame(tmp, 0, sRes.bytesWritten, rRes))
                    assertTrue(resp.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, tmp, 0, sRes))
                }
                resp
            }
            3 -> SecureSession.createReconnectResponder(hostKp, expectedRemoteStaticPublicKey = phoneKp.publicKey, sessionId = 2L, versionRange = ProtocolVersionRange.CURRENT)
            else -> SecureSession.createReconnectInitiator(phoneKp, hostKp.publicKey, versionRange = ProtocolVersionRange.CURRENT).also {
                assertTrue(it.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, tmp, 0, sRes))
            }
        }
    }

    private fun captureValidHandshakeFrames(phoneKp: KeyPair, hostKp: KeyPair): Array<ByteArray> {
        val frames = ArrayList<ByteArray>(5)
        val buf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        val rRes = HandshakeFrameReadResult()

        SecureSession.createPairingInitiator(phoneKp, sessionId = 11L).use { xxI ->
            SecureSession.createPairingResponder(hostKp).use { xxR ->
                assertTrue(xxI.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, buf, 0, sRes))
                frames.add(buf.copyOf(sRes.bytesWritten))
                assertTrue(xxR.tryReadHandshakeFrame(buf, 0, sRes.bytesWritten, rRes))

                assertTrue(xxR.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, buf, 0, sRes))
                frames.add(buf.copyOf(sRes.bytesWritten))
                assertTrue(xxI.tryReadHandshakeFrame(buf, 0, sRes.bytesWritten, rRes))

                assertTrue(xxI.tryWriteHandshakeFrame(ReliablePrefix(2, 0), 2L, buf, 0, sRes))
                frames.add(buf.copyOf(sRes.bytesWritten))
            }
        }

        SecureSession.createReconnectInitiator(phoneKp, hostKp.publicKey, versionRange = ProtocolVersionRange.CURRENT).use { ikI ->
            SecureSession.createReconnectResponder(hostKp, expectedRemoteStaticPublicKey = phoneKp.publicKey, sessionId = 22L, versionRange = ProtocolVersionRange.CURRENT).use { ikR ->
                assertTrue(ikI.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, buf, 0, sRes))
                frames.add(buf.copyOf(sRes.bytesWritten))
                assertTrue(ikR.tryReadHandshakeFrame(buf, 0, sRes.bytesWritten, rRes))

                assertTrue(ikR.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, buf, 0, sRes))
                frames.add(buf.copyOf(sRes.bytesWritten))
            }
        }

        return frames.toTypedArray()
    }

    private fun completeIkHandshake(phone: SecureSession, host: SecureSession) {
        val buf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        val rRes = HandshakeFrameReadResult()
        assertTrue(phone.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, buf, 0, sRes))
        assertTrue(host.tryReadHandshakeFrame(buf, 0, sRes.bytesWritten, rRes))
        assertTrue(host.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, buf, 0, sRes))
        assertTrue(phone.tryReadHandshakeFrame(buf, 0, sRes.bytesWritten, rRes))
    }

    private fun completeXxHandshake(phone: SecureSession, host: SecureSession) {
        val buf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        val rRes = HandshakeFrameReadResult()
        assertTrue(phone.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, buf, 0, sRes))
        assertTrue(host.tryReadHandshakeFrame(buf, 0, sRes.bytesWritten, rRes))
        assertTrue(host.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, buf, 0, sRes))
        assertTrue(phone.tryReadHandshakeFrame(buf, 0, sRes.bytesWritten, rRes))
        assertTrue(phone.tryWriteHandshakeFrame(ReliablePrefix(2, 0), 2L, buf, 0, sRes))
        assertTrue(host.tryReadHandshakeFrame(buf, 0, sRes.bytesWritten, rRes))
    }

    private fun encryptSampleState(sender: SecureSession, sid: Long, counter: Long): ByteArray {
        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val hdr = FrameHeader(ProtocolConstants.VERSION_1, MessageType.STATE, FrameFlags.ACK_REQ, sid, counter)
        val state = StatePayload.fromPadState(PadState(PadButtons.A, 0, 0, 0, 0, 0, 0), PadButtons.A, 123456L)
        val pLen = FrameWriter.tryWriteState(plain, 0, hdr, state)
        assertTrue(pLen > 0)
        val res = MutableSessionResult()
        assertTrue(sender.encrypt(plain, 0, pLen, enc, 0, res))
        return enc.copyOf(res.bytesWritten)
    }

    private fun encryptSampleAck(sender: SecureSession, sid: Long, counter: Long): ByteArray {
        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val hdr = FrameHeader(ProtocolConstants.VersionSafe, MessageType.ACK, FrameFlags.NONE, sid, counter)
        val ack = AckPayload(1L, 123456L, 1L, 0L, 0L, 10, 0, 0)
        val pLen = FrameWriter.tryWriteAck(plain, 0, hdr, ack)
        assertTrue(pLen > 0)
        val res = MutableSessionResult()
        assertTrue(sender.encrypt(plain, 0, pLen, enc, 0, res))
        return enc.copyOf(res.bytesWritten)
    }

    private val ProtocolConstants.VersionSafe: Int get() = ProtocolConstants.VERSION_1
}
