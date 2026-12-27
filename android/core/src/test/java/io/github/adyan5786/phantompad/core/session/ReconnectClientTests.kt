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

    @Test
    fun pcInput_windowFull_retriesKeyUpOnAckAndReleaseAll() {
        val (clock, hostSession, client, sent, sessionId, cleanup) = setupEstablishedPcInputClient()
        try {
            val sRes = MutableSessionResult()
            val decPlain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val hdrRes = MutableHeaderResult()
            val ackMsgIds = ArrayList<Int>()

            // Fill ControlChannel window (64 in-flight messages).
            repeat(64) {
                assertTrue(client.submitKeyboard(KeyboardAction.DOWN, PcKeyCode.A.code, 0))
            }
            assertEquals(64, sent.size)
            for (frame in sent) {
                assertTrue(hostSession.tryDecrypt(frame, 0, frame.size, decPlain, 0, sRes))
                assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(decPlain, 0, sRes.bytesWritten, hdrRes))
                assertEquals(ProtocolErrorCode.NONE, FrameReader.tryUnwrapReliable(decPlain, hdrRes))
                if (hdrRes.header.type == MessageType.KEYBOARD) {
                    ackMsgIds.add(hdrRes.reliable.msgId)
                }
            }
            assertEquals(64, ackMsgIds.size)
            sent.clear()

            // 65th KEY UP fails trySend (returns false) and must stay queued for retry.
            assertFalse(client.submitKeyboard(KeyboardAction.UP, PcKeyCode.A.code, 0))
            assertEquals(0, sent.size)

            // Ack one slot -> pending KEY UP is immediately retried and sent.
            sendEncryptedAck(client, hostSession, sessionId, ackMsgIds[0])
            val retryTypes = sent.mapNotNull { frame ->
                if (!hostSession.tryDecrypt(frame, 0, frame.size, decPlain, 0, sRes)) return@mapNotNull null
                if (FrameReader.tryReadHeader(decPlain, 0, sRes.bytesWritten, hdrRes) != ProtocolErrorCode.NONE) return@mapNotNull null
                if (FrameReader.tryUnwrapReliable(decPlain, hdrRes) != ProtocolErrorCode.NONE) return@mapNotNull null
                if (hdrRes.header.type == MessageType.KEYBOARD) {
                    val kb = FrameReaderPayloads.tryReadKeyboard(decPlain, hdrRes.bodyOffset, hdrRes.bodyLength)
                    if (kb.isOk) kb.value else null
                } else null
            }
            assertEquals(1, retryTypes.size)
            assertEquals(KeyboardAction.UP, retryTypes[0].action)
            assertEquals(PcKeyCode.A.code, retryTypes[0].keyCode)

            // Also verify releaseAllPcInput retries when window is full again.
            sent.clear()
            assertFalse(client.submitKeyboard(KeyboardAction.DOWN, PcKeyCode.B.code, 0))
            // Free 1 slot, press B, fill window with no room left.
            sendEncryptedAck(client, hostSession, sessionId, ackMsgIds[1])
            assertTrue(client.submitKeyboard(KeyboardAction.DOWN, PcKeyCode.B.code, 0))
            sent.clear()

            client.releaseAllPcInput()
            assertEquals(0, sent.size)

            // Ack one more slot -> queued releaseAll UP for B is emitted.
            sendEncryptedAck(client, hostSession, sessionId, ackMsgIds[2])
            val relUps = sent.mapNotNull { frame ->
                if (!hostSession.tryDecrypt(frame, 0, frame.size, decPlain, 0, sRes)) return@mapNotNull null
                if (FrameReader.tryReadHeader(decPlain, 0, sRes.bytesWritten, hdrRes) != ProtocolErrorCode.NONE) return@mapNotNull null
                if (FrameReader.tryUnwrapReliable(decPlain, hdrRes) != ProtocolErrorCode.NONE) return@mapNotNull null
                if (hdrRes.header.type == MessageType.KEYBOARD) {
                    val kb = FrameReaderPayloads.tryReadKeyboard(decPlain, hdrRes.bodyOffset, hdrRes.bodyLength)
                    if (kb.isOk) kb.value else null
                } else null
            }
            assertTrue(relUps.any { it.action == KeyboardAction.UP })
            clock.advanceMs(25L)
        } finally {
            cleanup()
        }
    }

    @Test
    fun pcInput_mouseButtonEdgesBypassCoalesceAndRepeatOnRelease() {
        val (clock, hostSession, client, sent, _, cleanup) = setupEstablishedPcInputClient()
        try {
            val sRes = MutableSessionResult()
            val decPlain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val hdrRes = MutableHeaderResult()

            // Initial move establishes send timestamp.
            assertTrue(client.submitMouse(4, 0, 0, 0, MouseButtons.NONE))
            assertEquals(1, sent.size)

            // Pure move within 8 ms is coalesced.
            clock.advanceMs(2L)
            assertTrue(client.submitMouse(3, 0, 0, 0, MouseButtons.NONE))
            assertEquals(1, sent.size)

            // Tap press + release within same 8 ms window both flush immediately.
            clock.advanceMs(1L)
            assertTrue(client.submitMouse(0, 0, 0, 0, MouseButtons.LEFT))
            assertEquals(2, sent.size)
            clock.advanceMs(1L)
            assertTrue(client.submitMouse(0, 0, 0, 0, MouseButtons.NONE))
            assertEquals(3, sent.size)

            // Advance 25 ms -> 2 redundant zero-delta button-up repeats fire (at +10 ms and +20 ms).
            clock.advanceMs(25L)
            assertEquals(5, sent.size)

            val mousePayloads = sent.map { frame ->
                assertTrue(hostSession.tryDecrypt(frame, 0, frame.size, decPlain, 0, sRes))
                assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(decPlain, 0, sRes.bytesWritten, hdrRes))
                assertEquals(MessageType.MOUSE, hdrRes.header.type)
                val parsed = FrameReaderPayloads.tryReadMouse(decPlain, hdrRes.payloadOffset, hdrRes.payloadLength)
                assertTrue(parsed.isOk)
                parsed.value!!
            }
            assertEquals(MouseButtons.LEFT, mousePayloads[1].buttons)
            assertEquals(MouseButtons.NONE, mousePayloads[2].buttons)
            assertEquals(0, mousePayloads[3].dx.toInt())
            assertEquals(0, mousePayloads[3].dy.toInt())
            assertEquals(MouseButtons.NONE, mousePayloads[3].buttons)
            assertEquals(0, mousePayloads[4].dx.toInt())
            assertEquals(0, mousePayloads[4].dy.toInt())
            assertEquals(MouseButtons.NONE, mousePayloads[4].buttons)
        } finally {
            cleanup()
        }
    }

    @Test
    fun pcInput_configDisableClearsPendingKeyboardFrames() {
        val (clock, hostSession, client, sent, sessionId, cleanup) = setupEstablishedPcInputClient()
        try {
            assertTrue(client.submitKeyboard(KeyboardAction.DOWN, PcKeyCode.W.code, 0))
            assertEquals(1, sent.size)
            sent.clear()

            // Disable PC_INPUT via CONFIG.
            val cfgPlain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val cfgEnc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val sRes = MutableSessionResult()
            val cfgLen = FrameWriter.tryWriteConfig(
                cfgPlain,
                0,
                FrameHeader(ProtocolConstants.VERSION_1, MessageType.CONFIG, FrameFlags.RELIABLE, sessionId, 0L),
                ReliablePrefix(2, 0),
                ConfigPayload(125, 180, ConfigFeatures.NONE),
            )
            assertTrue(cfgLen > 0)
            assertTrue(hostSession.encrypt(cfgPlain, 0, cfgLen, cfgEnc, 0, sRes))
            client.onDatagramReceived(cfgEnc, sRes.bytesWritten)
            assertFalse(client.isPcInputActive)
            sent.clear()

            // Advance past ControlChannel retransmit delays -> no KEYBOARD retries emitted.
            clock.advanceMs(500L)
            val decPlain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val hdrRes = MutableHeaderResult()
            val keyboardRetries = sent.count { frame ->
                hostSession.tryDecrypt(frame, 0, frame.size, decPlain, 0, sRes) &&
                    FrameReader.tryReadHeader(decPlain, 0, sRes.bytesWritten, hdrRes) == ProtocolErrorCode.NONE &&
                    hdrRes.header.type == MessageType.KEYBOARD
            }
            assertEquals(0, keyboardRetries)
        } finally {
            cleanup()
        }
    }

    @Test
    fun pcInput_continuous125HzMouseDragWithStateHeartbeats_staysConnectedAndClearsLatches() {
        val (clock, hostSession, client, sent, sessionId, cleanup) = setupEstablishedPcInputClient()
        try {
            val decPlain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val hdrRes = MutableHeaderResult()
            val sRes = MutableSessionResult()
            var mouseCount = 0
            var stateCount = 0
            var prevWireCounter = 0L
            var lastStateWireCounter = 0L

            // Press A briefly to test tap latch clearing via translated wire-counter ACK.
            client.submitState(PadButtons.A, 0, 0, 0, 0, 0, 0)
            clock.advanceMs(10L)
            client.submitState(PadButtons.NONE, 0, 0, 0, 0, 0, 0)

            // 3.2 seconds at 8 ms steps (125 Hz) = 400 mouse deltas alongside ~33 ms STATE heartbeats.
            for (step in 1..400) {
                clock.advanceMs(8L)
                client.submitMouse(dx = 2, dy = -1, scrollX = 0, scrollY = 0, buttons = MouseButtons.NONE)
            }

            assertTrue("Client must stay established during continuous mouse drag", client.isEstablished)
            assertTrue("Sender must remain running", client.isSenderRunning)

            for (frame in sent) {
                assertTrue("Host must decrypt every frame without replay failure", hostSession.tryDecrypt(frame, 0, frame.size, decPlain, 0, sRes))
                assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadHeader(decPlain, 0, sRes.bytesWritten, hdrRes))
                assertTrue(
                    "Wire counter must strictly increase (prev=$prevWireCounter, cur=${hdrRes.header.counter})",
                    hdrRes.header.counter > prevWireCounter,
                )
                prevWireCounter = hdrRes.header.counter
                when (hdrRes.header.type) {
                    MessageType.MOUSE -> mouseCount++
                    MessageType.STATE -> {
                        stateCount++
                        lastStateWireCounter = hdrRes.header.counter
                    }
                    else -> Unit
                }
            }

            assertTrue("Expected ~400 mouse frames, got $mouseCount", mouseCount >= 390)
            assertTrue("Expected STATE heartbeats alongside mouse drag, got $stateCount", stateCount >= 90)
            assertTrue(lastStateWireCounter > 0L)

            // Host ACKs the last STATE frame using its wire counter -> client translates back to stateSeq and clears latch.
            val ackPlain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val ackEnc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val ackLen = FrameWriter.tryWriteAck(
                ackPlain,
                0,
                FrameHeader(ProtocolConstants.VERSION_1, MessageType.ACK, FrameFlags.NONE, sessionId, 0L),
                AckPayload(lastStateWireCounter, 0L, stateCount.toLong(), 0L, 0L, 0, 0, 0),
            )
            assertTrue(ackLen > 0)
            assertTrue(hostSession.encrypt(ackPlain, 0, ackLen, ackEnc, 0, sRes))
            sent.clear()
            client.onDatagramReceived(ackEnc, sRes.bytesWritten)

            // Subsequent heartbeat should carry no stuck latch.
            clock.advanceMs(40L)
            val nextState = sent.firstOrNull { frame ->
                hostSession.tryDecrypt(frame, 0, frame.size, decPlain, 0, sRes) &&
                    FrameReader.tryReadHeader(decPlain, 0, sRes.bytesWritten, hdrRes) == ProtocolErrorCode.NONE &&
                    hdrRes.header.type == MessageType.STATE
            }
            assertNotNull(nextState)
            val stateHdr = MutableFrameHeader()
            val statePayload = MutableStatePayload()
            assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadStateFrame(decPlain, 0, sRes.bytesWritten, stateHdr, statePayload))
            assertEquals(PadButtons.NONE, statePayload.latch)
        } finally {
            cleanup()
        }
    }

    @Test
    fun pcInput_firstKeyboardFramesUseMsgId1AndIncludeVolumeKeys() {
        val (clock, hostSession, client, sent, sessionId, cleanup) = setupEstablishedPcInputClient()
        try {
            assertTrue(client.submitKeyboard(KeyboardAction.DOWN, PcKeyCode.VOLUME_UP.code, 0))
            assertTrue(client.submitKeyboard(KeyboardAction.UP, PcKeyCode.VOLUME_UP.code, 0))
            assertTrue(client.submitKeyboard(KeyboardAction.DOWN, PcKeyCode.VOLUME_DOWN.code, 0))
            assertTrue(client.submitKeyboard(KeyboardAction.UP, PcKeyCode.VOLUME_DOWN.code, 0))

            val decPlain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val hdrRes = MutableHeaderResult()
            val sRes = MutableSessionResult()
            val msgIds = ArrayList<Int>()
            val keyCodes = ArrayList<Int>()

            for (frame in sent) {
                if (!hostSession.tryDecrypt(frame, 0, frame.size, decPlain, 0, sRes)) continue
                if (FrameReader.tryReadHeader(decPlain, 0, sRes.bytesWritten, hdrRes) != ProtocolErrorCode.NONE) continue
                if (hdrRes.header.type != MessageType.KEYBOARD) continue
                assertEquals(ProtocolErrorCode.NONE, FrameReader.tryUnwrapReliable(decPlain, hdrRes))
                msgIds.add(hdrRes.reliable.msgId)
                val kb = FrameReaderPayloads.tryReadKeyboard(decPlain, hdrRes.bodyOffset, hdrRes.bodyLength)
                assertTrue(kb.isOk)
                keyCodes.add(kb.value!!.keyCode)
            }

            assertEquals(listOf(1, 2, 3, 4), msgIds)
            assertEquals(
                listOf(PcKeyCode.VOLUME_UP.code, PcKeyCode.VOLUME_UP.code, PcKeyCode.VOLUME_DOWN.code, PcKeyCode.VOLUME_DOWN.code),
                keyCodes,
            )

            // Ack all 4 frames so no retries linger.
            for (id in msgIds) sendEncryptedAck(client, hostSession, sessionId, id)
            clock.advanceMs(200L)
        } finally {
            cleanup()
        }
    }

    private data class PcInputFixture(
        val clock: FakeClock,
        val hostSession: SecureSession,
        val client: ReconnectClient,
        val sent: ArrayList<ByteArray>,
        val sessionId: Long,
        val cleanup: () -> Unit,
    )

    private fun setupEstablishedPcInputClient(): PcInputFixture {
        val clock = FakeClock()
        val phoneKp = SecureSession.generateStaticKeyPair()
        val hostKp = SecureSession.generateStaticKeyPair()
        val keyStore = InMemoryKeyStore(IdentityKeyPair(phoneKp.publicKey, phoneKp.privateKey))
        val hostRecord = PairedHostRecord.create("HostA", hostKp.publicKey, mapOf(LinkKind.WIFI to "192.168.1.50:45821"))
        keyStore.savePairedHost(hostRecord)

        val sessionId = 0x55667788L
        val hostSession = SecureSession.createReconnectResponder(
            hostKp,
            expectedRemoteStaticPublicKey = phoneKp.publicKey,
            sessionId = sessionId,
            versionRange = ProtocolVersionRange(1, 1),
        )
        val sent = ArrayList<ByteArray>()
        val client = ReconnectClient(
            keyStore = keyStore,
            clock = clock,
            hostRecord = hostRecord,
            onTransmit = { bytes, len -> sent.add(bytes.copyOf(len)) },
            onConnected = {},
            onFailed = {},
        )
        client.start()
        val hsReadRes = HandshakeFrameReadResult()
        assertTrue(hostSession.tryReadHandshakeFrame(sent[0], 0, sent[0].size, hsReadRes))
        val m1 = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        assertTrue(hostSession.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, m1, 0, sRes))
        client.onDatagramReceived(m1, sRes.bytesWritten)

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
        sent.clear()
        return PcInputFixture(clock, hostSession, client, sent, sessionId) {
            client.close()
            hostSession.close()
            phoneKp.close()
            hostKp.close()
        }
    }

    private fun sendEncryptedAck(client: ReconnectClient, hostSession: SecureSession, sessionId: Long, ackMsgId: Int) {
        val ackPlain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val ackEnc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sRes = MutableSessionResult()
        val ackLen = FrameWriter.tryWriteAck(
            ackPlain,
            0,
            FrameHeader(ProtocolConstants.VERSION_1, MessageType.ACK, FrameFlags.NONE, sessionId, 0L),
            AckPayload(0L, 0L, 0L, 0L, 0L, 0, 0, ackMsgId),
        )
        assertTrue(ackLen > 0)
        assertTrue(hostSession.encrypt(ackPlain, 0, ackLen, ackEnc, 0, sRes))
        client.onDatagramReceived(ackEnc, sRes.bytesWritten)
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
