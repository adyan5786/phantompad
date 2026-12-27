package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.pad.StateSenderOptions
import io.github.adyan5786.phantompad.core.protocol.AckPayload
import io.github.adyan5786.phantompad.core.protocol.ByeReason
import io.github.adyan5786.phantompad.core.protocol.ConfigPayload
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange
import io.github.adyan5786.phantompad.core.protocol.RumblePayload
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import io.github.adyan5786.phantompad.core.trust.IKeyStore
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import java.io.Closeable

/** Pure coordinator wiring [PhoneSession] lifecycle rules to [ReconnectClient] and [IClock]. */
class PhoneLinkSession(
    private val keyStore: IKeyStore,
    private val clock: IClock,
    private val hostRecord: PairedHostRecord,
    private val onTransmit: (ByteArray, Int) -> Unit,
    options: PhoneSessionOptions = PhoneSessionOptions(),
    private val versionRange: ProtocolVersionRange = ProtocolVersionRange.CURRENT,
    private val stateSenderOptions: StateSenderOptions = StateSenderOptions(),
    private val onAckReceived: ((AckPayload) -> Unit)? = null,
    private val onStateChanged: ((PhoneSessionState) -> Unit)? = null,
    private val onMessage: ((SessionMessage?, String) -> Unit)? = null,
    private val onLocksChanged: ((Boolean) -> Unit)? = null,
    private val onSensorsChanged: ((Boolean) -> Unit)? = null,
    private val probeTagProvider: (() -> Long)? = null,
    private val onRebindSocket: (() -> Unit)? = null,
    private val onRumbleReceived: ((RumblePayload) -> Unit)? = null,
    private val onConfigReceived: ((ConfigPayload) -> Unit)? = null,
) : Closeable {

    private val actionQueue = ArrayDeque<PhoneAction>()
    private var draining = false
    private var closed = false
    private var clientGeneration = 0L
    private var client: ReconnectClient? = null
    private var reconnectDelayTask: ScheduledTask? = null
    private var lastFailureDetail: String? = null
    private var lastNotifiedState: PhoneSessionState = PhoneSessionState.Home

    val session: PhoneSession = PhoneSession(options, clock) { enqueueAndDrain(it) }
    val state: PhoneSessionState get() = session.state
    val lastEndReason: EndReason? get() = session.lastEndReason
    val canAutoReconnect: Boolean get() = session.canAutoReconnect
    val sessionId: Long get() = client?.sessionId ?: 0L
    var isSensorsActive: Boolean = false
        private set
    var isLocksHeld: Boolean = false
        private set
    var pendingSocketRebind: Boolean = false
        private set
    val isSenderRunning: Boolean get() = client?.isSenderRunning == true
    val isPcInputActive: Boolean get() = client?.isPcInputActive == true

    fun connect(): Boolean = !closed && session.apply(PhoneSessionEvent.UserConnect).accepted
    fun userDisconnect() {
        client?.releaseAllPcInput()
        if (!closed && session.state != PhoneSessionState.Home) session.apply(PhoneSessionEvent.UserDisconnect)
    }
    fun onScreenOff() {
        client?.releaseAllPcInput()
        if (!closed && isConnectedOrReconnecting()) session.apply(PhoneSessionEvent.ScreenOff)
    }
    fun onAppBackground() {
        client?.releaseAllPcInput()
        if (!closed && isConnectedOrReconnecting()) session.apply(PhoneSessionEvent.AppBackground)
    }
    fun onAppForeground() {
        if (closed) return
        if (session.state == PhoneSessionState.Suspended) {
            if (session.canAutoReconnect) {
                pendingSocketRebind = true
            } else {
                pendingSocketRebind = false
            }
            session.apply(PhoneSessionEvent.AppForeground)
        }
    }

    fun onNetworkChanged() {
        if (closed) return
        when {
            isConnectedOrReconnecting() -> {
                pendingSocketRebind = true
                session.apply(PhoneSessionEvent.NetworkChanged)
            }
            session.state == PhoneSessionState.Suspended || session.state == PhoneSessionState.Idle -> {
                pendingSocketRebind = true
            }
        }
    }
    fun onLossHigh() { if (!closed && session.state == PhoneSessionState.Active) session.apply(PhoneSessionEvent.LossHigh) }
    fun onLossRecovered() { if (!closed && session.state == PhoneSessionState.Weak) session.apply(PhoneSessionEvent.LossRecovered) }

    fun onUserTouch() {
        if (closed) return
        when (session.state) {
            PhoneSessionState.Idle -> {
                pendingSocketRebind = session.canAutoReconnect
                session.apply(PhoneSessionEvent.FirstTouchAfterIdle)
            }
            PhoneSessionState.Active, PhoneSessionState.Weak -> session.onInputActivity()
            else -> Unit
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
        if (session.state != PhoneSessionState.Active && session.state != PhoneSessionState.Weak) return
        session.onInputActivity()
        client?.submitState(
            buttons, leftX, leftY, rightX, rightY, leftTrigger, rightTrigger,
            gyroX, gyroY, gyroZ, accelX, accelY, accelZ, motionFlags,
        )
    }

    fun submitKeyboard(action: Int, keyCode: Int, modifiers: Int): Boolean {
        if (closed) return false
        if (session.state != PhoneSessionState.Active && session.state != PhoneSessionState.Weak) return false
        session.onInputActivity()
        return client?.submitKeyboard(action, keyCode, modifiers) == true
    }

    fun submitMouse(dx: Int, dy: Int, scrollX: Int, scrollY: Int, buttons: Int): Boolean {
        if (closed) return false
        if (session.state != PhoneSessionState.Active && session.state != PhoneSessionState.Weak) return false
        session.onInputActivity()
        return client?.submitMouse(dx, dy, scrollX, scrollY, buttons) == true
    }

    fun releaseAllPcInput() {
        if (closed) return
        client?.releaseAllPcInput()
    }

    fun onDatagramReceived(frame: ByteArray, length: Int = frame.size) {
        if (closed) return
        client?.onDatagramReceived(frame, length)
    }

    override fun close() {
        if (closed) return
        closed = true
        pendingSocketRebind = false
        actionQueue.clear()
        reconnectDelayTask?.cancel()
        reconnectDelayTask = null
        setSensors(false)
        setLocks(false)
        closeClient(byeReason = null)
    }

    private fun isConnectedOrReconnecting(): Boolean =
        when (session.state) {
            PhoneSessionState.Active,
            PhoneSessionState.Weak,
            PhoneSessionState.Reconnecting -> true
            else -> false
        }

    private fun enqueueAndDrain(transition: PhoneSessionTransition) {
        if (closed) return
        for (action in transition.actions) {
            actionQueue.addLast(action)
        }
        if (draining) return
        draining = true
        try {
            while (actionQueue.isNotEmpty() && !closed) {
                executeAction(actionQueue.removeFirst())
            }
            if (!closed && session.state != lastNotifiedState) {
                lastNotifiedState = session.state
                onStateChanged?.invoke(lastNotifiedState)
            }
        } finally {
            draining = false
        }
    }

    private fun executeAction(action: PhoneAction) {
        when (action) {
            PhoneAction.StartDiscovery -> {
                session.apply(PhoneSessionEvent.HostFound)
            }
            PhoneAction.StartHandshake -> {
                startReconnectClient(
                    maxRetries = NORMAL_MAX_RETRIES,
                    retryIntervalMs = NORMAL_RETRY_INTERVAL_MS,
                )
            }
            PhoneAction.StartSensorsAndSender -> {
                setLocks(true)
                setSensors(true)
                client?.startSender()
            }
            is PhoneAction.SendBye -> {
                client?.releaseAllPcInput()
                client?.stopSender()
                setSensors(false)
                setLocks(false)
                client?.sendBye(action.reason)
            }
            PhoneAction.StopSensorsAndSender -> {
                client?.releaseAllPcInput()
                client?.stopSender()
                setSensors(false)
                setLocks(false)
                closeClient(byeReason = null)
            }
            PhoneAction.ReleaseLocks -> {
                setSensors(false)
                setLocks(false)
            }
            PhoneAction.CloseConnection -> {
                if (session.state == PhoneSessionState.Home || session.state is PhoneSessionState.Failed) {
                    pendingSocketRebind = false
                }
                reconnectDelayTask?.cancel()
                reconnectDelayTask = null
                client?.releaseAllPcInput()
                setSensors(false)
                setLocks(false)
                closeClient(byeReason = null)
            }
            is PhoneAction.StartReconnect -> {
                reconnectDelayTask?.cancel()
                reconnectDelayTask = null
                val retries = if (action.fastPath) FAST_PATH_MAX_RETRIES else RECONNECT_MAX_RETRIES
                val intervalMs = RECONNECT_ATTEMPT_TIMEOUT_MS
                if (action.delayMs <= 0L) {
                    startReconnectClient(maxRetries = retries, retryIntervalMs = intervalMs)
                } else {
                    val expectedState = session.state
                    reconnectDelayTask = clock.schedule(action.delayMs * MS_TO_NS) {
                        reconnectDelayTask = null
                        if (!closed && session.state == expectedState) {
                            startReconnectClient(maxRetries = retries, retryIntervalMs = intervalMs)
                        }
                    }
                }
            }
            is PhoneAction.ShowMessage -> {
                val text = formatSessionMessage(action.message, lastFailureDetail)
                onMessage?.invoke(action.message, text)
            }
        }
    }

    private fun startReconnectClient(maxRetries: Int, retryIntervalMs: Long) {
        closeClient(byeReason = null)
        lastFailureDetail = null
        if (pendingSocketRebind) {
            pendingSocketRebind = false
            onRebindSocket?.invoke()
        }
        val gen = ++clientGeneration
        val newClient = ReconnectClient(
            keyStore = keyStore,
            clock = clock,
            hostRecord = hostRecord,
            versionRange = versionRange,
            probeTagProvider = probeTagProvider,
            onTransmit = onTransmit,
            onConnected = {
                if (!closed && gen == clientGeneration) {
                    session.apply(PhoneSessionEvent.HandshakeOk)
                }
            },
            onFailed = {},
            onAckReceived = { ack ->
                if (!closed && gen == clientGeneration) {
                    session.onAckReceived()
                    onAckReceived?.invoke(ack)
                }
            },
            onRumbleReceived = { rumble ->
                if (!closed && gen == clientGeneration &&
                    (session.state == PhoneSessionState.Active || session.state == PhoneSessionState.Weak)
                ) {
                    onRumbleReceived?.invoke(rumble)
                }
            },
            onConfigReceived = { cfg ->
                if (!closed && gen == clientGeneration) {
                    onConfigReceived?.invoke(cfg)
                }
            },
            stateSenderOptions = stateSenderOptions,
            retryIntervalMs = retryIntervalMs,
            maxHandshakeRetries = maxRetries,
            autoStartSender = false,
            onFailedWithReason = { reason, msg ->
                if (!closed && gen == clientGeneration) {
                    lastFailureDetail = msg
                    closeClient(byeReason = null)
                    session.apply(PhoneSessionEvent.HandshakeFail(reason))
                }
            },
            onRemoteBye = { _ ->
                if (!closed && gen == clientGeneration) {
                    lastFailureDetail = "Disconnected by host."
                    closeClient(byeReason = null)
                    session.apply(PhoneSessionEvent.UserDisconnect)
                    onMessage?.invoke(null, "Disconnected by host.")
                }
            },
        )
        client = newClient
        newClient.start()
    }

    private fun closeClient(byeReason: ByeReason?) {
        clientGeneration++
        val current = client
        client = null
        current?.close(byeReason)
    }

    private fun setLocks(held: Boolean) {
        if (isLocksHeld != held) {
            isLocksHeld = held
            onLocksChanged?.invoke(held)
        }
    }

    private fun setSensors(active: Boolean) {
        if (isSensorsActive != active) {
            isSensorsActive = active
            onSensorsChanged?.invoke(active)
        }
    }

    companion object {
        private const val MS_TO_NS = 1_000_000L
        private const val NORMAL_RETRY_INTERVAL_MS = 350L
        private const val NORMAL_MAX_RETRIES = 14
        private const val FAST_PATH_MAX_RETRIES = 3
        private const val RECONNECT_ATTEMPT_TIMEOUT_MS = 250L
        private const val RECONNECT_MAX_RETRIES = 0

        fun formatSessionMessage(message: SessionMessage, detail: String? = null): String =
            when (message) {
                SessionMessage.CONNECTION_WEAK -> "Connection weak"
                SessionMessage.PAUSED_IDLE -> "Paused due to inactivity. Touch anywhere to resume."
                SessionMessage.NETWORK_CHANGED -> "Network changed. Reconnecting..."
                SessionMessage.NETWORK_RETRY_FAILED -> "Network changed. Reconnect failed."
                SessionMessage.RECONNECT_TIMED_OUT -> "Disconnected: reconnect timed out after 20 s."
                SessionMessage.FAST_RECONNECT_FAILED -> detail ?: "Session expired. Tap Connect to resume."
                SessionMessage.HANDSHAKE_FAILED -> detail ?: "Connection failed."
            }
    }
}
