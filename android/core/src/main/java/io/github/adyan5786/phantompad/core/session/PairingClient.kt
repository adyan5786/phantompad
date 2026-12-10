package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.protocol.AckPayload
import io.github.adyan5786.phantompad.core.protocol.ByePayload
import io.github.adyan5786.phantompad.core.protocol.ByeReason
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.FrameReaderPayloads
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.LayoutPayload
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MutableHeaderResult
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.protocol.ReliablePrefix
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import io.github.adyan5786.phantompad.core.trust.IKeyStore
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import io.github.adyan5786.phantompad.core.trust.TransportKind
import java.io.Closeable

/** Pure Noise XX pairing client state machine driven by IClock and IKeyStore. */
class PairingClient(
    private val keyStore: IKeyStore,
    private val clock: IClock,
    private val deviceName: String,
    private val hostAddress: String = "",
    private val onTransmit: (ByteArray, Int) -> Unit,
    private val onCodeReady: (String) -> Unit,
    private val onSucceeded: (PairedHostRecord) -> Unit,
    private val onFailed: (String) -> Unit,
) : Closeable {

    private enum class Stage {
        IDLE,
        AWAITING_MSG1,
        AWAITING_DECISION,
        COMPLETED,
        FAILED,
    }

    private class PendingPacket(
        val msgId: Int,
        val isHandshakeFrame: Boolean,
        val payloadData: ByteArray,
        var attempt: Int = 0,
        var task: ScheduledTask? = null,
    )

    private val gate = Any()
    private var stage: Stage = Stage.IDLE
    private var session: SecureSession? = null
    private var msg0Frame: ByteArray? = null
    private var msg0Task: ScheduledTask? = null
    private var msg0Attempts: Int = 0
    private var msg2Frame: ByteArray? = null
    private var txCounter: Long = 0L
    private var nextMsgId: Int = 2 // msgId 1 used for HS_MSG(0)
    private var code6: String? = null
    private var hostName: String = ""
    private var hostPublicKey: ByteArray? = null
    private var localConfirmed: Boolean = false
    private var hostConfirmed: Boolean = false
    private var hostCommitted: Boolean = false
    private var closed: Boolean = false

    private val seenRxMsgIds = HashSet<Int>()
    private val pendingSends = HashMap<Int, PendingPacket>()

    val comparisonCode: String?
        get() = synchronized(gate) { code6 }

    val isActive: Boolean
        get() = synchronized(gate) { stage == Stage.AWAITING_MSG1 || stage == Stage.AWAITING_DECISION }

    fun start() {
        val frameToSend: ByteArray
        synchronized(gate) {
            if (closed || stage != Stage.IDLE) return

            val identity = keyStore.getOrCreateIdentityKeyPair()
            val keyPair = try {
                SecureSession.createStaticKeyPair(identity.privateKey)
            } finally {
                identity.zeroPrivateKey()
            }

            val newSession = keyPair.use { kp ->
                SecureSession.createPairingInitiator(kp)
            }

            val buf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val res = MutableSessionResult()
            if (!newSession.tryWriteHandshakeFrame(
                    ReliablePrefix(msgId = 1, attempt = 0),
                    nextTxCounterLocked(),
                    buf,
                    0,
                    res,
                )
            ) {
                newSession.close()
                stage = Stage.FAILED
                frameToSend = EMPTY_BYTES
            } else {
                session = newSession
                stage = Stage.AWAITING_MSG1
                msg0Frame = buf.copyOf(res.bytesWritten)
                msg0Attempts = 0
                msg0Task = clock.schedule(RETRY_INTERVAL_NS) { onMsg0Retry() }
                frameToSend = msg0Frame!!
            }
        }

        if (frameToSend.isEmpty()) {
            onFailed("Failed to start pairing handshake.")
            return
        }
        onTransmit(frameToSend, frameToSend.size)
    }

    fun onDatagramReceived(frame: ByteArray, length: Int = frame.size) {
        val headerResult = MutableHeaderResult()
        val headerErr = FrameReader.tryReadHeader(frame, 0, length, headerResult)
        if (headerErr == ProtocolErrorCode.UNSUPPORTED_VERSION) {
            val peerVer = headerResult.header.version
            var notify = false
            synchronized(gate) {
                if (!closed && (stage == Stage.AWAITING_MSG1 || stage == Stage.AWAITING_DECISION)) {
                    failAndCleanupLocked()
                    notify = true
                }
            }
            if (notify) {
                onFailed("Protocol version mismatch: phone supports v${ProtocolConstants.VERSION_1}, host uses v$peerVer.")
            }
            return
        }
        if (headerErr != ProtocolErrorCode.NONE) return
        val header = headerResult.header

        if ((header.flags and FrameFlags.ENCRYPTED) != 0) {
            handleEncryptedDatagram(frame, length, header.sessionId)
            return
        }

        when (header.type) {
            MessageType.ERROR -> handleUnencryptedError(frame, headerResult)
            MessageType.HS_MSG -> handleHsMsg1(frame, length)
            else -> Unit
        }
    }

    fun confirm(): Boolean {
        val toSend: ByteArray?
        var completedRecord: PairedHostRecord? = null
        synchronized(gate) {
            if (closed || stage != Stage.AWAITING_DECISION || localConfirmed) return false
            localConfirmed = true
            toSend = queueReliableLayoutLocked(PairingCodec.encodeOp(PairingOp.CONFIRM))
            completedRecord = tryCompleteLocked()
        }

        if (toSend != null) {
            onTransmit(toSend, toSend.size)
        }
        if (completedRecord != null) {
            onSucceeded(completedRecord!!)
        }
        return true
    }

    fun cancel() {
        val byeFrame: ByteArray?
        val wasActive: Boolean
        synchronized(gate) {
            wasActive = stage == Stage.AWAITING_MSG1 || stage == Stage.AWAITING_DECISION
            if (!wasActive && stage != Stage.IDLE) return
            val s = session
            byeFrame = if (s != null && s.isEstablished) {
                buildEncryptedByeLocked(s, ByeReason.USER, ProtocolErrorCode.AUTH_FAILED)
            } else {
                null
            }
            failAndCleanupLocked()
        }

        if (byeFrame != null) {
            onTransmit(byeFrame, byeFrame.size)
        }
        if (wasActive) {
            onFailed("Pairing cancelled.")
        }
    }

    override fun close() {
        synchronized(gate) {
            if (closed) return
            closed = true
            failAndCleanupLocked()
        }
    }

    private fun handleUnencryptedError(frame: ByteArray, headerResult: MutableHeaderResult) {
        val err = FrameReaderPayloads.tryReadError(frame, headerResult.payloadOffset, headerResult.payloadLength)
        if (!err.isOk) return
        val errVal = err.value!!
        val errorCode = errVal.errorCode
        val message = when (errorCode) {
            ProtocolErrorCode.UNSUPPORTED_VERSION.code ->
                "Protocol version mismatch: phone supports v${ProtocolConstants.VERSION_1}, host supports v${errVal.minVersion}..v${errVal.maxVersion}."
            ProtocolErrorCode.BUSY.code -> "Host is busy with another pairing request."
            ProtocolErrorCode.INVALID_SESSION.code -> "Host pairing window is closed."
            ProtocolErrorCode.TIMEOUT.code -> "Pairing timed out."
            ProtocolErrorCode.AUTH_FAILED.code -> "Pairing rejected by host."
            else -> "Host rejected pairing (error=$errorCode)."
        }

        val shouldNotify: Boolean
        synchronized(gate) {
            shouldNotify = stage == Stage.AWAITING_MSG1 || stage == Stage.AWAITING_DECISION
            if (shouldNotify) {
                failAndCleanupLocked()
            }
        }
        if (shouldNotify) {
            onFailed(message)
        }
    }

    private fun handleHsMsg1(frame: ByteArray, length: Int) {
        val msg2ToSend: ByteArray?
        val helloToSend: ByteArray?
        var derivedCode: String? = null
        var failedMsg: String? = null

        synchronized(gate) {
            val s = session
            if (closed || stage != Stage.AWAITING_MSG1 || s == null) return

            val readRes = HandshakeFrameReadResult()
            if (!s.tryReadHandshakeFrame(frame, 0, length, readRes)) {
                failAndCleanupLocked()
                failedMsg = "Pairing handshake failed."
                msg2ToSend = null
                helloToSend = null
            } else {
                msg0Task?.cancel()
                msg0Task = null

                val msg2Id = nextMsgIdLocked()
                val msg2Buf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                val writeRes = MutableSessionResult()
                if (!s.tryWriteHandshakeFrame(ReliablePrefix(msg2Id, 0), nextTxCounterLocked(), msg2Buf, 0, writeRes)) {
                    failAndCleanupLocked()
                    failedMsg = "Pairing handshake write failed."
                    msg2ToSend = null
                    helloToSend = null
                } else {
                    val m2 = msg2Buf.copyOf(writeRes.bytesWritten)
                    msg2Frame = m2
                    val pendingMsg2 = PendingPacket(msg2Id, isHandshakeFrame = true, payloadData = m2)
                    pendingMsg2.task = clock.schedule(RETRY_INTERVAL_NS) { onReliableRetry(msg2Id) }
                    pendingSends[msg2Id] = pendingMsg2

                    code6 = s.comparisonCode
                    hostPublicKey = s.remoteStaticPublicKey
                    stage = Stage.AWAITING_DECISION
                    derivedCode = code6

                    msg2ToSend = m2
                    helloToSend = queueReliableLayoutLocked(PairingCodec.encodeHelloName(deviceName))
                }
            }
        }

        if (failedMsg != null) {
            onFailed(failedMsg!!)
            return
        }
        if (msg2ToSend != null) onTransmit(msg2ToSend, msg2ToSend.size)
        if (helloToSend != null) onTransmit(helloToSend, helloToSend.size)
        if (derivedCode != null) onCodeReady(derivedCode!!)
    }

    private fun handleEncryptedDatagram(frame: ByteArray, length: Int, sessionId: Long) {
        val plainBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val sessionRes = MutableSessionResult()
        val innerHeaderRes = MutableHeaderResult()

        var ackToSend: ByteArray? = null
        var failedMsg: String? = null
        var succeededRecord: PairedHostRecord? = null

        synchronized(gate) {
            val s = session
            if (closed || s == null || !s.isEstablished || sessionId != s.sessionId) return
            if (!s.tryDecrypt(frame, 0, length, plainBuf, 0, sessionRes)) return

            val plainLen = sessionRes.bytesWritten
            if (FrameReader.tryReadHeader(plainBuf, 0, plainLen, innerHeaderRes) != ProtocolErrorCode.NONE) return
            if (FrameReader.tryUnwrapReliable(plainBuf, innerHeaderRes) != ProtocolErrorCode.NONE) return

            val innerHeader = innerHeaderRes.header
            if (innerHeader.type == MessageType.ACK) {
                val ack = FrameReaderPayloads.tryReadAck(plainBuf, innerHeaderRes.bodyOffset, innerHeaderRes.bodyLength)
                if (ack.isOk && ack.value!!.ackMsgId != 0) {
                    ackPendingSendLocked(ack.value!!.ackMsgId)
                }
                return
            }

            if ((innerHeader.flags and FrameFlags.RELIABLE) != 0) {
                val msgId = innerHeaderRes.reliable.msgId
                ackToSend = buildEncryptedAckLocked(s, msgId)
                if (!seenRxMsgIds.add(msgId)) {
                    // Duplicate reliable frame; just re-ACK
                } else if (innerHeader.type == MessageType.BYE) {
                    val bye = FrameReaderPayloads.tryReadBye(plainBuf, innerHeaderRes.bodyOffset, innerHeaderRes.bodyLength)
                    val code = if (bye.isOk) bye.value!!.errorCode else ProtocolErrorCode.AUTH_FAILED.code
                    failAndCleanupLocked()
                    failedMsg = if (code == ProtocolErrorCode.TIMEOUT.code) {
                        "Pairing timed out."
                    } else {
                        "Pairing declined by host."
                    }
                } else if (innerHeader.type == MessageType.LAYOUT) {
                    val layoutRes = FrameReaderPayloads.tryReadLayout(plainBuf, innerHeaderRes.bodyOffset, innerHeaderRes.bodyLength)
                    if (layoutRes.isOk) {
                        val decoded = PairingCodec.tryDecode(layoutRes.value!!)
                        if (decoded != null) {
                            when (decoded.op) {
                                PairingOp.HELLO_NAME -> {
                                    if (decoded.name.isNotBlank()) hostName = decoded.name
                                }
                                PairingOp.CONFIRM -> hostConfirmed = true
                                PairingOp.COMMIT -> {
                                    hostConfirmed = true
                                    hostCommitted = true
                                    succeededRecord = tryCompleteLocked()
                                }
                            }
                        }
                    }
                }
            }
        }

        if (ackToSend != null) onTransmit(ackToSend!!, ackToSend!!.size)
        if (failedMsg != null) {
            onFailed(failedMsg!!)
            return
        }
        if (succeededRecord != null) {
            onSucceeded(succeededRecord!!)
        }
    }

    private fun tryCompleteLocked(): PairedHostRecord? {
        val s = session
        val pub = hostPublicKey
        if (stage != Stage.AWAITING_DECISION || !localConfirmed || !hostCommitted || s == null || !s.isEstablished || pub == null) {
            return null
        }

        stage = Stage.COMPLETED
        cancelAllTimersLocked()
        val hostId = toUpperHex(pub)
        val effectiveName = hostName.ifBlank { "PhantomPad Host" }
        val record = PairedHostRecord(
            hostId = hostId,
            name = effectiveName,
            publicKey = pub,
            lastTransport = TransportKind.UDP,
            lastAddress = hostAddress,
        )
        keyStore.savePairedHost(record)
        return record
    }

    private fun onMsg0Retry() {
        var toSend: ByteArray? = null
        var timedOut = false
        synchronized(gate) {
            if (closed || stage != Stage.AWAITING_MSG1) return
            if (msg0Attempts >= MAX_HANDSHAKE_RETRIES) {
                failAndCleanupLocked()
                timedOut = true
            } else {
                msg0Attempts++
                toSend = msg0Frame
                msg0Task = clock.schedule(RETRY_INTERVAL_NS) { onMsg0Retry() }
            }
        }

        if (timedOut) {
            onFailed("Pairing timed out waiting for host.")
        } else if (toSend != null) {
            onTransmit(toSend!!, toSend!!.size)
        }
    }

    private fun onReliableRetry(msgId: Int) {
        var toSend: ByteArray? = null
        synchronized(gate) {
            if (closed || (stage != Stage.AWAITING_DECISION && stage != Stage.COMPLETED)) return
            val pending = pendingSends[msgId] ?: return
            if (pending.attempt >= MAX_RELIABLE_RETRIES) {
                pendingSends.remove(msgId)
                return
            }
            pending.attempt++
            toSend = if (pending.isHandshakeFrame) {
                pending.payloadData
            } else {
                val s = session ?: return
                buildEncryptedLayoutFrameLocked(s, msgId, pending.attempt, pending.payloadData)
            }
            if (toSend != null) {
                pending.task = clock.schedule(RETRY_INTERVAL_NS) { onReliableRetry(msgId) }
            }
        }
        if (toSend != null) {
            onTransmit(toSend!!, toSend!!.size)
        }
    }

    private fun queueReliableLayoutLocked(chunkData: ByteArray): ByteArray? {
        val s = session ?: return null
        if (!s.isEstablished) return null
        val msgId = nextMsgIdLocked()
        val frame = buildEncryptedLayoutFrameLocked(s, msgId, 0, chunkData) ?: return null
        val pending = PendingPacket(msgId, isHandshakeFrame = false, payloadData = chunkData)
        pending.task = clock.schedule(RETRY_INTERVAL_NS) { onReliableRetry(msgId) }
        pendingSends[msgId] = pending
        return frame
    }

    private fun buildEncryptedLayoutFrameLocked(
        s: SecureSession,
        msgId: Int,
        attempt: Int,
        chunkData: ByteArray,
    ): ByteArray? {
        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val header = FrameHeader(ProtocolConstants.VERSION_1, MessageType.LAYOUT, FrameFlags.RELIABLE, s.sessionId, 0L)
        val rel = ReliablePrefix(msgId, attempt, 0)
        val payload = LayoutPayload(PairingCodec.PAIRING_LAYOUT_HASH, 0, 1, chunkData)
        val plainLen = FrameWriter.tryWriteLayout(plain, 0, header, rel, payload)
        if (plainLen <= 0) return null
        val res = MutableSessionResult()
        if (!s.encrypt(plain, 0, plainLen, enc, 0, res)) return null
        return enc.copyOf(res.bytesWritten)
    }

    private fun buildEncryptedAckLocked(s: SecureSession, ackMsgId: Int): ByteArray? {
        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val header = FrameHeader(ProtocolConstants.VERSION_1, MessageType.ACK, FrameFlags.NONE, s.sessionId, 0L)
        val payload = AckPayload(0L, 0L, 0L, 0L, 0L, 0, 0, ackMsgId)
        val plainLen = FrameWriter.tryWriteAck(plain, 0, header, payload)
        if (plainLen <= 0) return null
        val res = MutableSessionResult()
        if (!s.encrypt(plain, 0, plainLen, enc, 0, res)) return null
        return enc.copyOf(res.bytesWritten)
    }

    private fun buildEncryptedByeLocked(s: SecureSession, reason: ByeReason, code: ProtocolErrorCode): ByteArray? {
        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val header = FrameHeader(ProtocolConstants.VERSION_1, MessageType.BYE, FrameFlags.RELIABLE, s.sessionId, 0L)
        val rel = ReliablePrefix(nextMsgIdLocked(), 0, 0)
        val payload = ByePayload(reason, code.code)
        val plainLen = FrameWriter.tryWriteBye(plain, 0, header, payload, rel)
        if (plainLen <= 0) return null
        val res = MutableSessionResult()
        if (!s.encrypt(plain, 0, plainLen, enc, 0, res)) return null
        return enc.copyOf(res.bytesWritten)
    }

    private fun ackPendingSendLocked(msgId: Int) {
        pendingSends.remove(msgId)?.task?.cancel()
    }

    private fun failAndCleanupLocked() {
        stage = Stage.FAILED
        cancelAllTimersLocked()
        session?.close()
        session = null
    }

    private fun cancelAllTimersLocked() {
        msg0Task?.cancel()
        msg0Task = null
        for (pending in pendingSends.values) {
            pending.task?.cancel()
        }
        pendingSends.clear()
    }

    private fun nextTxCounterLocked(): Long {
        txCounter += 1L
        return txCounter
    }

    private fun nextMsgIdLocked(): Int {
        val id = nextMsgId
        nextMsgId = if (id >= 0xFFFF) 1 else id + 1
        return id
    }

    companion object {
        private val EMPTY_BYTES = ByteArray(0)
        private const val RETRY_INTERVAL_NS = 250_000_000L
        private const val MAX_HANDSHAKE_RETRIES = 20
        private const val MAX_RELIABLE_RETRIES = 480 // up to 120s

        private fun toUpperHex(bytes: ByteArray): String {
            val chars = CharArray(bytes.size * 2)
            val hex = "0123456789ABCDEF"
            for (i in bytes.indices) {
                val b = bytes[i].toInt() and 0xFF
                chars[i * 2] = hex[b ushr 4]
                chars[i * 2 + 1] = hex[b and 0x0F]
            }
            return String(chars)
        }
    }
}
