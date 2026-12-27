package io.github.adyan5786.phantompad.net

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionLifecycleController
import io.github.adyan5786.phantompad.core.motion.MotionSampleListener
import io.github.adyan5786.phantompad.core.motion.MotionSource
import io.github.adyan5786.phantompad.core.pad.RumbleController
import io.github.adyan5786.phantompad.core.pad.RumbleSink
import io.github.adyan5786.phantompad.core.pad.StateFrameSink
import io.github.adyan5786.phantompad.core.pad.StateSender
import io.github.adyan5786.phantompad.core.protocol.ByePayload
import io.github.adyan5786.phantompad.core.protocol.ByeReason
import io.github.adyan5786.phantompad.core.protocol.Bytes16
import io.github.adyan5786.phantompad.core.protocol.ConfigFeatures
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.FrameReaderPayloads
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.HelloPayload
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MutableHeaderResult
import io.github.adyan5786.phantompad.core.protocol.ProtocolCapabilities
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.BuildConfig
import io.github.adyan5786.phantompad.core.protocol.AckPayload
import io.github.adyan5786.phantompad.core.session.PairingClient
import io.github.adyan5786.phantompad.core.session.PhoneLinkSession
import io.github.adyan5786.phantompad.core.session.PhoneSessionOptions
import io.github.adyan5786.phantompad.core.session.PhoneSessionState
import io.github.adyan5786.phantompad.core.session.ReconnectClient
import io.github.adyan5786.phantompad.core.session.SessionMessage
import io.github.adyan5786.phantompad.core.stats.IntervalGapTracker
import io.github.adyan5786.phantompad.core.stats.LinkStatsCalculator
import io.github.adyan5786.phantompad.core.stats.LinkStatsSnapshot
import io.github.adyan5786.phantompad.core.stats.PhoneStatsCsvFormatter
import io.github.adyan5786.phantompad.core.stats.PhoneStatsCsvLogger
import io.github.adyan5786.phantompad.core.stats.PhoneStatsSample
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import io.github.adyan5786.phantompad.core.trust.HostResolution
import io.github.adyan5786.phantompad.core.trust.HostResolver
import io.github.adyan5786.phantompad.core.trust.IKeyStore
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Arrays
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages the UDP HELLO handshake (250 ms retry, 5 s timeout) and drives
 * [StateSender] over a single [DatagramSocket] on a dedicated sender thread.
 */
