package io.github.adyan5786.phantompad.core.session

import com.stonygrey.torann.KeyPair
import io.github.adyan5786.phantompad.core.protocol.AckPayload
import io.github.adyan5786.phantompad.core.protocol.ByePayload
import io.github.adyan5786.phantompad.core.protocol.ByeReason
import io.github.adyan5786.phantompad.core.protocol.ErrorPayload
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.FrameReaderPayloads
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.HsPattern
import io.github.adyan5786.phantompad.core.protocol.LayoutPayload
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MutableHeaderResult
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.protocol.ReliablePrefix
import io.github.adyan5786.phantompad.core.time.FakeClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import io.github.adyan5786.phantompad.core.trust.IKeyStore
import io.github.adyan5786.phantompad.core.trust.IdentityKeyPair
import io.github.adyan5786.phantompad.core.trust.IdentityKeySupport
import io.github.adyan5786.phantompad.core.trust.KeyStoreCorruptionListener
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingClientTests {

    @Test
    fun accept_bothConfirm_persistsHostAndMatchesComparisonCode() {
        val clock = FakeClock()
        val keyStore = InMemoryKeyStore()
        val net = InMemoryBus()
        val host = TestHostPairer(clock, "Desktop-Host", net)

        var phoneCode6: String? = null
        var succeededRecord: PairedHostRecord? = null
        var failedMsg: String? = null

        val client = PairingClient(
            keyStore = keyStore,
            clock = clock,
            deviceName = "Pixel 9",
            hostAddressHint = LinkKind.WIFI to "192.168.1.50:45821",
            onTransmit = { bytes, len -> net.sendToHost("phone1", bytes.copyOf(len)) },
            onCodeReady = { code -> phoneCode6 = code },
            onSucceeded = { record -> succeededRecord = record },
            onFailed = { err -> failedMsg = err },
        )
        net.phoneHandlers["phone1"] = { data -> client.onDatagramReceived(data, data.size) }

        host.openWindow()
        client.start()
        net.pump()

        assertNotNull(phoneCode6)
        assertEquals(6, phoneCode6!!.length)
        assertEquals(host.activeCode6, phoneCode6)
        assertEquals("Pixel 9", host.activeDeviceName)
        assertTrue(keyStore.getPairedHosts().isEmpty())
        assertFalse(host.isPersisted)

        assertTrue(client.confirm())
        net.pump()
        assertTrue(keyStore.getPairedHosts().isEmpty()) // host hasn't confirmed yet

        host.confirmActive()
        net.pump()

        assertEquals(null, failedMsg)
        assertNotNull(succeededRecord)
        assertEquals(1, keyStore.getPairedHosts().size)
        assertEquals("Desktop-Host", succeededRecord!!.name)
        assertEquals("192.168.1.50:45821", succeededRecord!!.lastAddresses[LinkKind.WIFI])
        assertArrayEquals(host.hostStatic.publicKey, succeededRecord!!.publicKey)
        assertTrue(host.isPersisted)

        client.close()
        host.close()
    }

    @Test
    fun declineOnHost_failsWithoutPersisting() {
        val clock = FakeClock()
        val keyStore = InMemoryKeyStore()
        val net = InMemoryBus()
        val host = TestHostPairer(clock, "Desktop-Host", net)

        var failedMsg: String? = null
        var succeeded: PairedHostRecord? = null

        val client = PairingClient(
            keyStore = keyStore,
            clock = clock,
            deviceName = "Pixel 9",
            onTransmit = { bytes, len -> net.sendToHost("phone1", bytes.copyOf(len)) },
            onCodeReady = {},
            onSucceeded = { succeeded = it },
            onFailed = { failedMsg = it },
        )
        net.phoneHandlers["phone1"] = { data -> client.onDatagramReceived(data, data.size) }

        host.openWindow()
        client.start()
        net.pump()

        client.confirm()
        net.pump()
        host.declineActive()
        net.pump()

        assertNotNull(failedMsg)
        assertEquals(null, succeeded)
        assertTrue(keyStore.getPairedHosts().isEmpty())
        assertFalse(host.isPersisted)
        assertEquals(1, host.failedAttempts)

        client.close()
        host.close()
    }

    @Test
    fun declineOnPhone_failsWithoutPersisting() {
        val clock = FakeClock()
        val keyStore = InMemoryKeyStore()
        val net = InMemoryBus()
        val host = TestHostPairer(clock, "Desktop-Host", net)

        var failedMsg: String? = null
        var succeeded: PairedHostRecord? = null

        val client = PairingClient(
            keyStore = keyStore,
            clock = clock,
            deviceName = "Pixel 9",
            onTransmit = { bytes, len -> net.sendToHost("phone1", bytes.copyOf(len)) },
            onCodeReady = {},
            onSucceeded = { succeeded = it },
            onFailed = { failedMsg = it },
        )
        net.phoneHandlers["phone1"] = { data -> client.onDatagramReceived(data, data.size) }

        host.openWindow()
        client.start()
        net.pump()

        host.confirmActive()
        net.pump()
        client.cancel()
        net.pump()

        assertNotNull(failedMsg)
        assertEquals(null, succeeded)
        assertTrue(keyStore.getPairedHosts().isEmpty())
        assertFalse(host.isPersisted)
        assertEquals(1, host.failedAttempts)

        client.close()
        host.close()
    }

    @Test
    fun timeout120Seconds_closesWindowAndFailsActiveRequest() {
        val clock = FakeClock()
        val keyStore = InMemoryKeyStore()
        val net = InMemoryBus()
        val host = TestHostPairer(clock, "Desktop-Host", net)

        var failedMsg: String? = null
        val client = PairingClient(
            keyStore = keyStore,
            clock = clock,
            deviceName = "Pixel 9",
            onTransmit = { bytes, len -> net.sendToHost("phone1", bytes.copyOf(len)) },
            onCodeReady = {},
            onSucceeded = {},
            onFailed = { failedMsg = it },
        )
        net.phoneHandlers["phone1"] = { data -> client.onDatagramReceived(data, data.size) }

        host.openWindow()
        client.start()
        net.pump()

        clock.advanceMs(119_000L)
        assertTrue(host.windowOpen)

        clock.advanceMs(1_000L)
        net.pump()

        assertFalse(host.windowOpen)
        assertNotNull(failedMsg)
        assertTrue(keyStore.getPairedHosts().isEmpty())
        assertFalse(host.isPersisted)

        client.close()
        host.close()
    }

    @Test
    fun threeAttemptLimit_closesWindowAfterThreeDeclines() {
        val clock = FakeClock()
        val keyStore = InMemoryKeyStore()
        val net = InMemoryBus()
        val host = TestHostPairer(clock, "Desktop-Host", net)
        host.openWindow()

        for (i in 1..3) {
            var failedMsg: String? = null
            val clientId = "phone$i"
            val client = PairingClient(
                keyStore = keyStore,
                clock = clock,
                deviceName = "Phone $i",
                onTransmit = { bytes, len -> net.sendToHost(clientId, bytes.copyOf(len)) },
                onCodeReady = {},
                onSucceeded = {},
                onFailed = { failedMsg = it },
            )
            net.phoneHandlers[clientId] = { data -> client.onDatagramReceived(data, data.size) }
            client.start()
            net.pump()
            host.declineActive()
            net.pump()
            assertNotNull(failedMsg)
            assertEquals(i, host.failedAttempts)
            client.close()
        }

        assertFalse(host.windowOpen)

        var fourthFailed: String? = null
        val client4 = PairingClient(
            keyStore = keyStore,
            clock = clock,
            deviceName = "Phone 4",
            onTransmit = { bytes, len -> net.sendToHost("phone4", bytes.copyOf(len)) },
            onCodeReady = {},
            onSucceeded = {},
            onFailed = { fourthFailed = it },
        )
        net.phoneHandlers["phone4"] = { data -> client4.onDatagramReceived(data, data.size) }
        client4.start()
        net.pump()
        assertTrue(fourthFailed!!.contains("closed", ignoreCase = true))

        client4.close()
        host.close()
    }

    @Test
    fun mismatchedCodes_simulatedMitm_failsWithoutPersisting() {
        val clock = FakeClock()
        val keyStore = InMemoryKeyStore()
        val net = InMemoryBus()
        val host = TestHostPairer(clock, "Desktop-Host", net)

        var phoneCode: String? = null
        var failedMsg: String? = null
        val mitmKp = SecureSession.generateStaticKeyPair()
        val mitmHostKp = SecureSession.generateStaticKeyPair()
        val mitmAsHost = SecureSession.createPairingResponder(mitmKp)
        val mitmAsPhone = SecureSession.createPairingInitiator(mitmHostKp)

        val client = PairingClient(
            keyStore = keyStore,
            clock = clock,
            deviceName = "VictimPhone",
            onTransmit = { bytes, len ->
                val copy = bytes.copyOf(len)
                val hr = MutableHeaderResult()
                if (FrameReader.tryReadHeader(copy, 0, copy.size, hr) == ProtocolErrorCode.NONE &&
                    hr.header.type == MessageType.HS_MSG &&
                    FrameReader.tryUnwrapReliable(copy, hr) == ProtocolErrorCode.NONE
                ) {
                    val hs = FrameReaderPayloads.tryReadHsMsg(copy, hr.bodyOffset, hr.bodyLength).value!!
                    if (hs.msgIndex == 0) {
                        mitmAsHost.tryReadHandshakeMessage(HsPattern.XX, 0, hs.noiseBytes)
                        val m1 = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        val sRes = MutableSessionResult()
                        mitmAsHost.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, m1, 0, sRes)
                        net.sendToPhone("phone1", m1.copyOf(sRes.bytesWritten))

                        val hostM0 = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                        mitmAsPhone.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, hostM0, 0, sRes)
                        net.sendToHost("mitm", hostM0.copyOf(sRes.bytesWritten))
                        return@PairingClient
                    }
                    if (hs.msgIndex == 2) {
                        mitmAsHost.tryReadHandshakeMessage(HsPattern.XX, 2, hs.noiseBytes)
                        return@PairingClient
                    }
                }
            },
            onCodeReady = { phoneCode = it },
            onSucceeded = {},
            onFailed = { failedMsg = it },
        )

        net.phoneHandlers["phone1"] = { data -> client.onDatagramReceived(data, data.size) }
        net.phoneHandlers["mitm"] = { data ->
            val rRes = HandshakeFrameReadResult()
            if (mitmAsPhone.tryReadHandshakeFrame(data, 0, data.size, rRes)) {
                val m2 = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                val sRes = MutableSessionResult()
                mitmAsPhone.tryWriteHandshakeFrame(ReliablePrefix(2, 0), 2L, m2, 0, sRes)
                net.sendToHost("mitm", m2.copyOf(sRes.bytesWritten))

                val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                val h = FrameHeader(ProtocolConstants.VERSION_1, MessageType.LAYOUT, FrameFlags.RELIABLE, mitmAsPhone.sessionId, 0L)
                val pLen = FrameWriter.tryWriteLayout(
                    plain, 0, h, ReliablePrefix(3, 0),
                    LayoutPayload(PairingCodec.PAIRING_LAYOUT_HASH, 0, 1, PairingCodec.encodeHelloName("VictimPhone")),
                )
                mitmAsPhone.encrypt(plain, 0, pLen, enc, 0, sRes)
                net.sendToHost("mitm", enc.copyOf(sRes.bytesWritten))
            }
        }

        host.openWindow()
        client.start()
        net.pump()

        assertNotNull(phoneCode)
        assertNotNull(host.activeCode6)
        assertNotEquals(phoneCode, host.activeCode6)

        client.cancel()
        host.declineActive()
        net.pump()

        assertNotNull(failedMsg)
        assertTrue(keyStore.getPairedHosts().isEmpty())
        assertFalse(host.isPersisted)

        mitmAsHost.close()
        mitmAsPhone.close()
        mitmKp.close()
        mitmHostKp.close()
        client.close()
        host.close()
    }

    @Test
    fun concurrentSecondPairingRequest_isRejectedWithoutDisruptingActiveRequest() {
        val clock = FakeClock()
        val keyStore1 = InMemoryKeyStore()
        val keyStore2 = InMemoryKeyStore()
        val net = InMemoryBus()
        val host = TestHostPairer(clock, "Desktop-Host", net)

        var p1Code: String? = null
        var p1Succeeded: PairedHostRecord? = null
        var p2Failed: String? = null

        val client1 = PairingClient(
            keyStore = keyStore1,
            clock = clock,
            deviceName = "PhoneOne",
            onTransmit = { bytes, len -> net.sendToHost("phone1", bytes.copyOf(len)) },
            onCodeReady = { p1Code = it },
            onSucceeded = { p1Succeeded = it },
            onFailed = {},
        )
        val client2 = PairingClient(
            keyStore = keyStore2,
            clock = clock,
            deviceName = "PhoneTwo",
            onTransmit = { bytes, len -> net.sendToHost("phone2", bytes.copyOf(len)) },
            onCodeReady = {},
            onSucceeded = {},
            onFailed = { p2Failed = it },
        )
        net.phoneHandlers["phone1"] = { data -> client1.onDatagramReceived(data, data.size) }
        net.phoneHandlers["phone2"] = { data -> client2.onDatagramReceived(data, data.size) }

        host.openWindow()
        client1.start()
        net.pump()
        assertNotNull(p1Code)

        // Concurrent request from client2 is rejected with BUSY.
        client2.start()
        net.pump()
        assertNotNull(p2Failed)
        assertTrue(p2Failed!!.contains("busy", ignoreCase = true))
        assertTrue(keyStore2.getPairedHosts().isEmpty())

        // First request completes normally.
        client1.confirm()
        host.confirmActive()
        net.pump()
        assertNotNull(p1Succeeded)
        assertEquals(1, keyStore1.getPairedHosts().size)

        client1.close()
        client2.close()
        host.close()
    }

    private class InMemoryBus {
        val phoneHandlers = HashMap<String, (ByteArray) -> Unit>()
        var hostHandler: ((String, ByteArray) -> Unit)? = null
        private val queue = ArrayDeque<() -> Unit>()

        fun sendToHost(fromId: String, data: ByteArray) {
            queue.addLast { hostHandler?.invoke(fromId, data) }
        }

        fun sendToPhone(toId: String, data: ByteArray) {
            queue.addLast { phoneHandlers[toId]?.invoke(data) }
        }

        fun pump() {
            var guard = 0
            while (queue.isNotEmpty() && guard++ < 500) {
                queue.removeFirst().invoke()
            }
        }
    }

    private class InMemoryKeyStore : IKeyStore {
        private var identity: IdentityKeyPair? = null
        private val hosts = ArrayList<PairedHostRecord>()

        override fun setCorruptionListener(listener: KeyStoreCorruptionListener?) {}
        override fun getIdentityKeyPair(): IdentityKeyPair? = identity
        override fun saveIdentityKeyPair(identity: IdentityKeyPair) { this.identity = identity }
        override fun getOrCreateIdentityKeyPair(): IdentityKeyPair =
            identity ?: IdentityKeySupport.generateKeyPair().also { identity = it }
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

    private class TestHostPairer(
        private val clock: FakeClock,
        private val hostName: String,
        private val bus: InMemoryBus,
    ) : AutoCloseable {
        val hostStatic: KeyPair = SecureSession.generateStaticKeyPair()
        var windowOpen: Boolean = false
        var failedAttempts: Int = 0
        var activePeer: String? = null
        var activeDeviceName: String? = null
        var activeCode6: String? = null
        var isPersisted: Boolean = false

        private var session: SecureSession? = null
        private var hostConfirmed: Boolean = false
        private var phoneConfirmed: Boolean = false
        private var expiryTask: ScheduledTask? = null
        private var msgId: Int = 1

        init {
            bus.hostHandler = { from, data -> onDatagram(from, data) }
        }

        fun openWindow() {
            expiryTask?.cancel()
            windowOpen = true
            failedAttempts = 0
            expiryTask = clock.schedule(120_000_000_000L) {
                windowOpen = false
                val peer = activePeer
                if (peer != null) {
                    sendTerminal(peer, ProtocolErrorCode.TIMEOUT)
                    clearActive()
                }
            }
        }

        fun confirmActive() {
            val peer = activePeer ?: return
            hostConfirmed = true
            sendEncryptedOp(peer, PairingOp.CONFIRM)
            tryComplete(peer)
        }

        fun declineActive() {
            val peer = activePeer ?: return
            sendTerminal(peer, ProtocolErrorCode.AUTH_FAILED)
            clearActive()
            failedAttempts++
            if (failedAttempts >= 3) {
                windowOpen = false
                expiryTask?.cancel()
            }
        }

        private fun onDatagram(from: String, data: ByteArray) {
            val hr = MutableHeaderResult()
            if (FrameReader.tryReadHeader(data, 0, data.size, hr) != ProtocolErrorCode.NONE) return
            val hdr = hr.header

            if ((hdr.flags and FrameFlags.ENCRYPTED) == 0) {
                if (hdr.type == MessageType.HS_MSG &&
                    FrameReader.tryUnwrapReliable(data, hr) == ProtocolErrorCode.NONE
                ) {
                    val hs = FrameReaderPayloads.tryReadHsMsg(data, hr.bodyOffset, hr.bodyLength).value!!
                    if (hs.msgIndex == 0) {
                        if (!windowOpen) {
                            sendError(from, ProtocolErrorCode.INVALID_SESSION)
                            return
                        }
                        if (activePeer != null && activePeer != from) {
                            sendError(from, ProtocolErrorCode.BUSY)
                            return
                        }
                        if (activePeer == null) {
                            activePeer = from
                            session = SecureSession.createPairingResponder(hostStatic)
                            session!!.tryReadHandshakeMessage(HsPattern.XX, 0, hs.noiseBytes)
                            val m1 = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                            val sRes = MutableSessionResult()
                            session!!.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, m1, 0, sRes)
                            bus.sendToPhone(from, m1.copyOf(sRes.bytesWritten))
                        }
                    } else if (hs.msgIndex == 2 && activePeer == from) {
                        val s = session ?: return
                        s.tryReadHandshakeMessage(HsPattern.XX, 2, hs.noiseBytes)
                        activeCode6 = s.comparisonCode
                        sendEncryptedAck(from, hr.reliable.msgId)
                        sendEncryptedHello(from)
                    }
                }
                return
            }

            val s = session ?: return
            if (activePeer != from || !s.isEstablished) return
            val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val decRes = MutableSessionResult()
            if (!s.tryDecrypt(data, 0, data.size, plain, 0, decRes)) return

            val innerHr = MutableHeaderResult()
            if (FrameReader.tryReadHeader(plain, 0, decRes.bytesWritten, innerHr) != ProtocolErrorCode.NONE) return
            if (FrameReader.tryUnwrapReliable(plain, innerHr) != ProtocolErrorCode.NONE) return

            if (innerHr.header.type == MessageType.ACK) return
            if ((innerHr.header.flags and FrameFlags.RELIABLE) != 0) {
                sendEncryptedAck(from, innerHr.reliable.msgId)
            }
            if (innerHr.header.type == MessageType.BYE) {
                clearActive()
                failedAttempts++
                if (failedAttempts >= 3) {
                    windowOpen = false
                    expiryTask?.cancel()
                }
                return
            }
            if (innerHr.header.type == MessageType.LAYOUT) {
                val layout = FrameReaderPayloads.tryReadLayout(plain, innerHr.bodyOffset, innerHr.bodyLength).value!!
                val decoded = PairingCodec.tryDecode(layout) ?: return
                when (decoded.op) {
                    PairingOp.HELLO_NAME -> activeDeviceName = decoded.name
                    PairingOp.CONFIRM -> {
                        phoneConfirmed = true
                        tryComplete(from)
                    }
                    PairingOp.COMMIT -> Unit
                }
            }
        }

        private fun tryComplete(peer: String) {
            if (hostConfirmed && phoneConfirmed) {
                isPersisted = true
                sendEncryptedOp(peer, PairingOp.COMMIT)
                windowOpen = false
                expiryTask?.cancel()
            }
        }

        private fun sendEncryptedHello(peer: String) {
            sendEncryptedLayout(peer, PairingCodec.encodeHelloName(hostName))
        }

        private fun sendEncryptedOp(peer: String, op: PairingOp) {
            sendEncryptedLayout(peer, PairingCodec.encodeOp(op))
        }

        private fun sendEncryptedLayout(peer: String, chunk: ByteArray) {
            val s = session ?: return
            val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val h = FrameHeader(ProtocolConstants.VERSION_1, MessageType.LAYOUT, FrameFlags.RELIABLE, s.sessionId, 0L)
            val pLen = FrameWriter.tryWriteLayout(plain, 0, h, ReliablePrefix(msgId++, 0), LayoutPayload(PairingCodec.PAIRING_LAYOUT_HASH, 0, 1, chunk))
            val res = MutableSessionResult()
            s.encrypt(plain, 0, pLen, enc, 0, res)
            bus.sendToPhone(peer, enc.copyOf(res.bytesWritten))
        }

        private fun sendEncryptedAck(peer: String, ackMsgId: Int) {
            val s = session ?: return
            val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val h = FrameHeader(ProtocolConstants.VERSION_1, MessageType.ACK, FrameFlags.NONE, s.sessionId, 0L)
            val pLen = FrameWriter.tryWriteAck(plain, 0, h, AckPayload(0L, 0L, 0L, 0L, 0L, 0, 0, ackMsgId))
            val res = MutableSessionResult()
            s.encrypt(plain, 0, pLen, enc, 0, res)
            bus.sendToPhone(peer, enc.copyOf(res.bytesWritten))
        }

        private fun sendTerminal(peer: String, code: ProtocolErrorCode) {
            val s = session
            if (s != null && s.isEstablished) {
                val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                val h = FrameHeader(ProtocolConstants.VERSION_1, MessageType.BYE, FrameFlags.RELIABLE, s.sessionId, 0L)
                val pLen = FrameWriter.tryWriteBye(plain, 0, h, ByePayload(ByeReason.USER, code.code), ReliablePrefix(msgId++, 0))
                val res = MutableSessionResult()
                s.encrypt(plain, 0, pLen, enc, 0, res)
                bus.sendToPhone(peer, enc.copyOf(res.bytesWritten))
            } else {
                sendError(peer, code)
            }
        }

        private fun sendError(peer: String, code: ProtocolErrorCode) {
            val buf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val h = FrameHeader(ProtocolConstants.VERSION_1, MessageType.ERROR, FrameFlags.NONE, 0L, 0L)
            val len = FrameWriter.tryWriteError(buf, 0, h, ErrorPayload(code.code, MessageType.HS_MSG.code, 1, 1, 1, 0, 0L))
            bus.sendToPhone(peer, buf.copyOf(len))
        }

        private fun clearActive() {
            activePeer = null
            activeDeviceName = null
            activeCode6 = null
            hostConfirmed = false
            phoneConfirmed = false
            session?.close()
            session = null
        }

        override fun close() {
            expiryTask?.cancel()
            session?.close()
            hostStatic.close()
        }
    }
}
