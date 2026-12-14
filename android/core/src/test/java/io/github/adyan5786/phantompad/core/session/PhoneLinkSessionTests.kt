package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.protocol.AckPayload
import io.github.adyan5786.phantompad.core.protocol.ByeReason
import io.github.adyan5786.phantompad.core.protocol.FaultSim
import io.github.adyan5786.phantompad.core.protocol.FaultSimOptions
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.FrameReaderPayloads
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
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
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneLinkSessionTests {

    @Test
    fun suspendForeground_autoResumes_andUserDisconnect_sendsByeUser_neverAutoReconnects_gatesHardware() {
        val h = TestHarness()
        assertFalse(h.link.isSensorsActive)
        assertFalse(h.link.isSenderRunning)
        assertFalse(h.link.isLocksHeld)

        assertTrue(h.link.connect())
        assertEquals(PhoneSessionState.Active, h.link.state)
        assertTrue(h.link.isSensorsActive)
        assertTrue(h.link.isSenderRunning)
        assertTrue(h.link.isLocksHeld)
        assertEquals(1, h.host.statesReceived)

        // Screen off -> BYE(SUSPEND), sensors/sender/locks off
        h.link.onScreenOff()
        assertEquals(PhoneSessionState.Suspended, h.link.state)
        assertEquals(listOf(ByeReason.SUSPEND), h.host.receivedByes)
        assertFalse(h.link.isSensorsActive)
        assertFalse(h.link.isSenderRunning)
        assertFalse(h.link.isLocksHeld)

        // Foreground -> fast-path auto-resume
        h.link.onAppForeground()
        assertEquals(PhoneSessionState.Active, h.link.state)
        assertTrue(h.link.isSensorsActive)
        assertTrue(h.link.isSenderRunning)
        assertTrue(h.link.isLocksHeld)
        assertTrue(h.host.handshakesCompleted >= 2)

        // User disconnect -> BYE(USER), Home, never auto-reconnects
        h.link.userDisconnect()
        assertEquals(PhoneSessionState.Home, h.link.state)
        assertEquals(EndReason.USER, h.link.lastEndReason)
        assertFalse(h.link.canAutoReconnect)
        assertEquals(listOf(ByeReason.SUSPEND, ByeReason.USER), h.host.receivedByes)
        assertFalse(h.link.isSensorsActive)
        assertFalse(h.link.isSenderRunning)
        assertFalse(h.link.isLocksHeld)

        val txBefore = h.txCount
        h.link.onAppForeground()
        h.link.onUserTouch()
        assertEquals(PhoneSessionState.Home, h.link.state)
        assertEquals(txBefore, h.txCount)

        h.close()
    }

    @Test
    fun idleTimer_sendsByeIdle_showsPausedOverlay_andFirstTouchResumes() {
        assertEquals(300_000L, PhoneSessionOptions().idleTimeoutMs)
        val h = TestHarness(
            options = PhoneSessionOptions(
                ackTimeoutMs = 1_500L,
                idleTimeoutMs = 10_000L,
                giveUpTimeoutMs = 20_000L,
            ),
        )
        assertTrue(h.link.connect())
        assertEquals(PhoneSessionState.Active, h.link.state)

        // Keep link alive with heartbeats/ACKs for 10s with no user input -> IdleTimeout fires.
        repeat(9) {
            h.clock.advanceMs(1_000L)
            assertEquals(PhoneSessionState.Active, h.link.state)
        }
        h.clock.advanceMs(1_000L)

        assertEquals(PhoneSessionState.Idle, h.link.state)
        assertEquals(EndReason.IDLE, h.link.lastEndReason)
        assertEquals(listOf(ByeReason.IDLE), h.host.receivedByes)
        assertTrue(h.messages.any { it.first == SessionMessage.PAUSED_IDLE })
        assertFalse(h.link.isSensorsActive)
        assertFalse(h.link.isSenderRunning)
        assertFalse(h.link.isLocksHeld)

        // While Idle, submitInput is ignored.
        val txWhileIdle = h.txCount
        h.link.submitInput(PadButtons.A, 0, 0, 0, 0, 0, 0)
        assertEquals(txWhileIdle, h.txCount)

        // First touch resumes via fast-path reconnect and triggers socket rebind.
        val rebindsBefore = h.rebindCount
        h.link.onUserTouch()
        assertEquals(rebindsBefore + 1, h.rebindCount)
        assertEquals(PhoneSessionState.Active, h.link.state)
        assertTrue(h.link.isSensorsActive)
        assertTrue(h.link.isSenderRunning)
        assertTrue(h.link.isLocksHeld)
        assertTrue(h.host.handshakesCompleted >= 2)

        h.close()
    }

    @Test
    fun linkLoss_reconnectsWithBackoff_0_100_250_500_1000_then1sSteps_until20sHomeWithReason() {
        val h = TestHarness()
        assertTrue(h.link.connect())
        assertEquals(PhoneSessionState.Active, h.link.state)

        h.hsMsg0TimesMs.clear()
        h.host.blackout = true

        // 1.5s ACK timeout enters Reconnecting, turns off sensors/sender/locks.
        h.clock.advanceMs(1_500L)
        assertEquals(PhoneSessionState.Reconnecting, h.link.state)
        assertFalse(h.link.isSensorsActive)
        assertFalse(h.link.isSenderRunning)
        assertFalse(h.link.isLocksHeld)

        val tStartMs = h.clock.nowNs() / 1_000_000L
        // Advance 19_999 ms: still Reconnecting.
        h.clock.advanceMs(19_999L)
        assertEquals(PhoneSessionState.Reconnecting, h.link.state)
        assertFalse(h.link.isSensorsActive)
        assertFalse(h.link.isSenderRunning)
        assertFalse(h.link.isLocksHeld)

        // Advance 1 ms -> 20s GiveUp fires -> Home with reason.
        h.clock.advanceMs(1L)
        assertEquals(PhoneSessionState.Home, h.link.state)
        assertEquals(EndReason.LINK_LOSS, h.link.lastEndReason)
        assertFalse(h.link.isSensorsActive)
        assertFalse(h.link.isSenderRunning)
        assertFalse(h.link.isLocksHeld)
        assertTrue(h.messages.any { it.first == SessionMessage.RECONNECT_TIMED_OUT && it.second.isNotBlank() })

        // Verify backoff delays between attempts:
        // attempt1 at +0ms (timeout +250ms), attempt2 +100ms (350ms), attempt3 +250ms (850ms),
        // attempt4 +500ms (1600ms), attempt5 +1000ms (2850ms), attempt6 +1000ms (4100ms)...
        val relTimes = h.hsMsg0TimesMs.map { it - tStartMs }
        assertTrue("Expected at least 6 reconnect attempts, got ${relTimes.size}", relTimes.size >= 6)
        assertEquals(listOf(0L, 350L, 850L, 1_600L, 2_850L, 4_100L), relTimes.take(6))
        // Subsequent steps are 250ms timeout + 1000ms backoff = 1250ms apart.
        for (i in 6 until relTimes.size) {
            assertEquals(1_250L, relTimes[i] - relTimes[i - 1])
        }

        h.close()
    }

    @Test
    fun linkLoss_recoversWithin20sUnderFaultSim_reentersActive() {
        val h = TestHarness()
        assertTrue(h.link.connect())
        assertEquals(PhoneSessionState.Active, h.link.state)

        h.host.blackout = true
        h.clock.advanceMs(1_500L)
        assertEquals(PhoneSessionState.Reconnecting, h.link.state)
        h.clock.advanceMs(2_000L)
        assertEquals(PhoneSessionState.Reconnecting, h.link.state)

        // Link returns with FaultSim loss/jitter -> next attempt succeeds within 20s.
        h.host.blackout = false
        h.host.faultSim = FaultSim(FaultSimOptions(seed = 99, lossRate = 0.2, baseDelayMs = 4, jitterMs = 6))
        h.clock.advanceMs(5_000L)

        assertEquals(PhoneSessionState.Active, h.link.state)
        assertTrue(h.link.isSensorsActive)
        assertTrue(h.link.isSenderRunning)
        assertTrue(h.link.isLocksHeld)
        assertTrue(h.host.handshakesCompleted >= 2)

        h.close()
    }

    @Test
    fun networkChanged_whileActive_rebindsSocketBeforeReconnectTransmit() {
        val h = TestHarness()
        assertTrue(h.link.connect())
        assertEquals(PhoneSessionState.Active, h.link.state)
        assertEquals(0, h.rebindCount)

        h.events.clear()
        h.link.onNetworkChanged()
        // Advance past backoffDelayMs(1) = 100ms
        h.clock.advanceMs(100L)

        assertEquals(PhoneSessionState.Active, h.link.state)
        assertEquals(1, h.rebindCount)
        assertFalse(h.link.pendingSocketRebind)
        val rebindIdx = h.events.indexOf("rebind")
        val hsIdx = h.events.indexOfFirst { it.startsWith("tx:HS_MSG") }
        assertTrue("Expected rebind before HS_MSG, events=${h.events}", rebindIdx >= 0 && hsIdx > rebindIdx)

        h.close()
    }

    @Test
    fun appForeground_fromSuspended_rebindsSocketBeforeFastReconnectTransmit() {
        val h = TestHarness()
        assertTrue(h.link.connect())
        h.link.onScreenOff()
        assertEquals(PhoneSessionState.Suspended, h.link.state)
        assertEquals(0, h.rebindCount)

        h.events.clear()
        h.link.onAppForeground()

        assertEquals(PhoneSessionState.Active, h.link.state)
        assertEquals(1, h.rebindCount)
        assertFalse(h.link.pendingSocketRebind)
        val rebindIdx = h.events.indexOf("rebind")
        val hsIdx = h.events.indexOfFirst { it.startsWith("tx:HS_MSG") }
        assertTrue("Expected rebind before HS_MSG, events=${h.events}", rebindIdx >= 0 && hsIdx > rebindIdx)

        h.close()
    }

    @Test
    fun networkChanged_whileSuspended_recordsPendingRebind_andAppForegroundRebindsBeforeTransmit() {
        val h = TestHarness()
        assertTrue(h.link.connect())
        h.link.onAppBackground()
        assertEquals(PhoneSessionState.Suspended, h.link.state)
        assertFalse(h.link.pendingSocketRebind)

        // NetworkChanged while Suspended must not be dropped; must record pendingSocketRebind
        h.link.onNetworkChanged()
        assertEquals(PhoneSessionState.Suspended, h.link.state)
        assertTrue(h.link.pendingSocketRebind)
        assertEquals(0, h.rebindCount)

        h.events.clear()
        h.link.onAppForeground()

        assertEquals(PhoneSessionState.Active, h.link.state)
        assertEquals(1, h.rebindCount)
        assertFalse(h.link.pendingSocketRebind)
        val rebindIdx = h.events.indexOf("rebind")
        val hsIdx = h.events.indexOfFirst { it.startsWith("tx:HS_MSG") }
        assertTrue("Expected rebind before HS_MSG, events=${h.events}", rebindIdx >= 0 && hsIdx > rebindIdx)

        h.close()
    }

    @Test
    fun linkLoss_ackTimeout_doesNotRebindSocket() {
        val h = TestHarness()
        assertTrue(h.link.connect())
        h.host.blackout = true

        h.clock.advanceMs(1_500L)
        assertEquals(PhoneSessionState.Reconnecting, h.link.state)
        h.clock.advanceMs(500L)

        assertEquals(0, h.rebindCount)
        assertFalse(h.link.pendingSocketRebind)

        h.close()
    }

    private class TestHarness(
        options: PhoneSessionOptions = PhoneSessionOptions(),
    ) {
        val clock = FakeClock()
        private val phoneKp = SecureSession.generateStaticKeyPair()
        private val hostKp = SecureSession.generateStaticKeyPair()
        private val keyStore = InMemoryKeyStore(IdentityKeyPair(phoneKp.publicKey, phoneKp.privateKey))
        private val hostRecord = PairedHostRecord.create(
            name = "Desktop",
            publicKey = hostKp.publicKey,
            lastAddresses = mapOf(LinkKind.WIFI to "127.0.0.1:45821"),
        )

        val hsMsg0TimesMs = ArrayList<Long>()
        val messages = ArrayList<Pair<SessionMessage?, String>>()
        val states = ArrayList<PhoneSessionState>()
        val events = ArrayList<String>()
        var rebindCount = 0
        var txCount = 0

        lateinit var link: PhoneLinkSession
        val host = FakeHostHarness(clock, hostKp, phoneKp.publicKey) { frame ->
            link.onDatagramReceived(frame, frame.size)
        }

        init {
            keyStore.savePairedHost(hostRecord)
            link = PhoneLinkSession(
                keyStore = keyStore,
                clock = clock,
                hostRecord = hostRecord,
                options = options,
                onTransmit = { bytes, len ->
                    txCount++
                    val copy = bytes.copyOf(len)
                    if (copy.size >= ProtocolConstants.HEADER_SIZE &&
                        copy[3].toInt() == MessageType.HS_MSG.code &&
                        (copy[4].toInt() and FrameFlags.ENCRYPTED) == 0
                    ) {
                        hsMsg0TimesMs.add(clock.nowNs() / 1_000_000L)
                        events.add("tx:HS_MSG")
                    }
                    host.onDatagramFromPhone(copy)
                    assertGateInvariant()
                },
                onRebindSocket = {
                    rebindCount++
                    events.add("rebind")
                },
                onStateChanged = { s ->
                    states.add(s)
                    assertGateInvariant()
                },
                onMessage = { msg, text ->
                    messages.add(msg to text)
                },
            )
        }

        private fun assertGateInvariant() {
            val active = link.state == PhoneSessionState.Active || link.state == PhoneSessionState.Weak
            if (!active) {
                assertFalse("Sensors must be off in ${link.state}", link.isSensorsActive)
                assertFalse("Sender must be off in ${link.state}", link.isSenderRunning)
                assertFalse("Locks must be off in ${link.state}", link.isLocksHeld)
            }
        }

        fun close() {
            link.close()
            host.close()
            phoneKp.close()
            hostKp.close()
        }
    }

    private class FakeHostHarness(
        private val clock: FakeClock,
        private val hostKp: com.stonygrey.torann.KeyPair,
        private val phonePubKey: ByteArray,
        private val deliverToPhone: (ByteArray) -> Unit,
    ) {
        private var session: SecureSession? = null
        private var nextSessionId = 0x100L
        private var txCounter = 1L
        private val headerRes = MutableHeaderResult()
        private val stateHdr = MutableFrameHeader()
        private val statePayload = MutableStatePayload()

        var blackout = false
        var faultSim: FaultSim? = null
        var handshakesCompleted = 0
        var statesReceived = 0
        var lastButtons = 0
        var lastLeftX: Short = 0
        val receivedByes = ArrayList<ByeReason>()

        fun onDatagramFromPhone(frame: ByteArray) {
            if (blackout) return
            val sim = faultSim
            if (sim == null) {
                handleFrame(frame)
            } else {
                val out = ArrayList<io.github.adyan5786.phantompad.core.protocol.ScheduledPacket<ByteArray>>()
                sim.simulateOne(0, 0, frame, out)
                for (pkt in out) {
                    clock.schedule(pkt.deliveryTimeMs * 1_000_000L) {
                        if (!blackout) handleFrame(pkt.payload)
                    }
                }
            }
        }

        private fun handleFrame(frame: ByteArray) {
            if (FrameReader.tryReadHeader(frame, 0, frame.size, headerRes) != ProtocolErrorCode.NONE) return
            val hdr = headerRes.header
            if ((hdr.flags and FrameFlags.ENCRYPTED) == 0) {
                if (hdr.type == MessageType.HS_MSG) {
                    session?.close()
                    val s = SecureSession.createReconnectResponder(
                        hostKp,
                        expectedRemoteStaticPublicKey = phonePubKey,
                        sessionId = nextSessionId++,
                        versionRange = ProtocolVersionRange.CURRENT,
                    )
                    val readRes = HandshakeFrameReadResult()
                    if (!s.tryReadHandshakeFrame(frame, 0, frame.size, readRes)) {
                        s.close()
                        return
                    }
                    val reply = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                    val sRes = MutableSessionResult()
                    if (!s.tryWriteHandshakeFrame(ReliablePrefix(1, 0), 1L, reply, 0, sRes)) {
                        s.close()
                        return
                    }
                    session = s
                    txCounter = 1L
                    handshakesCompleted++
                    sendToPhone(reply.copyOf(sRes.bytesWritten))
                }
                return
            }

            val s = session ?: return
            if (!s.isEstablished || hdr.sessionId != s.sessionId) return
            val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val sRes = MutableSessionResult()
            if (!s.tryDecrypt(frame, 0, frame.size, plain, 0, sRes)) return

            val plainLen = sRes.bytesWritten
            if (FrameReader.tryReadHeader(plain, 0, plainLen, headerRes) != ProtocolErrorCode.NONE) return
            if (FrameReader.tryUnwrapReliable(plain, headerRes) != ProtocolErrorCode.NONE) return

            when (headerRes.header.type) {
                MessageType.STATE -> {
                    if (FrameReader.tryReadStateFrame(plain, 0, plainLen, stateHdr, statePayload) == ProtocolErrorCode.NONE) {
                        statesReceived++
                        lastButtons = statePayload.buttons
                        lastLeftX = statePayload.leftX
                        sendEncryptedAck(s, stateHdr.counter, statePayload.phoneTimestampUs, 0)
                    }
                }
                MessageType.BYE -> {
                    val bye = FrameReaderPayloads.tryReadBye(plain, headerRes.bodyOffset, headerRes.bodyLength)
                    if (bye.isOk) {
                        receivedByes.add(bye.value!!.reason)
                    }
                    if ((headerRes.header.flags and FrameFlags.RELIABLE) != 0) {
                        sendEncryptedAck(s, 0L, 0L, headerRes.reliable.msgId)
                    }
                }
                else -> Unit
            }
        }

        private fun sendEncryptedAck(s: SecureSession, ackCounter: Long, tsUs: Long, ackMsgId: Int) {
            val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val len = FrameWriter.tryWriteAck(
                plain,
                0,
                FrameHeader(ProtocolConstants.VERSION_1, MessageType.ACK, FrameFlags.NONE, s.sessionId, txCounter++),
                AckPayload(ackCounter, tsUs, statesReceived.toLong(), 0L, 0L, 5, 0, ackMsgId),
            )
            val sRes = MutableSessionResult()
            if (len > 0 && s.encrypt(plain, 0, len, enc, 0, sRes)) {
                sendToPhone(enc.copyOf(sRes.bytesWritten))
            }
        }

        private fun sendToPhone(frame: ByteArray) {
            val sim = faultSim
            if (sim == null) {
                deliverToPhone(frame)
            } else {
                val out = ArrayList<io.github.adyan5786.phantompad.core.protocol.ScheduledPacket<ByteArray>>()
                sim.simulateOne(0, 0, frame, out)
                for (pkt in out) {
                    clock.schedule(pkt.deliveryTimeMs * 1_000_000L) {
                        if (!blackout) deliverToPhone(pkt.payload)
                    }
                }
            }
        }

        fun close() {
            session?.close()
            session = null
        }
    }

    private class InMemoryKeyStore(initialIdentity: IdentityKeyPair?) : IKeyStore {
        private var identity: IdentityKeyPair? =
            initialIdentity?.let { IdentityKeyPair(it.publicKey.copyOf(), it.privateKey.copyOf()) }
        private val hosts = ArrayList<PairedHostRecord>()
        override fun setCorruptionListener(listener: KeyStoreCorruptionListener?) {}
        override fun getIdentityKeyPair(): IdentityKeyPair? =
            identity?.let { IdentityKeyPair(it.publicKey.copyOf(), it.privateKey.copyOf()) }
        override fun saveIdentityKeyPair(identity: IdentityKeyPair) {
            this.identity = IdentityKeyPair(identity.publicKey.copyOf(), identity.privateKey.copyOf())
        }
        override fun getOrCreateIdentityKeyPair(): IdentityKeyPair = getIdentityKeyPair()!!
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