class UdpPadClient(
    private val statsDir: File? = null,
    private val isDebugBuild: Boolean = BuildConfig.DEBUG,
    private val networkLayer: NetworkLayer? = null,
    private val rumbleSink: RumbleSink? = null,
    private val rumbleStrengthProvider: () -> Int = { 100 },
    private val motionSource: MotionSource? = null,
    private val motionListener: MotionSampleListener? = null,
) : Closeable {

    init {
        ProtocolConstants.devLinkEnabled = isDebugBuild
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val random = SecureRandom()
    private val clientId: Bytes16 = nextRandomBytes16()
    private val statsCalculator = LinkStatsCalculator()
    private val statsSampleLock = Any()
    private val rttRing = DoubleArray(RTT_RING_CAPACITY)
    private val rttScratch = DoubleArray(RTT_RING_CAPACITY)
    private var rttRingWriteIdx = 0
    private var rttRingCount = 0
    private var latestJitterMs = 0.0
    private var latestLossPct = 0.0
    private val sendGapTracker = IntervalGapTracker()
    private val ackGapTracker = IntervalGapTracker()
    private var statsExecutor: ScheduledExecutorService? = null

    private var txThread: HandlerThread? = null
    private var txHandler: Handler? = null
    private var rxThread: Thread? = null

    @Volatile
    private var socket: DatagramSocket? = null

    @Volatile
    private var stateSender: StateSender? = null

    @Volatile
    private var reconnectClient: ReconnectClient? = null

    @Volatile
    private var phoneLinkSession: PhoneLinkSession? = null

    @Volatile
    private var rumbleController: RumbleController? = null

    private val noopMotionListener = object : MotionSampleListener {}

    @Volatile
    private var motionConfig: MotionConfig = MotionConfig.OFF

    @Volatile
    private var motionController: MotionLifecycleController? = null

    @Volatile
    private var pcInputActive: Boolean = false

    @Volatile
    private var pcInputCallback: ((Boolean) -> Unit)? = null

    private fun updatePcInputActive(active: Boolean) {
        val prev = pcInputActive
        pcInputActive = active
        if (prev != active) {
            val cb = pcInputCallback
            if (cb != null) {
                mainHandler.post { cb(active) }
            }
        }
    }

    fun setMotionConfig(config: MotionConfig) {
        motionConfig = config
        val h = txHandler
        if (h != null) {
            h.post { motionController?.setMotionConfig(config) }
        } else {
            motionController?.setMotionConfig(config)
        }
    }

    @Volatile
    private var pairingClient: PairingClient? = null

    @Volatile
    private var sessionId: Long = 0L

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var rebindableSocket: RebindableUdpSocket? = null

    @Volatile
    private var trafficClassValue: Int = TRAFFIC_CLASS_EF

    fun setTrafficClassEf(enabled: Boolean) {
        val value = if (!isDebugBuild || enabled) TRAFFIC_CLASS_EF else 0
        trafficClassValue = value
        val h = txHandler
        if (h != null) {
            h.post { applyTrafficClassToActiveSocket(value) }
        } else {
            applyTrafficClassToActiveSocket(value)
        }
    }

    private fun applyTrafficClassToActiveSocket(value: Int) {
        val rebindable = rebindableSocket
        if (rebindable != null) {
            if (!rebindable.setTrafficClass(value)) {
                Log.w(TAG, "setTrafficClass($value) failed on rebindable socket")
            }
            return
        }
        val s = socket ?: return
        applyTrafficClass(s, value)
    }

    private fun applyTrafficClass(s: DatagramSocket, value: Int) {
        try {
            if (!s.isClosed) {
                s.trafficClass = value
            }
        } catch (e: IOException) {
            Log.w(TAG, "setTrafficClass($value) failed: ${e.message}")
        }
    }

    private val framesSentCount = AtomicLong(0L)
    private val framesReceivedCount = AtomicLong(0L)

    private var remoteAddress: InetAddress? = null
    private var remotePort: Int = ProtocolConstants.DEFAULT_UDP_PORT

    private val inputCoalescer = InputCoalescer()
    private val drainedInput = IntArray(InputCoalescer.FIELD_COUNT)

    private val submitInputRunnable = Runnable {
        if (!inputCoalescer.drain(drainedInput)) return@Runnable
        val pls = phoneLinkSession
        val rc = reconnectClient
        val sender = stateSender
        if (pls == null && rc == null && sender == null) return@Runnable
        val b = drainedInput[0]
        val lx = drainedInput[1]
        val ly = drainedInput[2]
        val rx = drainedInput[3]
        val ry = drainedInput[4]
        val lt = drainedInput[5]
        val rt = drainedInput[6]
        val gx = drainedInput[7]
        val gy = drainedInput[8]
        val gz = drainedInput[9]
        val ax = drainedInput[10]
        val ay = drainedInput[11]
        val az = drainedInput[12]
        val mf = drainedInput[13]
        if (pls != null) {
            pls.submitInput(
                b, lx.toShort(), ly.toShort(), rx.toShort(), ry.toShort(), lt, rt,
                gx.toShort(), gy.toShort(), gz.toShort(), ax.toShort(), ay.toShort(), az.toShort(), mf,
            )
        } else if (rc != null) {
            rc.submitState(
                b, lx.toShort(), ly.toShort(), rx.toShort(), ry.toShort(), lt, rt,
                gx.toShort(), gy.toShort(), gz.toShort(), ax.toShort(), ay.toShort(), az.toShort(), mf,
            )
        } else {
            sender?.submitState(b, lx, ly, rx, ry, lt, rt, gx, gy, gz, ax, ay, az, mf)
        }
    }

    fun connect(
        endpoint: String,
        keyStore: IKeyStore? = null,
        onConnected: () -> Unit,
        onError: (String) -> Unit,
        onStatsUpdated: ((LinkStatsSnapshot) -> Unit)? = null,
        devLink: Boolean = false,
        sessionOptions: PhoneSessionOptions = PhoneSessionOptions(),
        onSessionStateChanged: ((PhoneSessionState) -> Unit)? = null,
        onSessionMessage: ((SessionMessage?, String) -> Unit)? = null,
        discoveredHostId: String? = null,
        pickedHostId: String? = null,
        onPickHost: ((List<PairedHostRecord>) -> Unit)? = null,
        onPcInputActiveChanged: ((Boolean) -> Unit)? = null,
    ) {
        close()
        closed = false
        pcInputCallback = onPcInputActiveChanged
        updatePcInputActive(false)
        inputCoalescer.reset()
        sessionId = 0L
        framesSentCount.set(0L)
        framesReceivedCount.set(0L)
        statsCalculator.reset()
        synchronized(statsSampleLock) {
            rttRingWriteIdx = 0
            rttRingCount = 0
            latestJitterMs = 0.0
            latestLossPct = 0.0
        }
        sendGapTracker.reset()
        ackGapTracker.reset()
        startStatsLoggerIfDev()

        if (devLink && !isDebugBuild) {
            onError("Plaintext dev-link is disabled in Release builds.")
            return
        }

        val parsed = parseHostPort(endpoint)
        if (parsed == null) {
            onError("Enter host as IP or IP:port")
            return
        }
        val (host, port) = parsed

        if (!devLink) {
            val hostRecord = when (val res = HostResolver.resolve(keyStore?.getPairedHosts().orEmpty(), discoveredHostId, pickedHostId)) {
                is HostResolution.Resolved -> res.host
                is HostResolution.NeedsPicker -> {
                    if (onPickHost != null) {
                        onPickHost(res.candidates)
                    } else {
                        onError(HostResolver.PICK_HOST_MESSAGE)
                    }
                    return
                }
                HostResolution.NotPaired -> {
                    onError(HostResolver.NOT_PAIRED_MESSAGE)
                    return
                }
                HostResolution.UnknownHost -> {
                    onError(HostResolver.UNKNOWN_HOST_MESSAGE)
                    return
                }
                is HostResolution.Revoked -> {
                    onError(HostResolver.REVOKED_MESSAGE)
                    return
                }
            }

            val thread = HandlerThread("PhantomPad-UdpTx")
            thread.start()
            val handler = Handler(thread.looper)
            txThread = thread
            txHandler = handler
            handler.post {
                runSecureReconnect(
                    host,
                    port,
                    keyStore!!,
                    hostRecord,
                    handler,
                    sessionOptions,
                    onConnected,
                    onError,
                    onStatsUpdated,
                    onSessionStateChanged,
                    onSessionMessage,
                )
            }
            return
        }

        val thread = HandlerThread("PhantomPad-UdpTx")
        thread.start()
        val handler = Handler(thread.looper)
        txThread = thread
        txHandler = handler

        handler.post {
            runHandshakeAndStart(host, port, handler, onConnected, onError, onStatsUpdated)
        }
    }

    fun pair(
        endpoint: String,
        deviceName: String,
        keyStore: IKeyStore,
        onCodeReady: (String) -> Unit,
        onPaired: (PairedHostRecord) -> Unit,
        onError: (String) -> Unit,
    ) {
        close()
        closed = false
        framesSentCount.set(0L)
        framesReceivedCount.set(0L)

        val parsed = parseHostPort(endpoint)
        if (parsed == null) {
            onError("Enter host as IP or IP:port")
            return
        }
        val (host, port) = parsed

        val thread = HandlerThread("PhantomPad-UdpPairTx")
        thread.start()
        val handler = Handler(thread.looper)
        txThread = thread
        txHandler = handler

        handler.post {
            runPairing(host, port, endpoint.trim(), deviceName, keyStore, handler, onCodeReady, onPaired, onError)
        }
    }

    fun confirmPairing() {
        val client = pairingClient ?: return
        txHandler?.post { client.confirm() }
    }

    fun cancelPairing() {
        val client = pairingClient
        val handler = txHandler
        if (client != null && handler != null) {
            handler.post { client.cancel() }
        } else {
            close()
        }
    }

    fun submitInput(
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
        if (closed) return
        val handler = txHandler ?: return
        val shouldPost = inputCoalescer.offer(
            buttons,
            leftX.toInt(),
            leftY.toInt(),
            rightX.toInt(),
            rightY.toInt(),
            leftTrigger,
            rightTrigger,
            gyroX.toInt(),
            gyroY.toInt(),
            gyroZ.toInt(),
            accelX.toInt(),
            accelY.toInt(),
            accelZ.toInt(),
            motionFlags,
        )
        if (shouldPost) {
            handler.post(submitInputRunnable)
        }
    }

    fun submitKeyboard(action: Int, keyCode: Int, modifiers: Int): Boolean {
        if (closed || !pcInputActive) return false
        val handler = txHandler ?: return false
        return handler.post {
            val pls = phoneLinkSession ?: return@post
            if (!pls.isPcInputActive) return@post
            if (!pls.submitKeyboard(action, keyCode, modifiers)) {
                Log.w(TAG, "Keyboard frame not accepted by control channel")
            }
        }
    }

    fun submitMouseDelta(dx: Int, dy: Int, scrollX: Int, scrollY: Int, buttons: Int) {
        if (closed || !pcInputActive) return
        val handler = txHandler ?: return
        handler.post {
            val pls = phoneLinkSession ?: return@post
            if (!pls.isPcInputActive) return@post
            pls.submitMouse(dx, dy, scrollX, scrollY, buttons)
        }
    }

    fun submitMouseTap(button: Int) {
        if (closed || !pcInputActive || button == 0) return
        val handler = txHandler ?: return
        handler.post {
            val pls = phoneLinkSession ?: return@post
            if (!pls.isPcInputActive) return@post
            pls.submitMouse(0, 0, 0, 0, button)
            handler.postDelayed(
                {
                    val activePls = phoneLinkSession ?: return@postDelayed
                    if (activePls.isPcInputActive) {
                        activePls.submitMouse(0, 0, 0, 0, 0)
                    }
                },
                MOUSE_TAP_HOLD_MS,
            )
        }
    }

    fun releaseAllPcInput() {
        val pls = phoneLinkSession ?: return
        txHandler?.post { pls.releaseAllPcInput() }
    }

    fun onUserTouch() {
        val pls = phoneLinkSession ?: return
        txHandler?.post { pls.onUserTouch() }
    }

    fun onScreenOff() {
        val pls = phoneLinkSession ?: return
        txHandler?.post { pls.onScreenOff() }
    }

    fun onAppBackground() {
        val pls = phoneLinkSession ?: return
        txHandler?.post { pls.onAppBackground() }
    }

    fun onAppForeground() {
        val pls = phoneLinkSession ?: return
        txHandler?.post { pls.onAppForeground() }
    }

    fun onNetworkChanged() {
        val pls = phoneLinkSession ?: return
        txHandler?.post { pls.onNetworkChanged() }
    }

    fun disconnectByUser() {
        close()
    }

    override fun close() {
        closed = true
        updatePcInputActive(false)
        pcInputCallback = null
        inputCoalescer.reset()
        networkLayer?.setSessionActive(false)
        statsExecutor?.shutdownNow()
        statsExecutor = null
        val handler = txHandler
        val thread = txThread
        val activeSocket = socket
        val activeRebindable = rebindableSocket
        val activeSessionId = sessionId
        val activeLinkSession = phoneLinkSession
        val activeRumble = rumbleController
        val activeMotion = motionController
        val addr = remoteAddress
        val port = remotePort

        txHandler = null
        txThread = null
        rebindableSocket = null
        phoneLinkSession = null
        rumbleController = null
        motionController = null
        sessionId = 0L

        rumbleSink?.cancel()

        if (handler != null && thread != null && thread.isAlive) {
            handler.removeCallbacksAndMessages(null)
            handler.post {
                activeRumble?.close()
                activeMotion?.close()
                if (activeLinkSession != null) {
                    activeLinkSession.userDisconnect()
                    activeLinkSession.close()
                } else if (activeSessionId != 0L && activeSocket != null && !activeSocket.isClosed && addr != null) {
                    sendByeBestEffort(activeSocket, addr, port, activeSessionId)
                }
                reconnectClient?.close()
                reconnectClient = null
                pairingClient?.close()
                pairingClient = null
                stateSender?.close()
                stateSender = null
                activeRebindable?.close()
                activeSocket?.close()
                socket = null
                thread.quitSafely()
            }
        } else {
            activeRumble?.close()
            activeMotion?.close()
            activeLinkSession?.userDisconnect()
            activeLinkSession?.close()
            reconnectClient?.close()
            reconnectClient = null
            pairingClient?.close()
            pairingClient = null
            stateSender?.close()
            stateSender = null
            activeRebindable?.close()
            activeSocket?.close()
            socket = null
        }

        rxThread?.interrupt()
        rxThread = null
    }

    private fun runSecureReconnect(
        host: String,
        port: Int,
        keyStore: IKeyStore,
        hostRecord: PairedHostRecord,
        handler: Handler,
        sessionOptions: PhoneSessionOptions,
        onConnected: () -> Unit,
        onError: (String) -> Unit,
        onStatsUpdated: ((LinkStatsSnapshot) -> Unit)?,
        onSessionStateChanged: ((PhoneSessionState) -> Unit)?,
        onSessionMessage: ((SessionMessage?, String) -> Unit)?,
    ) {
        var secureSocket: RebindableUdpSocket? = null
        var lastUiNotifyNs = 0L
        var everActive = false
        var lastMessageText: String? = null
        try {
            val address = InetAddress.getByName(host)
            remoteAddress = address
            remotePort = port

            val clock = HandlerClock(handler)
            val rumbleCtrl = rumbleSink?.let { RumbleController(clock, it, rumbleStrengthProvider) }
            rumbleController = rumbleCtrl
            val motionCtrl = motionSource?.let {
                MotionLifecycleController(it, motionListener ?: noopMotionListener, motionConfig)
            }
            motionController = motionCtrl
            lateinit var linkSession: PhoneLinkSession
            val rebindable = RebindableUdpSocket(
                address = address,
                port = port,
                socketFactory = { networkLayer?.createBoundSocket(host) ?: DatagramSocket() },
                onPacketReceived = { copy, len ->
                    handler.post { linkSession.onDatagramReceived(copy, len) }
                },
                onFrameSent = {
                    framesSentCount.incrementAndGet()
                    if (linkSession.isSenderRunning) sendGapTracker.record(System.nanoTime())
                },
                onSendError = { e ->
                    Log.w(TAG, "Reconnect UDP send failed: ${e.message}")
                },
                onReceiveCounted = {
                    framesReceivedCount.incrementAndGet()
                },
                trafficClassProvider = { trafficClassValue },
            )
            secureSocket = rebindable
            rebindableSocket = rebindable
            rebindable.bindAndStartRx()
            socket = rebindable.socket
            rxThread = rebindable.rxThread

            linkSession = PhoneLinkSession(
                keyStore = keyStore,
                clock = clock,
                hostRecord = hostRecord,
                options = sessionOptions,
                probeTagProvider = { random.nextInt().toLong() and 0xFFFF_FFFFL },
                onTransmit = { bytes, len ->
                    if (!closed) {
                        rebindable.send(bytes, len)
                    }
                },
                onRebindSocket = {
                    if (!closed) {
                        try {
                            rebindable.bindAndStartRx()
                            socket = rebindable.socket
                            rxThread = rebindable.rxThread
                        } catch (e: Exception) {
                            Log.w(TAG, "Socket rebind failed: ${e.message}")
                            socket = null
                            rxThread = null
                        }
                    }
                },
                onAckReceived = { ackPayload ->
                    lastUiNotifyNs = recordAckStats(ackPayload, lastUiNotifyNs, onStatsUpdated)
                },
                onRumbleReceived = { rumble ->
                    rumbleCtrl?.onRumble(rumble)
                },
                onConfigReceived = { cfg ->
                    updatePcInputActive((cfg.activeFeatures and ConfigFeatures.PC_INPUT) != 0)
                },
                onLocksChanged = { held ->
                    networkLayer?.setSessionActive(held)
                },
                onMessage = { msg, text ->
                    lastMessageText = text
                    if (!closed) {
                        mainHandler.post { onSessionMessage?.invoke(msg, text) }
                    }
                },
                onStateChanged = { newState ->
                    if (closed) return@PhoneLinkSession
                    rumbleCtrl?.onSessionStateChanged(newState)
                    motionCtrl?.onSessionStateChanged(newState)
                    when (newState) {
                        PhoneSessionState.Active -> {
                            sessionId = linkSession.sessionId
                            if (statsExecutor == null) {
                                startStatsLoggerIfDev()
                            }
                            val firstConnect = !everActive
                            everActive = true
                            if (firstConnect) {
                                try {
                                    val kind = NetworkSelector.linkKindFor(networkLayer?.selectInterfaceForTarget(host)?.label)
                                    val cur = keyStore.getPairedHost(hostRecord.hostId) ?: hostRecord
                                    keyStore.savePairedHost(cur.copy(lastAddresses = mapOf(kind to "$host:$port")))
                                } catch (e: Exception) {
                                    Log.w(TAG, "Failed to update host address hint: ${e.message}")
                                }
                            }
                            mainHandler.post {
                                onSessionStateChanged?.invoke(newState)
                                if (firstConnect) onConnected()
                            }
                        }
                        PhoneSessionState.Home,
                        is PhoneSessionState.Failed -> {
                            val hadEverActive = everActive
                            val reasonMsg = networkLayer?.diagnoseNoResponse(
                                lastMessageText ?: "Disconnected.",
                                framesSentCount.get(),
                                framesReceivedCount.get(),
                            ) ?: (lastMessageText ?: "Disconnected.")
                            cleanupEndedSecureSession(linkSession, rebindable)
                            mainHandler.post {
                                onSessionStateChanged?.invoke(newState)
                                if (!hadEverActive || newState is PhoneSessionState.Failed) {
                                    onError(reasonMsg)
                                } else {
                                    onSessionMessage?.invoke(null, reasonMsg)
                                }
                            }
                        }
                        PhoneSessionState.Suspended,
                        PhoneSessionState.Idle -> {
                            updatePcInputActive(false)
                            rebindable.pause()
                            socket = null
                            rxThread = null
                            statsExecutor?.shutdownNow()
                            statsExecutor = null
                            networkLayer?.setSessionActive(false)
                            sessionId = linkSession.sessionId
                            mainHandler.post { onSessionStateChanged?.invoke(newState) }
                        }
                        else -> {
                            sessionId = linkSession.sessionId
                            mainHandler.post { onSessionStateChanged?.invoke(newState) }
                        }
                    }
                },
            )
            phoneLinkSession = linkSession

            linkSession.connect()
        } catch (e: Exception) {
            rebindableSocket = null
            secureSocket?.close()
            socket = null
            rxThread = null
            phoneLinkSession = null
            if (!closed) {
                Log.w(TAG, "Reconnect failed: ${e.message}")
                postError(onError, e.message ?: "Connection failed")
            }
        }
    }

    private fun cleanupEndedSecureSession(linkSession: PhoneLinkSession, secureSocket: RebindableUdpSocket) {
        closed = true
        updatePcInputActive(false)
        inputCoalescer.reset()
        networkLayer?.setSessionActive(false)
        statsExecutor?.shutdownNow()
        statsExecutor = null
        rebindableSocket = null
        phoneLinkSession = null
        rumbleController?.close()
        rumbleController = null
        motionController?.close()
        motionController = null
        sessionId = 0L
        linkSession.close()
        secureSocket.close()
        socket = null
        rxThread = null
        val thread = txThread
        txThread = null
        txHandler = null
        thread?.quitSafely()
    }

    private fun recordAckStats(
        ackPayload: AckPayload,
        prevUiNotifyNs: Long,
        onStatsUpdated: ((LinkStatsSnapshot) -> Unit)?,
    ): Long {
        val nowNs = System.nanoTime()
        ackGapTracker.record(nowNs)
        val rttUs = LinkStatsCalculator.computeRttUs(nowNs / NS_PER_US, ackPayload.echoedPhoneTimestampUs)
        val snapshot = statsCalculator.recordAck(
            rttUs = rttUs,
            rxReceived = ackPayload.rxReceived,
            rxLost = ackPayload.rxLost,
            rxOutOfOrder = ackPayload.rxOutOfOrder,
            hostLoadPct = ackPayload.hostLoadPct,
            hostQueueDepth = ackPayload.hostQueueDepth,
            ackCounter = ackPayload.ackCounter,
        )
        if (isDebugBuild && rttUs >= 0L) {
            synchronized(statsSampleLock) {
                rttRing[rttRingWriteIdx] = rttUs / 1000.0
                rttRingWriteIdx = (rttRingWriteIdx + 1) % RTT_RING_CAPACITY
                if (rttRingCount < RTT_RING_CAPACITY) rttRingCount++
                latestJitterMs = snapshot.jitterMs
                latestLossPct = snapshot.lossPct
            }
        }
        var lastNotify = prevUiNotifyNs
        if (onStatsUpdated != null && (lastNotify == 0L || nowNs - lastNotify >= STATS_UI_NOTIFY_INTERVAL_NS)) {
            lastNotify = nowNs
            mainHandler.post { if (!closed) onStatsUpdated(snapshot) }
        }
        return lastNotify
    }

    private fun runPairing(
        host: String,
        port: Int,
        endpointLabel: String,
        deviceName: String,
        keyStore: IKeyStore,
        handler: Handler,
        onCodeReady: (String) -> Unit,
        onPaired: (PairedHostRecord) -> Unit,
        onError: (String) -> Unit,
    ) {
        var udpSocket: DatagramSocket? = null
        try {
            val address = InetAddress.getByName(host)
            remoteAddress = address
            remotePort = port
            udpSocket = networkLayer?.createBoundSocket(host) ?: DatagramSocket()
            if (trafficClassValue != 0) {
                applyTrafficClass(udpSocket, trafficClassValue)
            }
            socket = udpSocket

            val txPacket = DatagramPacket(ByteArray(1), 0, address, port)
            val clock = HandlerClock(handler)
            val linkKind = NetworkSelector.linkKindFor(networkLayer?.selectInterfaceForTarget(host)?.label)
            val client = PairingClient(
                keyStore = keyStore,
                clock = clock,
                deviceName = deviceName,
                hostAddressHint = linkKind to endpointLabel,
                onTransmit = { bytes, len ->
                    if (!closed && !udpSocket.isClosed) {
                        try {
                            txPacket.setData(bytes, 0, len)
                            udpSocket.send(txPacket)
                            framesSentCount.incrementAndGet()
                        } catch (e: IOException) {
                            if (!closed) Log.w(TAG, "Pairing UDP send failed: ${e.message}")
                        }
                    }
                },
                onCodeReady = { code6 ->
                    mainHandler.post { if (!closed) onCodeReady(code6) }
                },
                onSucceeded = { record ->
                    pairingClient = null
                    udpSocket.close()
                    socket = null
                    val t = txThread
                    txThread = null
                    txHandler = null
                    t?.quitSafely()
                    mainHandler.post { onPaired(record) }
                },
                onFailed = { message ->
                    pairingClient = null
                    udpSocket.close()
                    socket = null
                    val diagnosed = networkLayer?.diagnoseNoResponse(
                        message,
                        framesSentCount.get(),
                        framesReceivedCount.get(),
                    ) ?: message
                    postError(onError, diagnosed)
                },
            )
            pairingClient = client

            val rx = Thread(
                {
                    val rxBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                    val rxPacket = DatagramPacket(rxBuf, rxBuf.size)
                    while (!closed && !udpSocket.isClosed) {
                        try {
                            rxPacket.setData(rxBuf, 0, rxBuf.size)
                            udpSocket.receive(rxPacket)
                            framesReceivedCount.incrementAndGet()
                        } catch (_: IOException) {
                            break
                        }
                        val copy = rxBuf.copyOf(rxPacket.length)
                        handler.post { client.onDatagramReceived(copy, copy.size) }
                    }
                },
                "PhantomPad-UdpPairRx",
            )
            rx.isDaemon = true
            rxThread = rx
            rx.start()

            client.start()
        } catch (e: Exception) {
            udpSocket?.close()
            socket = null
            pairingClient = null
            if (!closed) {
                Log.w(TAG, "Pair failed: ${e.message}")
                postError(onError, e.message ?: "Pairing failed")
            }
        }
    }

    private fun runHandshakeAndStart(
        host: String,
        port: Int,
        handler: Handler,
        onConnected: () -> Unit,
        onError: (String) -> Unit,
        onStatsUpdated: ((LinkStatsSnapshot) -> Unit)?,
    ) {
        var udpSocket: DatagramSocket? = null
        try {
            val address = InetAddress.getByName(host)
            remoteAddress = address
            remotePort = port
            udpSocket = networkLayer?.createBoundSocket(host) ?: DatagramSocket()
            if (trafficClassValue != 0) {
                applyTrafficClass(udpSocket, trafficClassValue)
            }
            socket = udpSocket

            Log.i(TAG, "Sending HELLO to $host:$port")
            val negotiatedSessionId = performHelloHandshake(udpSocket, address, port)
            if (closed) {
                udpSocket.close()
                return
            }
            if (negotiatedSessionId == null) {
                udpSocket.close()
                socket = null
                val diagnosed = networkLayer?.diagnoseNoResponse(
                    "Connection timed out waiting for host",
                    framesSentCount.get(),
                    framesReceivedCount.get(),
                ) ?: "Connection timed out waiting for host"
                postError(onError, diagnosed)
                return
            }

            sessionId = negotiatedSessionId
            udpSocket.soTimeout = 0
            Log.i(TAG, "Connected sessionId=$negotiatedSessionId")

            val txPacket = DatagramPacket(ByteArray(1), 0, address, port)
            val sink = StateFrameSink { buffer, length ->
                if (!closed && !udpSocket.isClosed) {
                    try {
                        txPacket.setData(buffer, 0, length)
                        udpSocket.send(txPacket)
                        sendGapTracker.record(System.nanoTime())
                    } catch (e: IOException) {
                        if (!closed) {
                            Log.w(TAG, "UDP send failed: ${e.message}")
                        }
                    }
                }
            }

            val clock = HandlerClock(handler)
            val sender = StateSender(clock, negotiatedSessionId, sink)
            stateSender = sender

            val rx = Thread(
                { runReceiveLoop(udpSocket, sender, negotiatedSessionId, onStatsUpdated) },
                "PhantomPad-UdpRx",
            )
            rx.isDaemon = true
            rxThread = rx
            rx.start()

            sender.start()
            val motionCtrl = motionSource?.let {
                MotionLifecycleController(it, motionListener ?: noopMotionListener, motionConfig)
            }
            motionController = motionCtrl
            motionCtrl?.onSessionStateChanged(PhoneSessionState.Active)
            networkLayer?.setSessionActive(true)
            mainHandler.post {
                if (!closed) onConnected()
            }
        } catch (e: Exception) {
            udpSocket?.close()
            socket = null
            if (!closed) {
                Log.w(TAG, "Connect failed: ${e.message}")
                postError(onError, e.message ?: "Connection failed")
            }
        }
    }

    private fun performHelloHandshake(
        udpSocket: DatagramSocket,
        address: InetAddress,
        port: Int,
    ): Long? {
        if (!isDebugBuild) {
            throw IllegalStateException("Plaintext dev-link is disabled in Release builds.")
        }
        val helloBuf = ByteArray(ProtocolConstants.HEADER_SIZE + ProtocolConstants.HELLO_PAYLOAD_SIZE)
        val rxBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val headerResult = MutableHeaderResult()
        val clientNonce = nextRandomBytes16()
        val helloPayload = HelloPayload(
            minVersion = ProtocolConstants.VERSION_1,
            maxVersion = ProtocolConstants.VERSION_1,
            capabilities = ProtocolCapabilities.NONE,
            clientId = clientId,
            clientNonce = clientNonce,
            preferredTickHz = 125,
        )

        val startNs = System.nanoTime()
        val deadlineNs = startNs + HELLO_TIMEOUT_MS * NS_PER_MS
        var attemptCounter = 1L

        while (!closed) {
            val nowNs = System.nanoTime()
        ackGapTracker.record(nowNs)
            if (nowNs >= deadlineNs) return null

            val helloHeader = FrameHeader(
                version = ProtocolConstants.VERSION_1,
                type = MessageType.HELLO,
                flags = FrameFlags.NONE,
                sessionId = 0L,
                counter = attemptCounter++,
            )
            val written = FrameWriter.tryWriteHello(helloBuf, 0, helloHeader, helloPayload)
            if (written > 0) {
                udpSocket.send(DatagramPacket(helloBuf, written, address, port))
                framesSentCount.incrementAndGet()
            }

            val attemptDeadlineNs = minOf(nowNs + HELLO_RETRY_MS * NS_PER_MS, deadlineNs)
            while (!closed) {
                val remainingMs = ((attemptDeadlineNs - System.nanoTime()) / NS_PER_MS).toInt()
                if (remainingMs <= 0) break

                udpSocket.soTimeout = remainingMs.coerceAtLeast(1)
                val rxPacket = DatagramPacket(rxBuf, rxBuf.size)
                try {
                    udpSocket.receive(rxPacket)
                } catch (_: SocketTimeoutException) {
                    break
                }

                val headerErr = FrameReader.tryReadHeader(rxBuf, 0, rxPacket.length, headerResult)
                if (headerErr != ProtocolErrorCode.NONE) continue
                if ((headerResult.header.flags and FrameFlags.ENCRYPTED) != 0) continue

                when (headerResult.header.type) {
                    MessageType.HELLO_ACK -> {
                        val ack = FrameReaderPayloads.tryReadHelloAck(
                            rxBuf,
                            headerResult.payloadOffset,
                            headerResult.payloadLength,
                        )
                        if (ack.isOk && headerResult.header.sessionId != 0L) {
                            return headerResult.header.sessionId
                        }
                    }
                    MessageType.ERROR -> {
                        val err = FrameReaderPayloads.tryReadError(
                            rxBuf,
                            headerResult.payloadOffset,
                            headerResult.payloadLength,
                        )
                        val code = err.value?.errorCode ?: 0
                        throw IOException("Host rejected handshake (error=$code)")
                    }
                    else -> Unit
                }
            }
        }
        return null
    }

    private fun runReceiveLoop(
        udpSocket: DatagramSocket,
        sender: StateSender,
        expectedSessionId: Long,
        onStatsUpdated: ((LinkStatsSnapshot) -> Unit)?,
    ) {
        val rxBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val rxPacket = DatagramPacket(rxBuf, rxBuf.size)
        val headerResult = MutableHeaderResult()
        var lastUiNotifyNs = 0L

        while (!closed && !udpSocket.isClosed) {
            try {
                rxPacket.setData(rxBuf, 0, rxBuf.size)
                udpSocket.receive(rxPacket)
            } catch (_: IOException) {
                break
            }

            val headerErr = FrameReader.tryReadHeader(rxBuf, 0, rxPacket.length, headerResult)
            if (headerErr != ProtocolErrorCode.NONE) continue
            if (headerResult.header.sessionId != expectedSessionId) continue

            if (headerResult.header.type == MessageType.ACK) {
                val ack = FrameReaderPayloads.tryReadAck(
                    rxBuf,
                    headerResult.payloadOffset,
                    headerResult.payloadLength,
                )
                if (ack.isOk) {
                    val ackPayload = ack.value!!
                    sender.onAck(ackPayload.ackCounter)
                    lastUiNotifyNs = recordAckStats(ackPayload, lastUiNotifyNs, onStatsUpdated)
                }
            }
        }
    }

    private fun sendByeBestEffort(
        udpSocket: DatagramSocket,
        address: InetAddress,
        port: Int,
        activeSessionId: Long,
    ) {
        try {
            val buf = ByteArray(ProtocolConstants.HEADER_SIZE + ProtocolConstants.BYE_BODY_SIZE)
            val header = FrameHeader(
                version = ProtocolConstants.VERSION_1,
                type = MessageType.BYE,
                flags = FrameFlags.NONE,
                sessionId = activeSessionId,
                counter = 0L,
            )
            val written = FrameWriter.tryWriteBye(
                buf,
                0,
                header,
                ByePayload(ByeReason.USER, ProtocolErrorCode.NONE.code),
                reliable = null,
            )
            if (written > 0) {
                udpSocket.send(DatagramPacket(buf, written, address, port))
            }
        } catch (_: IOException) {
            // Best-effort BYE during teardown.
        }
    }

    private fun postError(onError: (String) -> Unit, message: String) {
        val thread = txThread
        txThread = null
        txHandler = null
        thread?.quitSafely()
        mainHandler.post { onError(message) }
    }

    private fun nextRandomBytes16(): Bytes16 {
        val raw = ByteArray(Bytes16.SIZE)
        random.nextBytes(raw)
        return Bytes16.tryFrom(raw, 0, Bytes16.SIZE) ?: Bytes16.ZERO
    }

    private class HandlerClock(private val handler: Handler) : IClock {
        override fun nowNs(): Long = System.nanoTime()

        override fun schedule(delayNs: Long, callback: Runnable): ScheduledTask {
            val delayMs = if (delayNs <= 0L) 0L else (delayNs + NS_PER_MS - 1L) / NS_PER_MS
            handler.postDelayed(callback, delayMs)
            return ScheduledTask { handler.removeCallbacks(callback) }
        }
    }

    private fun startStatsLoggerIfDev() {
        if (!isDebugBuild || statsDir == null) return
        statsExecutor?.shutdownNow()
        val logger = PhoneStatsCsvLogger(statsDir)
        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "PhantomPad-StatsLog").apply { isDaemon = true }
        }
        statsExecutor = exec
        exec.scheduleAtFixedRate({
            if (closed || sessionId == 0L) return@scheduleAtFixedRate
            val count: Int
            val jitter: Double
            val loss: Double
            synchronized(statsSampleLock) {
                count = rttRingCount
                if (count > 0) {
                    System.arraycopy(rttRing, 0, rttScratch, 0, count)
                    rttRingCount = 0
                    rttRingWriteIdx = 0
                }
                jitter = if (count > 0) latestJitterMs else Double.NaN
                loss = latestLossPct
            }
            val p50: Double
            val p95: Double
            val p99: Double
            if (count > 0) {
                Arrays.sort(rttScratch, 0, count)
                p50 = PhoneStatsCsvFormatter.percentile(rttScratch, count, 50.0)
                p95 = PhoneStatsCsvFormatter.percentile(rttScratch, count, 95.0)
                p99 = PhoneStatsCsvFormatter.percentile(rttScratch, count, 99.0)
            } else {
                p50 = Double.NaN
                p95 = Double.NaN
                p99 = Double.NaN
            }
            val fps = sendGapTracker.takeCountAndReset()
            val sendGapMaxMs = sendGapTracker.takeMaxGapMsAndReset()
            val acksReceived = ackGapTracker.takeCountAndReset()
            val ackGapMaxMs = ackGapTracker.takeMaxGapMsAndReset()
            try {
                logger.append(
                    PhoneStatsSample(
                        timestampUtcMs = System.currentTimeMillis(),
                        rttP50Ms = p50,
                        rttP95Ms = p95,
                        rttP99Ms = p99,
                        jitterMs = jitter,
                        lossPct = loss,
                        framesPerS = fps,
                        acksReceived = acksReceived,
                        sendGapMaxMs = sendGapMaxMs,
                        ackGapMaxMs = ackGapMaxMs,
                        trafficClass = trafficClassValue,
                    )
                )
            } catch (_: Exception) {
            }
        }, 1L, 1L, TimeUnit.SECONDS)
    }

    companion object {
        private const val TAG = "PhantomPad"
        private const val HELLO_RETRY_MS = 250L
        private const val HELLO_TIMEOUT_MS = 5_000L
        private const val NS_PER_MS = 1_000_000L
        private const val NS_PER_US = 1_000L
        private const val STATS_UI_NOTIFY_INTERVAL_NS = 150L * NS_PER_MS
        private const val MOUSE_TAP_HOLD_MS = 16L
        private const val RTT_RING_CAPACITY = 256
        const val TRAFFIC_CLASS_EF = 0xB8

        fun parseHostPort(input: String): Pair<String, Int>? {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return null
            val colon = trimmed.lastIndexOf(':')
            if (colon == -1) {
                return trimmed to ProtocolConstants.DEFAULT_UDP_PORT
            }
            val host = trimmed.substring(0, colon).trim()
            val portStr = trimmed.substring(colon + 1).trim()
            if (host.isEmpty()) return null
            val port = portStr.toIntOrNull() ?: return null
            if (port !in 1..65535) return null
            return host to port
        }
    }
}

