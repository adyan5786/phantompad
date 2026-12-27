package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.pad.StateFrameSink
import io.github.adyan5786.phantompad.core.pad.StateSender
import io.github.adyan5786.phantompad.core.pad.StateSenderOptions
import io.github.adyan5786.phantompad.core.protocol.AckPayload
import io.github.adyan5786.phantompad.core.protocol.ByePayload
import io.github.adyan5786.phantompad.core.protocol.ByeReason
import io.github.adyan5786.phantompad.core.protocol.ConfigFeatures
import io.github.adyan5786.phantompad.core.protocol.ConfigPayload
import io.github.adyan5786.phantompad.core.protocol.ControlChannel
import io.github.adyan5786.phantompad.core.protocol.ControlChannelOptions
import io.github.adyan5786.phantompad.core.protocol.ControlTransmit
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.FrameReaderPayloads
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.KeyboardAction
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MouseButtons
import io.github.adyan5786.phantompad.core.protocol.MutableFrameHeader
import io.github.adyan5786.phantompad.core.protocol.MutableHeaderResult
import io.github.adyan5786.phantompad.core.protocol.MutableMousePayload
import io.github.adyan5786.phantompad.core.protocol.PcKeyCode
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
    private val onConfigReceived: ((ConfigPayload) -> Unit)? = null,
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
    private val txEncGate = Any()
    private val rxHeaderRes = MutableHeaderResult()
    private val innerHeaderRes = MutableHeaderResult()
    private val rxPlainBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
    private val rxSessionRes = MutableSessionResult()
    private val txEncBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
    private val txSessionRes = MutableSessionResult()
    private val keyPlainBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
    private val keyEncBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
    private val keySessionRes = MutableSessionResult()
    private val mousePlainBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
    private val mouseEncBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
    private val mouseSessionRes = MutableSessionResult()
    private val mouseHeader = MutableFrameHeader()
    private val mousePayload = MutableMousePayload()
    private val heldKeys = LinkedHashSet<Long>()
    private val pendingKeyUps = LinkedHashSet<Long>()
    private val stateCounterWire = LongArray(STATE_COUNTER_MAP_CAPACITY)
    private val stateCounterSeq = LongArray(STATE_COUNTER_MAP_CAPACITY)
    private var stateCounterWriteIdx: Int = 0
    private var stateCounterCount: Int = 0

    private var stage: Stage = Stage.IDLE
    private var session: SecureSession? = null
    private var stateSender: StateSender? = null
    private var controlChannel: ControlChannel? = null
    private var controlTickTask: ScheduledTask? = null
    private var activeFeatures: Int = ConfigFeatures.NONE
    private var pendingMouseDx: Int = 0
    private var pendingMouseDy: Int = 0
    private var pendingMouseScrollX: Int = 0
    private var pendingMouseScrollY: Int = 0
    private var pendingMouseButtons: Int = MouseButtons.NONE
    private var lastSentMouseButtons: Int = MouseButtons.NONE
    private var pendingMouseDirty: Boolean = false
    private var hasSentMouse: Boolean = false
    private var lastMouseSendNs: Long = 0L
    private var mouseFlushTask: ScheduledTask? = null
    private var mouseReleaseRepeatTask: ScheduledTask? = null
    private var mouseReleaseRepeatsRemaining: Int = 0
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

    val currentActiveFeatures: Int
        get() = synchronized(gate) { activeFeatures }

    val isPcInputActive: Boolean
        get() = synchronized(gate) {
            !closed && stage == Stage.ESTABLISHED && (activeFeatures and ConfigFeatures.PC_INPUT) != 0
        }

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
        releaseAllPcInput()
        var toStop: StateSender? = null
        synchronized(gate) {
            senderRunning = false
            toStop = stateSender
            stateSender = null
        }
        toStop?.close()
    }

    fun sendBye(reason: ByeReason): Boolean {
        releaseAllPcInput()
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

    fun submitKeyboard(action: Int, keyCode: Int, modifiers: Int): Boolean {
        if (!KeyboardAction.isValid(action) ||
            !PcKeyCode.isDefinedCode(keyCode) ||
            (modifiers and ProtocolConstants.VALID_KEYBOARD_MODIFIERS_MASK.inv()) != 0
        ) {
            return false
        }
        val channel: ControlChannel
        synchronized(gate) {
            if (closed || stage != Stage.ESTABLISHED || !senderRunning ||
                (activeFeatures and ConfigFeatures.PC_INPUT) == 0
            ) {
                return false
            }
            channel = controlChannel ?: return false
        }
        val packed = packKey(keyCode, modifiers)
        val body = buildKeyboardBody(action, keyCode, modifiers)
        val msgId = channel.trySend(MessageType.KEYBOARD, body, 0, body.size)
        synchronized(gate) {
            if (msgId != 0) {
                when (action) {
                    KeyboardAction.DOWN -> {
                        heldKeys.add(packed)
                        pendingKeyUps.remove(packed)
                    }
                    KeyboardAction.UP -> {
                        heldKeys.remove(packed)
                        pendingKeyUps.remove(packed)
                    }
                }
            } else if (action == KeyboardAction.UP) {
                heldKeys.add(packed)
                pendingKeyUps.add(packed)
            }
        }
        if (msgId != 0 || action == KeyboardAction.UP) {
            ensureControlTickScheduled()
        }
        return msgId != 0
    }

    fun submitMouse(dx: Int, dy: Int, scrollX: Int, scrollY: Int, buttons: Int): Boolean {
        var immediateFrame: ByteArray? = null
        synchronized(gate) {
            if (closed || stage != Stage.ESTABLISHED || !senderRunning ||
                (activeFeatures and ConfigFeatures.PC_INPUT) == 0
            ) {
                return false
            }
            val maskedButtons = buttons and ProtocolConstants.VALID_MOUSE_BUTTONS_MASK
            val prevPendingButtons = pendingMouseButtons
            val buttonEdge = maskedButtons != lastSentMouseButtons || maskedButtons != prevPendingButtons
            pendingMouseDx = (pendingMouseDx + dx).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            pendingMouseDy = (pendingMouseDy + dy).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            pendingMouseScrollX = (pendingMouseScrollX + scrollX).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            pendingMouseScrollY = (pendingMouseScrollY + scrollY).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            pendingMouseButtons = maskedButtons
            pendingMouseDirty = true

            val nowNs = clock.nowNs()
            if (buttonEdge || !hasSentMouse || nowNs - lastMouseSendNs >= MOUSE_MIN_INTERVAL_NS) {
                mouseFlushTask?.cancel()
                mouseFlushTask = null
                immediateFrame = buildCoalescedMouseFrameLocked(nowNs)
            } else if (mouseFlushTask == null) {
                val delayNs = (MOUSE_MIN_INTERVAL_NS - (nowNs - lastMouseSendNs)).coerceAtLeast(1L)
                mouseFlushTask = clock.schedule(delayNs) { onMouseFlushTick() }
            }
        }
        if (immediateFrame != null) {
            onTransmit(immediateFrame!!, immediateFrame!!.size)
        }
        return true
    }

    fun releaseAllPcInput() {
        var keysToRelease: LongArray? = null
        var channel: ControlChannel? = null
        var zeroMouseFrame: ByteArray? = null

        synchronized(gate) {
            mouseFlushTask?.cancel()
            mouseFlushTask = null
            pendingMouseDx = 0
            pendingMouseDy = 0
            pendingMouseScrollX = 0
            pendingMouseScrollY = 0
            pendingMouseDirty = false

            val canSend = !closed && stage == Stage.ESTABLISHED && senderRunning &&
                (activeFeatures and ConfigFeatures.PC_INPUT) != 0
            if (heldKeys.isNotEmpty() || pendingKeyUps.isNotEmpty()) {
                if (canSend) {
                    val toRelease = LinkedHashSet<Long>(heldKeys.size + pendingKeyUps.size)
                    toRelease.addAll(heldKeys)
                    toRelease.addAll(pendingKeyUps)
                    keysToRelease = toRelease.toLongArray()
                    channel = controlChannel
                } else {
                    heldKeys.clear()
                    pendingKeyUps.clear()
                }
            }
            if (pendingMouseButtons != MouseButtons.NONE || lastSentMouseButtons != MouseButtons.NONE) {
                pendingMouseButtons = MouseButtons.NONE
                if (canSend && lastSentMouseButtons != MouseButtons.NONE) {
                    pendingMouseDirty = true
                    zeroMouseFrame = buildCoalescedMouseFrameLocked(clock.nowNs())
                } else {
                    lastSentMouseButtons = MouseButtons.NONE
                }
            }
        }

        val ch = channel
        val keys = keysToRelease
        if (ch != null && keys != null) {
            var anyPending = false
            for (packed in keys) {
                val keyCode = (packed and 0xFFFFL).toInt()
                val modifiers = ((packed ushr 32) and 0x0FL).toInt()
                val body = buildKeyboardBody(KeyboardAction.UP, keyCode, modifiers)
                val msgId = ch.trySend(MessageType.KEYBOARD, body, 0, body.size)
                synchronized(gate) {
                    if (msgId != 0) {
                        heldKeys.remove(packed)
                        pendingKeyUps.remove(packed)
                        anyPending = true
                    } else {
                        heldKeys.add(packed)
                        pendingKeyUps.add(packed)
                        anyPending = true
                    }
                }
            }
            if (anyPending) ensureControlTickScheduled()
        }
        if (zeroMouseFrame != null) {
            onTransmit(zeroMouseFrame!!, zeroMouseFrame!!.size)
        }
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
                    val stateSeq = readU64LE(plainBuf, 9)
                    // Zero counter bytes so SecureSession.encrypt assigns the single monotonic wire counter.
                    plainBuf[9] = 0
                    plainBuf[10] = 0
                    plainBuf[11] = 0
                    plainBuf[12] = 0
                    plainBuf[13] = 0
                    plainBuf[14] = 0
                    plainBuf[15] = 0
                    plainBuf[16] = 0
                    val encLen: Int
                    synchronized(txEncGate) {
                        if (!activeSession.encrypt(plainBuf, 0, plainLen, txEncBuf, 0, txSessionRes)) {
                            return@StateFrameSink
                        }
                        encLen = txSessionRes.bytesWritten
                        val wireCounter = readU64LE(txEncBuf, 9)
                        recordStateCounterLocked(wireCounter, stateSeq)
                    }
                    onTransmit(txEncBuf, encLen)
                }
                synchronized(txEncGate) {
                    resetStateCounterMapLocked()
                }
                val sender = StateSender(clock, s.sessionId, encryptedSink, stateSenderOptions)
                val cc = ControlChannel(clock, ControlChannelOptions(initialTxMsgId = CONTROL_INITIAL_TX_MSG_ID)).apply {
                    onTransmit = { tx -> transmitControlFrame(tx) }
                }
                stateSender = sender
                controlChannel = cc
                activeFeatures = ConfigFeatures.NONE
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
        var configPayload: ConfigPayload? = null
        var configAckFrame: ByteArray? = null
        var sender: StateSender? = null
        var channel: ControlChannel? = null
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
                        channel = controlChannel
                    }
                }
                MessageType.CONFIG -> {
                    if ((innerHeader.flags and FrameFlags.RELIABLE) != 0) {
                        configAckFrame = buildEncryptedAckLocked(s, innerHeaderRes.reliable.msgId)
                    }
                    val cfg = FrameReaderPayloads.tryReadConfig(rxPlainBuf, innerHeaderRes.bodyOffset, innerHeaderRes.bodyLength)
                    if (cfg.isOk) {
                        val wasActive = (activeFeatures and ConfigFeatures.PC_INPUT) != 0
                        activeFeatures = cfg.value!!.activeFeatures
                        val nowActive = (activeFeatures and ConfigFeatures.PC_INPUT) != 0
                        if (wasActive && !nowActive) {
                            clearPcInputStateLocked()
                        }
                        configPayload = cfg.value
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
            val ackSeq = synchronized(txEncGate) {
                resolveStateSeqLocked(ackPayload!!.ackCounter)
            }
            if (ackSeq > 0L) {
                sender?.onAck(ackSeq)
            }
            if (ackPayload!!.ackMsgId != 0) {
                channel?.receiveAck(ackPayload!!.ackMsgId)
                flushPendingKeyUps()
            }
            onAckReceived?.invoke(ackPayload!!)
        }
        if (configAckFrame != null) {
            onTransmit(configAckFrame!!, configAckFrame!!.size)
        }
        if (configPayload != null) {
            onConfigReceived?.invoke(configPayload!!)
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

    private fun transmitControlFrame(tx: ControlTransmit) {
        val encFrame = synchronized(gate) {
            val s = session ?: return@synchronized null
            if (closed || stage != Stage.ESTABLISHED || !s.isEstablished) {
                return@synchronized null
            }
            if (tx.type == MessageType.KEYBOARD && (activeFeatures and ConfigFeatures.PC_INPUT) == 0) {
                return@synchronized null
            }
            val header = FrameHeader(ProtocolConstants.VERSION_1, tx.type, FrameFlags.RELIABLE, s.sessionId, 0L)
            val hLen = FrameWriter.tryWriteHeader(keyPlainBuf, 0, header)
            if (hLen < 0) return@synchronized null
            val pLen = FrameWriter.tryWriteReliablePrefix(keyPlainBuf, hLen, tx.prefix)
            if (pLen < 0) return@synchronized null
            val bodyLen = tx.body.size
            if (hLen + pLen + bodyLen > keyPlainBuf.size) return@synchronized null
            System.arraycopy(tx.body, 0, keyPlainBuf, hLen + pLen, bodyLen)
            if (!s.encrypt(keyPlainBuf, 0, hLen + pLen + bodyLen, keyEncBuf, 0, keySessionRes)) {
                return@synchronized null
            }
            keyEncBuf.copyOf(keySessionRes.bytesWritten)
        } ?: return
        onTransmit(encFrame, encFrame.size)
    }

    private fun ensureControlTickScheduled() {
        synchronized(gate) {
            if (closed || stage != Stage.ESTABLISHED || controlTickTask != null) return
            if ((controlChannel?.pendingSendCount ?: 0) == 0 && pendingKeyUps.isEmpty()) return
            controlTickTask = clock.schedule(CONTROL_TICK_INTERVAL_MS * MS_TO_NS) { onControlTick() }
        }
    }

    private fun flushPendingKeyUps() {
        val ch: ControlChannel
        val snapshot: LongArray
        synchronized(gate) {
            if (closed || stage != Stage.ESTABLISHED || !senderRunning ||
                (activeFeatures and ConfigFeatures.PC_INPUT) == 0 || pendingKeyUps.isEmpty()
            ) {
                return
            }
            ch = controlChannel ?: return
            snapshot = pendingKeyUps.toLongArray()
        }
        for (packed in snapshot) {
            val keyCode = (packed and 0xFFFFL).toInt()
            val modifiers = ((packed ushr 32) and 0x0FL).toInt()
            val body = buildKeyboardBody(KeyboardAction.UP, keyCode, modifiers)
            val msgId = ch.trySend(MessageType.KEYBOARD, body, 0, body.size)
            if (msgId != 0) {
                synchronized(gate) {
                    heldKeys.remove(packed)
                    pendingKeyUps.remove(packed)
                }
            } else {
                break
            }
        }
        ensureControlTickScheduled()
    }

    private fun onControlTick() {
        val ch = synchronized(gate) {
            controlTickTask = null
            if (closed || stage != Stage.ESTABLISHED) return
            controlChannel
        } ?: return
        ch.tick()
        flushPendingKeyUps()
        ensureControlTickScheduled()
    }

    private fun onMouseFlushTick() {
        val frame = synchronized(gate) {
            mouseFlushTask = null
            if (closed || stage != Stage.ESTABLISHED || !senderRunning ||
                (activeFeatures and ConfigFeatures.PC_INPUT) == 0 || !pendingMouseDirty
            ) {
                return
            }
            buildCoalescedMouseFrameLocked(clock.nowNs())
        } ?: return
        onTransmit(frame, frame.size)
    }

    private fun onMouseReleaseRepeatTick() {
        val frame = synchronized(gate) {
            mouseReleaseRepeatTask = null
            if (closed || stage != Stage.ESTABLISHED || !senderRunning ||
                (activeFeatures and ConfigFeatures.PC_INPUT) == 0 || mouseReleaseRepeatsRemaining <= 0
            ) {
                mouseReleaseRepeatsRemaining = 0
                return
            }
            val s = session ?: return
            if (!s.isEstablished) return
            mouseHeader.set(ProtocolConstants.VERSION_1, MessageType.MOUSE, FrameFlags.NONE, s.sessionId, 0L)
            mousePayload.set(dx = 0, dy = 0, wheelY = 0, wheelX = 0, buttons = lastSentMouseButtons)
            val plainLen = FrameWriter.tryWriteMouse(mousePlainBuf, 0, mouseHeader, mousePayload)
            if (plainLen <= 0) return
            if (!s.encrypt(mousePlainBuf, 0, plainLen, mouseEncBuf, 0, mouseSessionRes)) return
            mouseReleaseRepeatsRemaining--
            if (mouseReleaseRepeatsRemaining > 0) {
                mouseReleaseRepeatTask = clock.schedule(MOUSE_RELEASE_REPEAT_INTERVAL_NS) { onMouseReleaseRepeatTick() }
            }
            mouseEncBuf.copyOf(mouseSessionRes.bytesWritten)
        }
        onTransmit(frame, frame.size)
    }

    private fun buildCoalescedMouseFrameLocked(nowNs: Long): ByteArray? {
        val s = session ?: return null
        if (!s.isEstablished) return null
        mouseHeader.set(ProtocolConstants.VERSION_1, MessageType.MOUSE, FrameFlags.NONE, s.sessionId, 0L)
        mousePayload.set(
            dx = pendingMouseDx.toShort(),
            dy = pendingMouseDy.toShort(),
            wheelY = pendingMouseScrollY.toShort(),
            wheelX = pendingMouseScrollX.toShort(),
            buttons = pendingMouseButtons,
        )
        val plainLen = FrameWriter.tryWriteMouse(mousePlainBuf, 0, mouseHeader, mousePayload)
        if (plainLen <= 0) return null
        val releasedBits = lastSentMouseButtons and pendingMouseButtons.inv()
        val pressedBits = pendingMouseButtons and lastSentMouseButtons.inv()
        pendingMouseDx = 0
        pendingMouseDy = 0
        pendingMouseScrollX = 0
        pendingMouseScrollY = 0
        pendingMouseDirty = false
        lastSentMouseButtons = pendingMouseButtons
        hasSentMouse = true
        lastMouseSendNs = nowNs
        if (releasedBits != 0) {
            mouseReleaseRepeatsRemaining = MOUSE_RELEASE_REPEAT_COUNT
            mouseReleaseRepeatTask?.cancel()
            mouseReleaseRepeatTask = clock.schedule(MOUSE_RELEASE_REPEAT_INTERVAL_NS) { onMouseReleaseRepeatTick() }
        } else if (pressedBits != 0) {
            mouseReleaseRepeatsRemaining = 0
            mouseReleaseRepeatTask?.cancel()
            mouseReleaseRepeatTask = null
        }
        if (!s.encrypt(mousePlainBuf, 0, plainLen, mouseEncBuf, 0, mouseSessionRes)) return null
        return mouseEncBuf.copyOf(mouseSessionRes.bytesWritten)
    }

    private fun clearPcInputStateLocked() {
        controlChannel?.cancelPendingByType(MessageType.KEYBOARD)
        if ((controlChannel?.pendingSendCount ?: 0) == 0) {
            controlTickTask?.cancel()
            controlTickTask = null
        }
        mouseFlushTask?.cancel()
        mouseFlushTask = null
        mouseReleaseRepeatTask?.cancel()
        mouseReleaseRepeatTask = null
        mouseReleaseRepeatsRemaining = 0
        heldKeys.clear()
        pendingKeyUps.clear()
        pendingMouseDx = 0
        pendingMouseDy = 0
        pendingMouseScrollX = 0
        pendingMouseScrollY = 0
        pendingMouseButtons = MouseButtons.NONE
        lastSentMouseButtons = MouseButtons.NONE
        pendingMouseDirty = false
        hasSentMouse = false
        lastMouseSendNs = 0L
    }

    private fun failAndCleanupLocked() {
        stage = Stage.FAILED
        senderRunning = false
        activeFeatures = ConfigFeatures.NONE
        clearPcInputStateLocked()
        controlTickTask?.cancel()
        controlTickTask = null
        controlChannel = null
        msg0Task?.cancel()
        msg0Task = null
        msg0Frame = null
        stateSender?.close()
        stateSender = null
        session?.close()
        session = null
        probe = null
        synchronized(txEncGate) {
            resetStateCounterMapLocked()
        }
    }

    private fun recordStateCounterLocked(wireCounter: Long, stateSeq: Long) {
        if (wireCounter <= 0L || stateSeq <= 0L) return
        stateCounterWire[stateCounterWriteIdx] = wireCounter
        stateCounterSeq[stateCounterWriteIdx] = stateSeq
        stateCounterWriteIdx = (stateCounterWriteIdx + 1) % STATE_COUNTER_MAP_CAPACITY
        if (stateCounterCount < STATE_COUNTER_MAP_CAPACITY) {
            stateCounterCount++
        }
    }

    private fun resolveStateSeqLocked(wireCounter: Long): Long {
        if (wireCounter <= 0L || stateCounterCount == 0) return 0L
        var i = 0
        while (i < stateCounterCount) {
            val idx = (stateCounterWriteIdx - 1 - i + STATE_COUNTER_MAP_CAPACITY) % STATE_COUNTER_MAP_CAPACITY
            if (stateCounterWire[idx] == wireCounter) {
                return stateCounterSeq[idx]
            }
            i++
        }
        return 0L
    }

    private fun resetStateCounterMapLocked() {
        stateCounterWriteIdx = 0
        stateCounterCount = 0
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
        private const val MOUSE_MIN_INTERVAL_NS = 8_000_000L
        private const val MOUSE_RELEASE_REPEAT_INTERVAL_NS = 10_000_000L
        private const val MOUSE_RELEASE_REPEAT_COUNT = 2
        private const val CONTROL_TICK_INTERVAL_MS = 25L
        private const val CONTROL_INITIAL_TX_MSG_ID = 1
        private const val STATE_COUNTER_MAP_CAPACITY = 64
        private const val DEFAULT_RETRY_INTERVAL_MS = 350L
        private const val DEFAULT_MAX_HANDSHAKE_RETRIES = 14
        private const val PROBE_RESENDS = 2

        private fun packKey(keyCode: Int, modifiers: Int): Long =
            ((modifiers and ProtocolConstants.VALID_KEYBOARD_MODIFIERS_MASK).toLong() shl 32) or
                (keyCode.toLong() and 0xFFFFL)

        private fun buildKeyboardBody(action: Int, keyCode: Int, modifiers: Int): ByteArray =
            ByteArray(ProtocolConstants.KEYBOARD_BODY_SIZE).also { buf ->
                buf[0] = (action and 0xFF).toByte()
                buf[1] = (keyCode and 0xFF).toByte()
                buf[2] = ((keyCode ushr 8) and 0xFF).toByte()
                buf[3] = (modifiers and ProtocolConstants.VALID_KEYBOARD_MODIFIERS_MASK).toByte()
            }

        private fun readU64LE(buf: ByteArray, offset: Int): Long =
            (buf[offset].toLong() and 0xFFL) or
                ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
                ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
                ((buf[offset + 3].toLong() and 0xFFL) shl 24) or
                ((buf[offset + 4].toLong() and 0xFFL) shl 32) or
                ((buf[offset + 5].toLong() and 0xFFL) shl 40) or
                ((buf[offset + 6].toLong() and 0xFFL) shl 48) or
                ((buf[offset + 7].toLong() and 0xFFL) shl 56)
    }
}
