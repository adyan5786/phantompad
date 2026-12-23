package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.pad.StateFrameSink
import io.github.adyan5786.phantompad.core.pad.StateSender
import io.github.adyan5786.phantompad.core.pad.StateSenderOptions
import io.github.adyan5786.phantompad.core.protocol.AckPayload
import io.github.adyan5786.phantompad.core.protocol.ByePayload
import io.github.adyan5786.phantompad.core.protocol.ByeReason
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.FrameReaderPayloads
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MutableHeaderResult
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange
import io.github.adyan5786.phantompad.core.protocol.ReliablePrefix
import io.github.adyan5786.phantompad.core.protocol.RumblePayload
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import io.github.adyan5786.phantompad.core.trust.HostResolver
import io.github.adyan5786.phantompad.core.trust.IKeyStore
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import java.io.Closeable

/** Pure Noise IK reconnect client driving an AEAD-encrypted [StateSender] over [IClock]. */
class ReconnectClient(
    private val keyStore: IKeyStore,
    private val clock: IClock,
    private val hostRecord: PairedHostRecord,
    private val versionRange: ProtocolVersionRange = ProtocolVersionRange.CURRENT,
    private val onTransmit: (ByteArray, Int) -> Unit,
    private val onConnected: () -> Unit,
    private val onFailed: (String) -> Unit,
    private val onAckReceived: ((AckPayload) -> Unit)? = null,
    private val stateSenderOptions: StateSenderOptions = StateSenderOptions(),
    private val retryIntervalMs: Long = DEFAULT_RETRY_INTERVAL_MS,
    private val maxHandshakeRetries: Int = DEFAULT_MAX_HANDSHAKE_RETRIES,
    private val autoStartSender: Boolean = true,
    private val onFailedWithReason: ((FailReason, String) -> Unit)? = null,
    private val onRemoteBye: ((ByeReason) -> Unit)? = null,
    private val probeTagProvider: (() -> Long)? = null,
    private val onRumbleReceived: ((RumblePayload) -> Unit)? = null,
) : Closeable {

    init {
        require(retryIntervalMs > 0L) { "retryIntervalMs must be positive: $retryIntervalMs" }
        require(maxHandshakeRetries >= 0) { "maxHandshakeRetries must be non-negative: $maxHandshakeRetries" }
    }

    private enum class Stage {
        IDLE,
        AWAITING_MSG1,
        ESTABLISHED,
        FAILED,
    }

    private val gate = Any()
    private val rxHeaderRes = MutableHeaderResult()
    private val innerHeaderRes = MutableHeaderResult()
    private val rxPlainBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
    private val rxSessionRes = MutableSessionResult()
    private val txEncBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
    private val txSessionRes = MutableSessionResult()

    private var stage: Stage = Stage.IDLE
    private var session: SecureSession? = null
    private var stateSender: StateSender? = null
    private var msg0Frame: ByteArray? = null
    private var msg0Task: ScheduledTask? = null
    private var msg0Attempts: Int = 0
    private var probe: HostIdentityProbe? = null
    private var nextMsgId: Int = 2
    private var senderRunning: Boolean = false
    private var byeSent: Boolean = false
    private var closed: Boolean = false

    val isEstablished: Boolean
        get() = synchronized(gate) { stage == Stage.ESTABLISHED && !closed }

    val isSenderRunning: Boolean
        get() = synchronized(gate) { senderRunning && !closed && stage == Stage.ESTABLISHED }

    val sessionId: Long
        get() = synchronized(gate) { session?.sessionId ?: 0L }

    val negotiatedVersion: Int
        get() = synchronized(gate) { session?.negotiatedVersion ?: 0 }

    fun start() {
        var frameToSend: ByteArray? = null
        var probeFrame: ByteArray? = null
        var immediateFailure: Pair<FailReason, String>? = null

        synchronized(gate) {
            if (closed || stage != Stage.IDLE) return

            if (hostRecord.revoked) {
                stage = Stage.FAILED
                immediateFailure = FailReason.AUTH_FAILED to "Host key is revoked. Pair again."
            } else {
                val identity = keyStore.getIdentityKeyPair()
                if (identity == null) {
                    stage = Stage.FAILED
                    immediateFailure = FailReason.AUTH_FAILED to "Phone identity not found. Pair host first."
                } else {
                    val keyPair = try {
                        SecureSession.createStaticKeyPair(identity.privateKey)
                    } finally {
                        identity.zeroPrivateKey()
                    }
                    val newSession = keyPair.use { kp ->
                        SecureSession.createReconnectInitiator(
                            kp,
                            hostRecord.publicKey,
                            versionRange = versionRange,
                        )
                    }

                    val buf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                    val res = MutableSessionResult()
                    if (!newSession.tryWriteHandshakeFrame(ReliablePrefix(msgId = 1, attempt = 0), 1L, buf, 0, res)) {
                        newSession.close()
                        stage = Stage.FAILED
                        immediateFailure = FailReason.TRANSPORT_ERROR to "Failed to start reconnect handshake."
                    } else {
                        session = newSession
                        stage = Stage.AWAITING_MSG1
                        msg0Frame = buf.copyOf(res.bytesWritten)
                        msg0Attempts = 0
                        msg0Task = clock.schedule(retryIntervalMs * MS_TO_NS) { onMsg0Retry() }
                        frameToSend = msg0Frame
                        probe = probeTagProvider?.let { HostIdentityProbe(hostRecord.publicKey, it(), versionRange) }
                        probeFrame = probe?.requestFrame
                    }
                }
            }
        }

        if (immediateFailure != null) {
            notifyFailed(immediateFailure!!.first, immediateFailure!!.second)
            return
        }
        val frame = frameToSend ?: return
        onTransmit(frame, frame.size)
        probeFrame?.let { onTransmit(it, it.size) }
    }

    fun startSender() {
        var toStart: StateSender? = null
        synchronized(gate) {
            if (closed || stage != Stage.ESTABLISHED || senderRunning) return
            val s = stateSender ?: return
            senderRunning = true
            toStart = s
        }
        toStart?.start()
    }

    fun stopSender() {
        var toStop: StateSender? = null
        synchronized(gate) {
            senderRunning = false
            toStop = stateSender
            stateSender = null
        }
        toStop?.close()
    }

    fun sendBye(reason: ByeReason): Boolean {
        var byeFrame: ByteArray? = null
        synchronized(gate) {
            if (closed || byeSent || stage != Stage.ESTABLISHED) return false
            val s = session ?: return false
            if (!s.isEstablished) return false
            byeFrame = buildEncryptedByeLocked(s, reason) ?: return false
            byeSent = true
        }
        val frame = byeFrame ?: return false
        onTransmit(frame, frame.size)
        return true
    }

    fun submitState(
        buttons: Int,
        leftX: Short,
        leftY: Short,
        rightX: Short,
        rightY: Short,
        leftTrigger: Int,
        rightTrigger: Int,
        gyroX: Short = 0,
        gyroY: Short = 0,
        gyroZ: Short = 0,
        accelX: Short = 0,
        accelY: Short = 0,
        accelZ: Short = 0,
        motionFlags: Int = 0,
    ) {
        val sender = synchronized(gate) {
            if (closed || stage != Stage.ESTABLISHED || !senderRunning) null else stateSender
        }
        sender?.submitState(
            buttons, leftX.toInt(), leftY.toInt(), rightX.toInt(), rightY.toInt(), leftTrigger, rightTrigger,
            gyroX.toInt(), gyroY.toInt(), gyroZ.toInt(), accelX.toInt(), accelY.toInt(), accelZ.toInt(), motionFlags,
        )
    }

    fun onDatagramReceived(frame: ByteArray, length: Int = frame.size) {
        val headerErr = FrameReader.tryReadHeader(frame, 0, length, rxHeaderRes)
        if (headerErr == ProtocolErrorCode.UNSUPPORTED_VERSION) {
            val peerVer = rxHeaderRes.header.version
            var failMsg: String? = null
            synchronized(gate) {
                if (!closed && stage == Stage.AWAITING_MSG1) {
                    failAndCleanupLocked()
                    failMsg = "Protocol version mismatch: phone supports v${versionRange.minVersion}..v${versionRange.maxVersion}, host uses v$peerVer."
                }
            }
            if (failMsg != null) notifyFailed(FailReason.UNSUPPORTED_VERSION, failMsg!!)
            return
        }
        if (headerErr != ProtocolErrorCode.NONE) return

        val header = rxHeaderRes.header
        if ((header.flags and FrameFlags.ENCRYPTED) != 0) {
            handleEncryptedDatagram(frame, length, header.sessionId)
            return
        }

        when (header.type) {
            MessageType.ERROR -> handleUnencryptedError(frame, rxHeaderRes)
            MessageType.HS_MSG -> handleHsMsg1(frame, length)
            MessageType.DISCOVER_RESP -> handleIdentityProbeReply(frame, length)
            else -> Unit // Unencrypted non-handshake frames are dropped.
        }
    }

    override fun close() {
        close(ByeReason.USER)
    }

    fun close(byeReason: ByeReason?) {
        var byeFrame: ByteArray? = null
        synchronized(gate) {
            if (closed) return
            closed = true
            val s = session
            if (byeReason != null && !byeSent && stage == Stage.ESTABLISHED && s != null && s.isEstablished) {
                byeFrame = buildEncryptedByeLocked(s, byeReason)
                if (byeFrame != null) {
                    byeSent = true
                }
            }
            failAndCleanupLocked()
        }
        if (byeFrame != null) {
            onTransmit(byeFrame!!, byeFrame!!.size)
        }
    }

    private fun handleIdentityProbeReply(frame: ByteArray, length: Int) {
        var mismatch = false
        synchronized(gate) {
            val p = probe
            if (closed || stage != Stage.AWAITING_MSG1 || p == null) return
            if (p.check(frame, length) == HostIdentityProbe.Verdict.MISMATCH) {
                failAndCleanupLocked()
                mismatch = true
            }
        }
        if (mismatch) notifyFailed(FailReason.AUTH_FAILED, HostResolver.WRONG_HOST_MESSAGE)
    }

    private fun handleUnencryptedError(frame: ByteArray, headerRes: MutableHeaderResult) {
        val err = FrameReaderPayloads.tryReadError(frame, headerRes.payloadOffset, headerRes.payloadLength)
        if (!err.isOk) return
        val payload = err.value!!
        val (failReason, msg) = when (payload.errorCode) {
            ProtocolErrorCode.UNSUPPORTED_VERSION.code ->
                FailReason.UNSUPPORTED_VERSION to
                    "Protocol version mismatch: phone supports v${versionRange.minVersion}..v${versionRange.maxVersion}, host supports v${payload.minVersion}..v${payload.maxVersion}."
            ProtocolErrorCode.BUSY.code ->
                FailReason.REJECTED to "Host is busy with another controller."
            ProtocolErrorCode.AUTH_FAILED.code ->
                FailReason.AUTH_FAILED to HostResolver.WRONG_HOST_MESSAGE
            ProtocolErrorCode.TIMEOUT.code,
            ProtocolErrorCode.RATE_LIMITED.code ->
                FailReason.TRANSPORT_ERROR to "Host rejected reconnect (error=${payload.errorCode})."
            else ->
                FailReason.REJECTED to "Host rejected reconnect (error=${payload.errorCode})."
        }

        var notify = false
        synchronized(gate) {
            if (!closed && stage == Stage.AWAITING_MSG1) {
                failAndCleanupLocked()
                notify = true
            }
        }
        if (notify) notifyFailed(failReason, msg)
    }

    private fun handleHsMsg1(frame: ByteArray, length: Int) {
        var senderToStart: StateSender? = null
        var failure: Pair<FailReason, String>? = null

        synchronized(gate) {
            val s = session
            if (closed || stage != Stage.AWAITING_MSG1 || s == null) return

            val readRes = HandshakeFrameReadResult()
            if (!s.tryReadHandshakeFrame(frame, 0, length, readRes)) {
                val peerRange = s.peerVersionRange
                failAndCleanupLocked()
                failure = when (readRes.error) {
                    ProtocolErrorCode.UNSUPPORTED_VERSION -> {
                        val msg = if (peerRange != null) {
                            "Protocol version mismatch: phone supports v${versionRange.minVersion}..v${versionRange.maxVersion}, host supports v${peerRange.minVersion}..v${peerRange.maxVersion}."
                        } else {
                            "Protocol version mismatch: phone supports v${versionRange.minVersion}..v${versionRange.maxVersion}."
                        }
                        FailReason.UNSUPPORTED_VERSION to msg
                    }
                    ProtocolErrorCode.AUTH_FAILED ->
                        FailReason.AUTH_FAILED to HostResolver.WRONG_HOST_MESSAGE
                    else ->
                        FailReason.TRANSPORT_ERROR to "Reconnect handshake failed (${readRes.error})."
                }
            } else {
                msg0Task?.cancel()
                msg0Task = null
                msg0Frame = null

                val encryptedSink = StateFrameSink { plainBuf, plainLen ->
                    val activeSession = synchronized(gate) {
                        if (closed || stage != Stage.ESTABLISHED || !senderRunning) null else session
                    } ?: return@StateFrameSink
                    if (activeSession.encrypt(plainBuf, 0, plainLen, txEncBuf, 0, txSessionRes)) {
                        onTransmit(txEncBuf, txSessionRes.bytesWritten)
                    }
                }
                val sender = StateSender(clock, s.sessionId, encryptedSink, stateSenderOptions)
                stateSender = sender
                stage = Stage.ESTABLISHED
                if (autoStartSender) {
                    senderRunning = true
                    senderToStart = sender
                }
            }
        }

        if (failure != null) {
            notifyFailed(failure!!.first, failure!!.second)
            return
        }
        senderToStart?.start()
        onConnected()
    }

    private fun handleEncryptedDatagram(frame: ByteArray, length: Int, sessionId: Long) {
        var ackPayload: AckPayload? = null
        var rumblePayload: RumblePayload? = null
        var sender: StateSender? = null
        var byeAckFrame: ByteArray? = null
        var remoteByeReason: ByeReason? = null

        synchronized(gate) {
            val s = session
            if (closed || stage != Stage.ESTABLISHED || s == null || !s.isEstablished || sessionId != s.sessionId) return
            if (!s.tryDecrypt(frame, 0, length, rxPlainBuf, 0, rxSessionRes)) return

            val plainLen = rxSessionRes.bytesWritten
            if (FrameReader.tryReadHeader(rxPlainBuf, 0, plainLen, innerHeaderRes) != ProtocolErrorCode.NONE) return
            if (FrameReader.tryUnwrapReliable(rxPlainBuf, innerHeaderRes) != ProtocolErrorCode.NONE) return

            val innerHeader = innerHeaderRes.header
            when (innerHeader.type) {
                MessageType.ACK -> {
                    val ack = FrameReaderPayloads.tryReadAck(rxPlainBuf, innerHeaderRes.bodyOffset, innerHeaderRes.bodyLength)
                    if (ack.isOk) {
                        ackPayload = ack.value
                        sender = stateSender
                    }
                }
                MessageType.RUMBLE -> {
                    val rumble = FrameReaderPayloads.tryReadRumble(rxPlainBuf, innerHeaderRes.bodyOffset, innerHeaderRes.bodyLength)
                    if (rumble.isOk) {
                        rumblePayload = rumble.value
                    }
                }
                MessageType.BYE -> {
                    if ((innerHeader.flags and FrameFlags.RELIABLE) != 0) {
                        byeAckFrame = buildEncryptedAckLocked(s, innerHeaderRes.reliable.msgId)
                    }
                    val bye = FrameReaderPayloads.tryReadBye(rxPlainBuf, innerHeaderRes.bodyOffset, innerHeaderRes.bodyLength)
                    remoteByeReason = if (bye.isOk) bye.value!!.reason else ByeReason.ERROR
                    failAndCleanupLocked()
                }
                else -> Unit
            }
        }

        if (ackPayload != null) {
            sender?.onAck(ackPayload!!.ackCounter)
            onAckReceived?.invoke(ackPayload!!)
        }
        if (rumblePayload != null) {
            onRumbleReceived?.invoke(rumblePayload!!)
        }
        if (byeAckFrame != null) {
            onTransmit(byeAckFrame!!, byeAckFrame!!.size)
        }
        val byeReason = remoteByeReason
        if (byeReason != null) {
            if (onRemoteBye != null) {
                onRemoteBye.invoke(byeReason)
            } else {
                notifyFailed(FailReason.TRANSPORT_ERROR, "Disconnected by host.")
            }
        }
    }

    private fun onMsg0Retry() {
        var toSend: ByteArray? = null
        var probeToSend: ByteArray? = null
        var timedOut = false

        synchronized(gate) {
            if (closed || stage != Stage.AWAITING_MSG1) return
            if (msg0Attempts >= maxHandshakeRetries) {
                failAndCleanupLocked()
                timedOut = true
            } else {
                msg0Attempts++
                toSend = msg0Frame
                if (msg0Attempts <= PROBE_RESENDS) probeToSend = probe?.requestFrame
                msg0Task = clock.schedule(retryIntervalMs * MS_TO_NS) { onMsg0Retry() }
            }
        }

        if (timedOut) {
            notifyFailed(FailReason.HANDSHAKE_TIMEOUT, HANDSHAKE_TIMEOUT_MESSAGE)
        } else if (toSend != null) {
            onTransmit(toSend!!, toSend!!.size)
            probeToSend?.let { onTransmit(it, it.size) }
        }
    }

    private fun notifyFailed(reason: FailReason, message: String) {
        onFailedWithReason?.invoke(reason, message)
        onFailed(message)
    }

    private fun buildEncryptedByeLocked(s: SecureSession, reason: ByeReason): ByteArray? {
        val plain = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val enc = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val msgId = nextMsgIdLocked()
        val header = FrameHeader(ProtocolConstants.VERSION_1, MessageType.BYE, FrameFlags.RELIABLE, s.sessionId, 0L)
        val rel = ReliablePrefix(msgId, 0, 0)
        val plainLen = FrameWriter.tryWriteBye(plain, 0, header, ByePayload(reason, ProtocolErrorCode.NONE.code), rel)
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

    private fun failAndCleanupLocked() {
        stage = Stage.FAILED
        senderRunning = false
        msg0Task?.cancel()
        msg0Task = null
        msg0Frame = null
        stateSender?.close()
        stateSender = null
        session?.close()
        session = null
        probe = null
    }

    private fun nextMsgIdLocked(): Int {
        val id = nextMsgId
        nextMsgId = if (id >= 0xFFFF) 1 else id + 1
        return id
    }

    companion object {
        const val HANDSHAKE_TIMEOUT_MESSAGE =
            "Couldn't connect. Make sure PhantomPad is open on your PC on the same network. If you removed this phone on your PC, tap Pair a new PC."
        private const val MS_TO_NS = 1_000_000L
        private const val DEFAULT_RETRY_INTERVAL_MS = 350L
        private const val DEFAULT_MAX_HANDSHAKE_RETRIES = 14
        private const val PROBE_RESENDS = 2
    }
}