internal class RebindableUdpSocket(
    address: InetAddress,
    port: Int,
    private val socketFactory: () -> DatagramSocket,
    private val onPacketReceived: (ByteArray, Int) -> Unit,
    private val onFrameSent: () -> Unit = {},
    private val onSendError: ((IOException) -> Unit)? = null,
    private val onReceiveCounted: () -> Unit = {},
    private val trafficClassProvider: () -> Int = { UdpPadClient.TRAFFIC_CLASS_EF },
) : Closeable {
    @Volatile
    var socket: DatagramSocket? = null
        private set

    @Volatile
    var rxThread: Thread? = null
        private set

    @Volatile
    private var closed = false

    private val txPacket = DatagramPacket(ByteArray(1), 0, address, port)

    fun bindAndStartRx() {
        closeCurrentSocketAndRx()
        if (closed) return
        val newSocket = socketFactory()
        val tc = trafficClassProvider()
        if (tc != 0) {
            try {
                newSocket.trafficClass = tc
            } catch (_: IOException) {
            }
        }
        socket = newSocket
        val rx = Thread(
            {
                val rxBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
                val rxPacket = DatagramPacket(rxBuf, rxBuf.size)
                while (!closed && !newSocket.isClosed) {
                    try {
                        rxPacket.setData(rxBuf, 0, rxBuf.size)
                        newSocket.receive(rxPacket)
                        onReceiveCounted()
                    } catch (_: IOException) {
                        break
                    }
                    val copy = rxBuf.copyOf(rxPacket.length)
                    onPacketReceived(copy, copy.size)
                }
            },
            "PhantomPad-UdpSecureRx",
        )
        rx.isDaemon = true
        rxThread = rx
        rx.start()
    }

    fun setTrafficClass(tc: Int): Boolean {
        val active = socket ?: return false
        if (closed || active.isClosed) return false
        return try {
            active.trafficClass = tc
            true
        } catch (_: IOException) {
            false
        }
    }

    fun send(bytes: ByteArray, length: Int) {
        val active = socket ?: return
        if (closed || active.isClosed) return
        try {
            txPacket.setData(bytes, 0, length)
            active.send(txPacket)
            onFrameSent()
        } catch (e: IOException) {
            if (!closed) onSendError?.invoke(e)
        }
    }

    fun pause() {
        closeCurrentSocketAndRx()
    }

    private fun closeCurrentSocketAndRx() {
        val oldSocket = socket
        socket = null
        oldSocket?.close()
        rxThread?.interrupt()
        rxThread = null
    }

    override fun close() {
        closed = true
        closeCurrentSocketAndRx()
    }
}

