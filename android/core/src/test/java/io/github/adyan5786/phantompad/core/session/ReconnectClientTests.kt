package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.protocol.AckPayload
import io.github.adyan5786.phantompad.core.protocol.ErrorPayload
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.FrameReaderPayloads
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.HsPattern
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MutableFrameHeader
import io.github.adyan5786.phantompad.core.protocol.MutableHeaderResult
import io.github.adyan5786.phantompad.core.protocol.MutableStatePayload
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange
import io.github.adyan5786.phantompad.core.protocol.ReliablePrefix
import io.github.adyan5786.phantompad.core.time.FakeClock
import io.github.adyan5786.phantompad.core.trust.IKeyStore
import io.github.adyan5786.phantompad.core.trust.IdentityKeyPair
import io.github.adyan5786.phantompad.core.trust.KeyStoreCorruptionListener
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import io.github.adyan5786.phantompad.core.trust.TransportKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectClientTests {

    @Test
    fun reconnect_ik_trustedHost_succeedsWithoutCode_andEncryptsStateAndAck() {
        val clock = FakeClock()
        val phoneKp = SecureSession.generateStaticKeyPair()
        val hostKp = SecureSession.generateStaticKeyPair()
        val keyStore = InMemoryKeyStore(IdentityKeyPair(phoneKp.publicKey, phoneKp.privateKey))
        val hostRecord = PairedHostRecord(
            hostId = "HOST1",
            name = "Desktop",
            publicKey = hostKp.publicKey,
            lastTransport = TransportKind.UDP,
            lastAddress = "127.0.0.1:45821",
        )
        keyStore.savePairedHost(hostRecord)

        val hostSession = SecureSession.createReconnectResponder(
            hostKp,
            expectedRemoteStaticPublicKey = phoneKp.publicKey,
            sessionId = 0x11223344L,
            versionRange = ProtocolVersionRange(1, 1),
        )

        var connected = false
        var failedMsg: String? = null
        val receivedAcks = ArrayList<AckPayload>()
        val sentByClient = ArrayList<ByteArray>()
        lateinit var client: ReconnectClient

        client = ReconnectClient(
            keyStore = keyStore,
            clock = clock,
            hostRecord = hostRecord,
            versionRange = ProtocolVersionRange(1, 2),
            onTransmit = { bytes, len ->
                val copy = bytes.copyOf(len)
                sentByClient.add(copy)
            },
            onConnected = { connected = true },
            onFailed = { failedMsg = it },
            onAckReceived = { receivedAcks.add(it) },
        )

        // 1. Client sends HS_MSG(IK, 0)
        client.start()
        assertEquals(1, sentByClient.size)
        val hsReadRes = HandshakeFrameReadResult()
        assertTrue(hostSession.tryReadHandshakeFrame(sentByClient[0], 0, sentByClient[0].size, hsReadRes))

        // 2. Host sends HS_MSG(IK, 1) -> client establishes and emits initial encrypted STATE
        val m1 = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        assertTrue(hostSession.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, m1, 0, sRes))
        sentByClient.clear()
        client.onDatagramReceived(m1, sRes.bytesWritten)

        assertTrue(connected)
        assertEquals(null, failedMsg)
        assertEquals(0x11223344L, client.sessionId)
        assertEquals(1, client.negotiatedVersion)
        assertEquals(1, sentByClient.size) // Initial encrypted STATE frame

        // 3. Submit button A press (after 10ms) -> host decrypts STATE
        clock.advanceMs(10L)
        client.submitState(PadButtons.A, 0, 0, 0, 0, 0, 0)
        assertEquals(2, sentByClient.size)

        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        assertTrue((sentByClient[1][4].toInt() and FrameFlags.ENCRYPTED) != 0)
        assertTrue(hostSession.tryDecrypt(sentByClient[1], 0, sentByClient[1].size, plain, 0, sRes))
        val stateHdr = MutableFrameHeader()
        val statePayload = MutableStatePayload()
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadStateFrame(plain, 0, sRes.bytesWritten, stateHdr, statePayload))
        assertEquals(PadButtons.A, statePayload.buttons)

        // 4. Host sends encrypted ACK -> client decrypts and notifies
        val ackPlain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val ackEnc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val ackLen = FrameWriter.tryWriteAck(
            ackPlain,
            0,
            FrameHeader(ProtocolConstants.VERSION_1, MessageType.ACK, FrameFlags.NONE, hostSession.sessionId, 1L),
            AckPayload(stateHdr.counter, statePayload.phoneTimestampUs, 2L, 0L, 0L, 12, 0, 0),
        )
        assertTrue(hostSession.encrypt(ackPlain, 0, ackLen, ackEnc, 0, sRes))
        client.onDatagramReceived(ackEnc, sRes.bytesWritten)
        assertEquals(1, receivedAcks.size)
        assertEquals(stateHdr.counter, receivedAcks[0].ackCounter)

        // 5. Plaintext ACK while established is dropped
        client.onDatagramReceived(ackPlain, ackLen)
        assertEquals(1, receivedAcks.size)

        // 6. Close sends encrypted BYE
        sentByClient.clear()
        client.close()
        assertEquals(1, sentByClient.size)
        assertTrue((sentByClient[0][4].toInt() and FrameFlags.ENCRYPTED) != 0)
        assertTrue(hostSession.tryDecrypt(sentByClient[0], 0, sentByClient[0].size, plain, 0, sRes))
        val hr = MutableHeaderResult()
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(plain, 0, sRes.bytesWritten, hr))
        assertEquals(MessageType.BYE, hr.header.type)

        hostSession.close()
        phoneKp.close()
        hostKp.close()
    }

    @Test
    fun revokedHost_failsLocallyWithoutSendingPacket() {
        val clock = FakeClock()
        val phoneKp = SecureSession.generateStaticKeyPair()
        val hostKp = SecureSession.generateStaticKeyPair()
        val keyStore = InMemoryKeyStore(IdentityKeyPair(phoneKp.publicKey, phoneKp.privateKey))
        val revokedHost = PairedHostRecord(
            hostId = "HOST_REVOKED",
            name = "Desktop",
            publicKey = hostKp.publicKey,
            lastAddress = "127.0.0.1:45821",
            revoked = true,
        )

        var sentCount = 0
        var failedMsg: String? = null
        val client = ReconnectClient(
            keyStore = keyStore,
            clock = clock,
            hostRecord = revokedHost,
            onTransmit = { _, _ -> sentCount++ },
            onConnected = {},
            onFailed = { failedMsg = it },
        )

        client.start()
        assertEquals(0, sentCount)
        assertNotNull(failedMsg)
        assertTrue(failedMsg!!.contains("revoked", ignoreCase = true))

        client.close()
        phoneKp.close()
        hostKp.close()
    }

    @Test
    fun versionMismatch_errorAndHandshake_surfacesClearError() {
        val clock = FakeClock()
        val phoneKp = SecureSession.generateStaticKeyPair()
        val hostKp = SecureSession.generateStaticKeyPair()
        val keyStore = InMemoryKeyStore(IdentityKeyPair(phoneKp.publicKey, phoneKp.privateKey))
        val hostRecord = PairedHostRecord("HOST1", "Desktop", hostKp.publicKey, lastAddress = "127.0.0.1:45821")

        var failedMsg: String? = null
        val client = ReconnectClient(
            keyStore = keyStore,
            clock = clock,
            hostRecord = hostRecord,
            versionRange = ProtocolVersionRange(2, 3),
            onTransmit = { _, _ -> },
            onConnected = {},
            onFailed = { failedMsg = it },
        )

        client.start()
        val errBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val errLen = FrameWriter.tryWriteError(
            errBuf,
            0,
            FrameHeader(ProtocolConstants.VERSION_1, MessageType.ERROR, FrameFlags.NONE, 0L, 0L),
            ErrorPayload(ProtocolErrorCode.UNSUPPORTED_VERSION.code, MessageType.HS_MSG.code, 3, 1, 1, 0, 1L),
        )
        client.onDatagramReceived(errBuf, errLen)

        assertNotNull(failedMsg)
        assertTrue(failedMsg!!.contains("version mismatch", ignoreCase = true))
        assertTrue(failedMsg!!.contains("v2..v3"))
        assertTrue(failedMsg!!.contains("v1..v1"))

        client.close()
        phoneKp.close()
        hostKp.close()
    }

    @Test
    fun devLinkDisabledByDefault_refusesPlaintextHelloFrames() {
        assertFalse(ProtocolConstants.devLinkEnabled)
        assertFalse(ProtocolConstants.isDefinedV1Type(MessageType.HELLO.code))
        assertFalse(ProtocolConstants.isDefinedV1Type(MessageType.HELLO_ACK.code))
    }

    private class InMemoryKeyStore(private var identity: IdentityKeyPair?) : IKeyStore {
        private val hosts = ArrayList<PairedHostRecord>()
        override fun setCorruptionListener(listener: KeyStoreCorruptionListener?) {}
        override fun getIdentityKeyPair(): IdentityKeyPair? = identity
        override fun saveIdentityKeyPair(identity: IdentityKeyPair) { this.identity = identity }
        override fun getOrCreateIdentityKeyPair(): IdentityKeyPair = identity!!
        override fun deleteIdentityKeyPair(): Boolean { identity = null; return true }
        override fun getPairedHosts(): List<PairedHostRecord> = hosts.toList()
        override fun getPairedHost(hostId: String): PairedHostRecord? = hosts.firstOrNull { it.hostId == hostId }
        override fun findPairedHostByPublicKey(publicKey: ByteArray): PairedHostRecord? =
            hosts.firstOrNull { it.publicKey.contentEquals(publicKey) }
        override fun savePairedHost(host: PairedHostRecord) {
            hosts.removeAll { it.hostId == host.hostId }
            hosts.add(host)
        }
        override fun revokeHost(hostId: String): Boolean = false
        override fun forgetHost(hostId: String): Boolean = hosts.removeAll { it.hostId == hostId }
    }
}
