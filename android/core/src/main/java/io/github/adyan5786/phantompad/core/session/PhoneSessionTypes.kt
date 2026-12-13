package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.PhantomPadDefaults
import io.github.adyan5786.phantompad.core.protocol.ByeReason

enum class PhoneSessionStateKind {
    HOME,
    DISCOVERING,
    CONNECTING,
    ACTIVE,
    WEAK,
    RECONNECTING,
    SUSPENDED,
    IDLE,
    FAILED,
}

sealed interface PhoneSessionState {
    val kind: PhoneSessionStateKind

    data object Home : PhoneSessionState {
        override val kind: PhoneSessionStateKind = PhoneSessionStateKind.HOME
    }

    data object Discovering : PhoneSessionState {
        override val kind: PhoneSessionStateKind = PhoneSessionStateKind.DISCOVERING
    }

    data object Connecting : PhoneSessionState {
        override val kind: PhoneSessionStateKind = PhoneSessionStateKind.CONNECTING
    }

    data object Active : PhoneSessionState {
        override val kind: PhoneSessionStateKind = PhoneSessionStateKind.ACTIVE
    }

    data object Weak : PhoneSessionState {
        override val kind: PhoneSessionStateKind = PhoneSessionStateKind.WEAK
    }

    data object Reconnecting : PhoneSessionState {
        override val kind: PhoneSessionStateKind = PhoneSessionStateKind.RECONNECTING
    }

    data object Suspended : PhoneSessionState {
        override val kind: PhoneSessionStateKind = PhoneSessionStateKind.SUSPENDED
    }

    data object Idle : PhoneSessionState {
        override val kind: PhoneSessionStateKind = PhoneSessionStateKind.IDLE
    }

    data class Failed(val reason: FailReason) : PhoneSessionState {
        override val kind: PhoneSessionStateKind = PhoneSessionStateKind.FAILED
    }
}

enum class FailReason(val isFatalOnReconnect: Boolean) {
    AUTH_FAILED(isFatalOnReconnect = true),
    REJECTED(isFatalOnReconnect = true),
    UNSUPPORTED_VERSION(isFatalOnReconnect = true),
    HANDSHAKE_TIMEOUT(isFatalOnReconnect = false),
    TRANSPORT_ERROR(isFatalOnReconnect = false),
}

enum class EndReason(val code: Int, val allowsAutoReconnect: Boolean) {
    USER(code = 0, allowsAutoReconnect = false),
    SUSPEND(code = 1, allowsAutoReconnect = true),
    IDLE(code = 2, allowsAutoReconnect = true),
    LINK_LOSS(code = 3, allowsAutoReconnect = true),
    NETWORK_CHANGE(code = 4, allowsAutoReconnect = false),
    HANDSHAKE_FAILED(code = 5, allowsAutoReconnect = false);

    companion object {
        fun fromCode(code: Int): EndReason? = entries.firstOrNull { it.code == code }
    }
}

enum class PhoneSessionEventKind {
    USER_CONNECT,
    HOST_FOUND,
    HANDSHAKE_OK,
    HANDSHAKE_FAIL,
    ACK_TIMEOUT,
    LOSS_HIGH,
    LOSS_RECOVERED,
    NETWORK_CHANGED,
    SCREEN_OFF,
    APP_BACKGROUND,
    APP_FOREGROUND,
    IDLE_TIMEOUT,
    FIRST_TOUCH_AFTER_IDLE,
    USER_DISCONNECT,
    GIVE_UP,
}

sealed interface PhoneSessionEvent {
    val kind: PhoneSessionEventKind

