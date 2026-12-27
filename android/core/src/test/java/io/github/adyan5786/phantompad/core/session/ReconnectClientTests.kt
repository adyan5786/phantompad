package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.discovery.HostIdHash
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.protocol.AckPayload
import io.github.adyan5786.phantompad.core.protocol.ConfigFeatures
import io.github.adyan5786.phantompad.core.protocol.ConfigPayload
import io.github.adyan5786.phantompad.core.protocol.DiscoverRespPayload
import io.github.adyan5786.phantompad.core.protocol.ErrorPayload
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.FrameReaderPayloads
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.HsPattern
import io.github.adyan5786.phantompad.core.protocol.KeyboardAction
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MouseButtons
import io.github.adyan5786.phantompad.core.protocol.MutableFrameHeader
import io.github.adyan5786.phantompad.core.protocol.MutableHeaderResult
import io.github.adyan5786.phantompad.core.protocol.MutableStatePayload
import io.github.adyan5786.phantompad.core.protocol.PcKeyCode
import io.github.adyan5786.phantompad.core.protocol.ProtocolCapabilities
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange
import io.github.adyan5786.phantompad.core.protocol.ReliablePrefix
import io.github.adyan5786.phantompad.core.time.FakeClock
import io.github.adyan5786.phantompad.core.trust.HostResolver
import io.github.adyan5786.phantompad.core.trust.IKeyStore
import io.github.adyan5786.phantompad.core.trust.IdentityKeyPair
import io.github.adyan5786.phantompad.core.trust.KeyStoreCorruptionListener
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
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
        val hostRecord = PairedHostRecord.create(
            name = "Desktop",
            publicKey = hostKp.publicKey,
            lastAddresses = mapOf(LinkKind.WIFI to "127.0.0.1:45821"),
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
        val revokedHost = PairedHostRecord.create(
            name = "Desktop",
            publicKey = hostKp.publicKey,
            lastAddresses = mapOf(LinkKind.WIFI to "127.0.0.1:45821"),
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
        val hostRecord = PairedHostRecord.create("Desktop", hostKp.publicKey, mapOf(LinkKind.WIFI to "127.0.0.1:45821"))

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

    @Test
    fun wrongKeyAtKnownAddress_discoverRespMismatch_failsWithWrongHostMessage_andStopsRetries() {
        val clock = FakeClock()
        val phoneKp = SecureSession.generateStaticKeyPair()
        val hostAKp = SecureSession.generateStaticKeyPair()
        val hostBKp = SecureSession.generateStaticKeyPair()
        val keyStore = InMemoryKeyStore(IdentityKeyPair(phoneKp.publicKey, phoneKp.privateKey))
        val hostARecord = PairedHostRecord.create("HostA", hostAKp.publicKey, mapOf(LinkKind.WIFI to "192.168.1.50:45821"))
        keyStore.savePairedHost(hostARecord)

        val hostBSession = SecureSession.createReconnectResponder(
            hostBKp,
            expectedRemoteStaticPublicKey = phoneKp.publicKey,
            sessionId = 0x55667788L,
            versionRange = ProtocolVersionRange(1, 1),
        )

        var failedReason: FailReason? = null
        var failedMsg: String? = null
        val sent = ArrayList<ByteArray>()
        val client = ReconnectClient(
            keyStore = keyStore,
            clock = clock,
            hostRecord = hostARecord,
            onTransmit = { bytes, len -> sent.add(bytes.copyOf(len)) },
            onConnected = {},
            onFailed = { failedMsg = it },
            onFailedWithReason = { r, msg -> failedReason = r; failedMsg = msg },
            probeTagProvider = { 0xAABBCCDDL },
        )

        client.start()
        assertEquals(2, sent.size) // msg0 + DISCOVER_REQ probe

        // Host B cannot decrypt msg0 addressed to Host A's static key.
        val hsReadRes = HandshakeFrameReadResult()
        assertFalse(hostBSession.tryReadHandshakeFrame(sent[0], 0, sent[0].size, hsReadRes))

        // Host B replies to the companion probe with its own hostId.
        val probeResp = buildDiscoverResp(0xAABBCCDDL, hostBKp.publicKey, "HostB")
        client.onDatagramReceived(probeResp, probeResp.size)

        assertEquals(FailReason.AUTH_FAILED, failedReason)
        assertEquals(HostResolver.WRONG_HOST_MESSAGE, failedMsg)
        assertEquals(1, keyStore.getPairedHosts().size)
        assertTrue(keyStore.getPairedHost(hostARecord.hostId) != null) // never silently re-paired

        // Retransmit timer was cancelled; advancing clock emits no more packets.
        val countBeforeAdvance = sent.size
        clock.advanceMs(5_000L)
        assertEquals(countBeforeAdvance, sent.size)

        client.close()
        hostBSession.close()
        phoneKp.close()
        hostAKp.close()
        hostBKp.close()
    }

    @Test
    fun matchingProbeReply_doesNotAbort_andIkCompletes() {
        val clock = FakeClock()
        val phoneKp = SecureSession.generateStaticKeyPair()
        val hostKp = SecureSession.generateStaticKeyPair()
        val keyStore = InMemoryKeyStore(IdentityKeyPair(phoneKp.publicKey, phoneKp.privateKey))
        val hostRecord = PairedHostRecord.create("HostA", hostKp.publicKey, mapOf(LinkKind.WIFI to "192.168.1.50:45821"))
        keyStore.savePairedHost(hostRecord)

        val hostSession = SecureSession.createReconnectResponder(
            hostKp,
            expectedRemoteStaticPublicKey = phoneKp.publicKey,
            sessionId = 0x11223344L,
            versionRange = ProtocolVersionRange(1, 1),
        )

        var connected = false
        var failedMsg: String? = null
        val sent = ArrayList<ByteArray>()
        val client = ReconnectClient(
            keyStore = keyStore,
            clock = clock,
            hostRecord = hostRecord,
            onTransmit = { bytes, len -> sent.add(bytes.copyOf(len)) },
            onConnected = { connected = true },
            onFailed = { failedMsg = it },
            probeTagProvider = { 0x10203040L },
        )

        client.start()
        assertEquals(2, sent.size)

        val matchingResp = buildDiscoverResp(0x10203040L, hostKp.publicKey, "HostA")
        client.onDatagramReceived(matchingResp, matchingResp.size)
        assertFalse(connected)
        assertEquals(null, failedMsg)

        val hsReadRes = HandshakeFrameReadResult()
        assertTrue(hostSession.tryReadHandshakeFrame(sent[0], 0, sent[0].size, hsReadRes))
        val m1 = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        assertTrue(hostSession.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, m1, 0, sRes))
        client.onDatagramReceived(m1, sRes.bytesWritten)

        assertTrue(connected)
        assertEquals(null, failedMsg)

        client.close()
        hostSession.close()
        phoneKp.close()
        hostKp.close()
    }

    @Test
    fun wrongTagProbeReply_isIgnored_andIkCompletes() {
        val clock = FakeClock()
        val phoneKp = SecureSession.generateStaticKeyPair()
        val hostKp = SecureSession.generateStaticKeyPair()
        val otherKp = SecureSession.generateStaticKeyPair()
        val keyStore = InMemoryKeyStore(IdentityKeyPair(phoneKp.publicKey, phoneKp.privateKey))
        val hostRecord = PairedHostRecord.create("HostA", hostKp.publicKey, mapOf(LinkKind.WIFI to "192.168.1.50:45821"))
        keyStore.savePairedHost(hostRecord)

        val hostSession = SecureSession.createReconnectResponder(
            hostKp,
            expectedRemoteStaticPublicKey = phoneKp.publicKey,
            sessionId = 0x22334455L,
            versionRange = ProtocolVersionRange(1, 1),
        )

        var connected = false
        var failedMsg: String? = null
        val sent = ArrayList<ByteArray>()
        val client = ReconnectClient(
            keyStore = keyStore,
            clock = clock,
            hostRecord = hostRecord,
            onTransmit = { bytes, len -> sent.add(bytes.copyOf(len)) },
            onConnected = { connected = true },
            onFailed = { failedMsg = it },
            probeTagProvider = { 0x11111111L },
        )

        client.start()
        val wrongTagResp = buildDiscoverResp(0x99999999L, otherKp.publicKey, "Other")
        client.onDatagramReceived(wrongTagResp, wrongTagResp.size)
        assertEquals(null, failedMsg)

        val hsReadRes = HandshakeFrameReadResult()
        assertTrue(hostSession.tryReadHandshakeFrame(sent[0], 0, sent[0].size, hsReadRes))
        val m1 = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        assertTrue(hostSession.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, m1, 0, sRes))
        client.onDatagramReceived(m1, sRes.bytesWritten)

        assertTrue(connected)
        assertEquals(null, failedMsg)

        client.close()
        hostSession.close()
        phoneKp.close()
        hostKp.close()
        otherKp.close()
    }

    private fun buildDiscoverResp(probeTag: Long, publicKey: ByteArray, hostName: String): ByteArray {
        val buf = ByteArray(ProtocolConstants.DISCOVER_RESP_MAX_FRAME_SIZE)
        val hdr = FrameHeader(ProtocolConstants.VERSION_1, MessageType.DISCOVER_RESP, FrameFlags.NONE, 0L, 0L)
        val payload = DiscoverRespPayload(
            minVersion = 1,
            maxVersion = 1,
            udpPort = ProtocolConstants.DEFAULT_UDP_PORT,
            echoedProbeTag = probeTag,
            hostId = HostIdHash.fromPublicKey(publicKey),
            capabilities = ProtocolCapabilities.ENCRYPT or ProtocolCapabilities.TRANSPORT_UDP,
            busy = false,
            hostName = hostName,
        )
        val written = FrameWriter.tryWriteDiscoverResp(buf, 0, hdr, payload)
        assertTrue(written > 0)
        return buf.copyOf(written)
    }

    @Test
    fun pcInput_gatedOnConfigFeatureBit2_andReleaseAll() {
        val clock = FakeClock()
        val phoneKp = SecureSession.generateStaticKeyPair()
        val hostKp = SecureSession.generateStaticKeyPair()
        val keyStore = InMemoryKeyStore(IdentityKeyPair(phoneKp.publicKey, phoneKp.privateKey))
        val hostRecord = PairedHostRecord.create("HostA", hostKp.publicKey, mapOf(LinkKind.WIFI to "192.168.1.50:45821"))
        keyStore.savePairedHost(hostRecord)

        val sessionId = 0x33445566L
        val hostSession = SecureSession.createReconnectResponder(
            hostKp,
            expectedRemoteStaticPublicKey = phoneKp.publicKey,
            sessionId = sessionId,
            versionRange = ProtocolVersionRange(1, 1),
        )

        val sent = ArrayList<ByteArray>()
        val receivedConfigs = ArrayList<ConfigPayload>()
        val client = ReconnectClient(
            keyStore = keyStore,
            clock = clock,
            hostRecord = hostRecord,
            onTransmit = { bytes, len -> sent.add(bytes.copyOf(len)) },
            onConnected = {},
            onFailed = {},
            onConfigReceived = { receivedConfigs.add(it) },
        )
        client.start()
        val hsReadRes = HandshakeFrameReadResult()
        assertTrue(hostSession.tryReadHandshakeFrame(sent[0], 0, sent[0].size, hsReadRes))
        val m1 = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        assertTrue(hostSession.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, m1, 0, sRes))
        client.onDatagramReceived(m1, sRes.bytesWritten)
        sent.clear()

        // Before CONFIG bit 2: blocked.
        assertFalse(client.isPcInputActive)
        assertFalse(client.submitKeyboard(KeyboardAction.DOWN, PcKeyCode.SPACE.code, 0))
        assertFalse(client.submitMouse(5, 5, 0, 0, MouseButtons.LEFT))
        assertEquals(0, sent.size)

        // Send encrypted CONFIG with PC_INPUT = 0x0004.
        val cfgPlain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val cfgEnc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val cfgLen = FrameWriter.tryWriteConfig(
            cfgPlain,
            0,
            FrameHeader(ProtocolConstants.VERSION_1, MessageType.CONFIG, FrameFlags.RELIABLE, sessionId, 0L),
            ReliablePrefix(1, 0),
            ConfigPayload(125, 180, ConfigFeatures.PC_INPUT),
        )
        assertTrue(cfgLen > 0)
        assertTrue(hostSession.encrypt(cfgPlain, 0, cfgLen, cfgEnc, 0, sRes))
        client.onDatagramReceived(cfgEnc, sRes.bytesWritten)
        assertTrue(client.isPcInputActive)
        assertEquals(1, receivedConfigs.size)
        sent.clear()

        // Now KEYBOARD and MOUSE succeed.
        assertTrue(client.submitKeyboard(KeyboardAction.DOWN, PcKeyCode.SPACE.code, 0))
        assertTrue(client.submitMouse(10, -4, 0, 0, MouseButtons.LEFT))
        assertEquals(2, sent.size)

        // Coalescing within 8 ms blocks immediate second MOUSE send.
        assertTrue(client.submitMouse(2, 3, 0, 0, MouseButtons.LEFT))
        assertEquals(2, sent.size)

        // Release-all sends KEYBOARD UP and zero-button MOUSE.
        sent.clear()
        client.releaseAllPcInput()
        assertEquals(2, sent.size)
        val decPlain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val hdrRes = MutableHeaderResult()
        val types = sent.map { frame ->
            assertTrue(hostSession.tryDecrypt(frame, 0, frame.size, decPlain, 0, sRes))
            assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(decPlain, 0, sRes.bytesWritten, hdrRes))
            hdrRes.header.type
        }
        assertTrue(MessageType.KEYBOARD in types)
        assertTrue(MessageType.MOUSE in types)

        client.close()
        hostSession.close()
        phoneKp.close()
        hostKp.close()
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