/** 0-alloc single-slot input coalescer between UI touch events and the UDP sender thread. */
internal class InputCoalescer {
    private val lock = Any()
    private var dirty = false
    private var buttons = 0
    private var leftX = 0
    private var leftY = 0
    private var rightX = 0
    private var rightY = 0
    private var leftTrigger = 0
    private var rightTrigger = 0
    private var gyroX = 0
    private var gyroY = 0
    private var gyroZ = 0
    private var accelX = 0
    private var accelY = 0
    private var accelZ = 0
    private var motionFlags = 0

    fun offer(
        buttons: Int,
        leftX: Int,
        leftY: Int,
        rightX: Int,
        rightY: Int,
        leftTrigger: Int,
        rightTrigger: Int,
        gyroX: Int = 0,
        gyroY: Int = 0,
        gyroZ: Int = 0,
        accelX: Int = 0,
        accelY: Int = 0,
        accelZ: Int = 0,
        motionFlags: Int = 0,
    ): Boolean {
        synchronized(lock) {
            this.buttons = buttons
            this.leftX = leftX
            this.leftY = leftY
            this.rightX = rightX
            this.rightY = rightY
            this.leftTrigger = leftTrigger
            this.rightTrigger = rightTrigger
            this.gyroX = gyroX
            this.gyroY = gyroY
            this.gyroZ = gyroZ
            this.accelX = accelX
            this.accelY = accelY
            this.accelZ = accelZ
            this.motionFlags = motionFlags
            if (dirty) return false
            dirty = true
            return true
        }
    }

    fun drain(out: IntArray): Boolean {
        synchronized(lock) {
            if (!dirty) return false
            dirty = false
            out[0] = buttons
            out[1] = leftX
            out[2] = leftY
            out[3] = rightX
            out[4] = rightY
            out[5] = leftTrigger
            out[6] = rightTrigger
            out[7] = gyroX
            out[8] = gyroY
            out[9] = gyroZ
            out[10] = accelX
            out[11] = accelY
            out[12] = accelZ
            out[13] = motionFlags
            return true
        }
    }

    fun reset() {
        synchronized(lock) {
            dirty = false
            buttons = 0
            leftX = 0
            leftY = 0
            rightX = 0
            rightY = 0
            leftTrigger = 0
            rightTrigger = 0
            gyroX = 0
            gyroY = 0
            gyroZ = 0
            accelX = 0
            accelY = 0
            accelZ = 0
            motionFlags = 0
        }
    }

    companion object {
        const val FIELD_COUNT = 14
    }
}