    data object UserConnect : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.USER_CONNECT
    }

    data object HostFound : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.HOST_FOUND
    }

    data object HandshakeOk : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.HANDSHAKE_OK
    }

    data class HandshakeFail(val reason: FailReason = FailReason.TRANSPORT_ERROR) : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.HANDSHAKE_FAIL
    }

    data object AckTimeout : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.ACK_TIMEOUT
    }

    data object LossHigh : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.LOSS_HIGH
    }

    data object LossRecovered : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.LOSS_RECOVERED
    }

    data object NetworkChanged : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.NETWORK_CHANGED
    }

    data object ScreenOff : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.SCREEN_OFF
    }

    data object AppBackground : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.APP_BACKGROUND
    }

    data object AppForeground : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.APP_FOREGROUND
    }

    data object IdleTimeout : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.IDLE_TIMEOUT
    }

    data object FirstTouchAfterIdle : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.FIRST_TOUCH_AFTER_IDLE
    }

    data object UserDisconnect : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.USER_DISCONNECT
    }

    data object GiveUp : PhoneSessionEvent {
        override val kind: PhoneSessionEventKind = PhoneSessionEventKind.GIVE_UP
    }
}

enum class SessionMessage {
    CONNECTION_WEAK,
    PAUSED_IDLE,
    NETWORK_CHANGED,
    NETWORK_RETRY_FAILED,
    RECONNECT_TIMED_OUT,
    FAST_RECONNECT_FAILED,
    HANDSHAKE_FAILED,
}

sealed interface PhoneAction {
    data object StartDiscovery : PhoneAction
    data object StartHandshake : PhoneAction
    data object StartSensorsAndSender : PhoneAction
    data class SendBye(val reason: ByeReason) : PhoneAction
    data object StopSensorsAndSender : PhoneAction
    data object ReleaseLocks : PhoneAction
    data object CloseConnection : PhoneAction
    data class StartReconnect(
        val attempt: Int,
        val delayMs: Long,
        val fastPath: Boolean = false,
    ) : PhoneAction

    data class ShowMessage(val message: SessionMessage) : PhoneAction
}

data class PhoneSessionOptions(
    val ackTimeoutMs: Long = DEFAULT_ACK_TIMEOUT_MS,
    val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    val giveUpTimeoutMs: Long = DEFAULT_GIVE_UP_TIMEOUT_MS,
    val reconnectBackoffMs: List<Long> = DEFAULT_RECONNECT_BACKOFF_MS,
) {
    init {
        require(ackTimeoutMs > 0L) { "ackTimeoutMs must be positive: $ackTimeoutMs" }
        require(idleTimeoutMs > 0L) { "idleTimeoutMs must be positive: $idleTimeoutMs" }
        require(giveUpTimeoutMs > 0L) { "giveUpTimeoutMs must be positive: $giveUpTimeoutMs" }
        require(reconnectBackoffMs.isNotEmpty()) { "reconnectBackoffMs must not be empty" }
        require(reconnectBackoffMs.all { it >= 0L }) { "reconnectBackoffMs entries must be non-negative" }
    }

    fun backoffDelayMs(attempt: Int): Long {
        require(attempt >= 1) { "attempt must be >= 1: $attempt" }
        val index = (attempt - 1).coerceAtMost(reconnectBackoffMs.lastIndex)
        return reconnectBackoffMs[index]
    }

    companion object {
        const val DEFAULT_ACK_TIMEOUT_MS: Long = PhantomPadDefaults.ACK_TIMEOUT_MS
        const val DEFAULT_IDLE_TIMEOUT_MS: Long = PhantomPadDefaults.IDLE_TIMEOUT_MS
        const val DEFAULT_GIVE_UP_TIMEOUT_MS: Long = PhantomPadDefaults.GIVE_UP_TIMEOUT_MS
        val DEFAULT_RECONNECT_BACKOFF_MS: List<Long> = listOf(0L, 100L, 250L, 500L, 1_000L)
    }
}

data class PhoneSessionTransition(
    val previousState: PhoneSessionState,
    val newState: PhoneSessionState,
    val lastEndReason: EndReason?,
    val accepted: Boolean,
    val actions: List<PhoneAction>,
)
