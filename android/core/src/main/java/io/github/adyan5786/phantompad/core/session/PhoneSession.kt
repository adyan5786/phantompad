package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.protocol.ByeReason
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask

/** Pure phone session lifecycle state machine with optional IClock-driven timeouts. */
class PhoneSession(
    val options: PhoneSessionOptions = PhoneSessionOptions(),
    private val clock: IClock? = null,
    private val onTransition: ((PhoneSessionTransition) -> Unit)? = null,
) {
    var state: PhoneSessionState = PhoneSessionState.Home
        private set

    var lastEndReason: EndReason? = null
        private set

    var illegalEventCount: Long = 0L
        private set

    var reconnectAttempt: Int = 0
        private set

    var isNetworkRetryOnly: Boolean = false
        private set

    var isFastPathConnect: Boolean = false
        private set

    val canAutoReconnect: Boolean
        get() = lastEndReason?.allowsAutoReconnect == true

    private var ackTask: ScheduledTask? = null
    private var idleTask: ScheduledTask? = null
    private var giveUpTask: ScheduledTask? = null

    fun apply(event: PhoneSessionEvent): PhoneSessionTransition {
        val prev = state
        val transition = when (prev) {
            PhoneSessionState.Home -> handleHome(prev, event)
            PhoneSessionState.Discovering -> handleDiscovering(prev, event)
            PhoneSessionState.Connecting -> handleConnecting(prev, event)
            PhoneSessionState.Active -> handleActive(prev, event)
            PhoneSessionState.Weak -> handleWeak(prev, event)
            PhoneSessionState.Reconnecting -> handleReconnecting(prev, event)
            PhoneSessionState.Suspended -> handleSuspended(prev, event)
            PhoneSessionState.Idle -> handleIdle(prev, event)
            is PhoneSessionState.Failed -> handleFailed(prev, event)
        }
        if (transition.accepted) {
            syncTimers(prev, transition.newState)
            onTransition?.invoke(transition)
        }
        return transition
    }

    fun onAckReceived() {
        if (state == PhoneSessionState.Active || state == PhoneSessionState.Weak) {
            scheduleAckTimer()
        }
    }

    fun onInputActivity() {
        if (state == PhoneSessionState.Active || state == PhoneSessionState.Weak) {
            scheduleIdleTimer()
        }
    }

    private fun handleHome(prev: PhoneSessionState, event: PhoneSessionEvent): PhoneSessionTransition =
        when (event) {
            PhoneSessionEvent.UserConnect -> startDiscovery(prev)
            else -> reject(prev)
        }

    private fun handleDiscovering(prev: PhoneSessionState, event: PhoneSessionEvent): PhoneSessionTransition =
        when (event) {
            PhoneSessionEvent.HostFound -> {
                isFastPathConnect = false
                accept(prev, PhoneSessionState.Connecting, listOf(PhoneAction.StartHandshake))
            }
            PhoneSessionEvent.UserDisconnect -> endToHome(prev, EndReason.USER, sendBye = null)
            else -> reject(prev)
        }

    private fun handleConnecting(prev: PhoneSessionState, event: PhoneSessionEvent): PhoneSessionTransition =
        when (event) {
            PhoneSessionEvent.HandshakeOk -> enterActive(prev)
            is PhoneSessionEvent.HandshakeFail -> {
                if (isFastPathConnect) {
                    isFastPathConnect = false
                    lastEndReason = EndReason.HANDSHAKE_FAILED
                    accept(
                        prev,
                        PhoneSessionState.Home,
                        listOf(
                            PhoneAction.CloseConnection,
                            PhoneAction.ReleaseLocks,
                            PhoneAction.ShowMessage(SessionMessage.FAST_RECONNECT_FAILED),
                        ),
                    )
                } else {
                    lastEndReason = EndReason.HANDSHAKE_FAILED
                    accept(
                        prev,
                        PhoneSessionState.Failed(event.reason),
                        listOf(
                            PhoneAction.CloseConnection,
                            PhoneAction.ReleaseLocks,
                            PhoneAction.ShowMessage(SessionMessage.HANDSHAKE_FAILED),
                        ),
                    )
                }
            }
            PhoneSessionEvent.UserDisconnect -> endToHome(prev, EndReason.USER, sendBye = null)
            else -> reject(prev)
        }

    private fun handleActive(prev: PhoneSessionState, event: PhoneSessionEvent): PhoneSessionTransition =
        when (event) {
            PhoneSessionEvent.LossHigh ->
                accept(prev, PhoneSessionState.Weak, listOf(PhoneAction.ShowMessage(SessionMessage.CONNECTION_WEAK)))
            else -> handleConnectedCommon(prev, event)
        }

    private fun handleWeak(prev: PhoneSessionState, event: PhoneSessionEvent): PhoneSessionTransition =
        when (event) {
            PhoneSessionEvent.LossRecovered -> accept(prev, PhoneSessionState.Active, emptyList())
            else -> handleConnectedCommon(prev, event)
        }

    private fun handleConnectedCommon(prev: PhoneSessionState, event: PhoneSessionEvent): PhoneSessionTransition =
        when (event) {
            PhoneSessionEvent.AckTimeout -> {
                lastEndReason = EndReason.LINK_LOSS
                isNetworkRetryOnly = false
                reconnectAttempt = 1
                accept(
                    prev,
                    PhoneSessionState.Reconnecting,
                    listOf(
                        PhoneAction.StopSensorsAndSender,
                        PhoneAction.StartReconnect(attempt = 1, delayMs = options.backoffDelayMs(1)),
                    ),
                )
            }
            PhoneSessionEvent.NetworkChanged -> startNetworkRetry(prev, stopSensors = true)
            PhoneSessionEvent.ScreenOff,
            PhoneSessionEvent.AppBackground -> {
                lastEndReason = EndReason.SUSPEND
                accept(
                    prev,
                    PhoneSessionState.Suspended,
                    listOf(
                        PhoneAction.SendBye(ByeReason.SUSPEND),
                        PhoneAction.StopSensorsAndSender,
                        PhoneAction.ReleaseLocks,
                    ),
                )
            }
            PhoneSessionEvent.IdleTimeout -> {
                lastEndReason = EndReason.IDLE
                accept(
                    prev,
                    PhoneSessionState.Idle,
                    listOf(
                        PhoneAction.SendBye(ByeReason.IDLE),
                        PhoneAction.StopSensorsAndSender,
                        PhoneAction.ReleaseLocks,
                        PhoneAction.ShowMessage(SessionMessage.PAUSED_IDLE),
                    ),
                )
            }
            PhoneSessionEvent.UserDisconnect -> endToHome(prev, EndReason.USER, sendBye = ByeReason.USER)
            else -> reject(prev)
        }

    private fun handleReconnecting(prev: PhoneSessionState, event: PhoneSessionEvent): PhoneSessionTransition =
        when (event) {
            PhoneSessionEvent.HandshakeOk -> enterActive(prev)
            is PhoneSessionEvent.HandshakeFail -> {
                if (isNetworkRetryOnly) {
                    finishReconnectToHome(prev, EndReason.NETWORK_CHANGE, SessionMessage.NETWORK_RETRY_FAILED)
                } else if (event.reason.isFatalOnReconnect) {
                    reconnectAttempt = 0
                    lastEndReason = EndReason.HANDSHAKE_FAILED
                    accept(
                        prev,
                        PhoneSessionState.Failed(event.reason),
                        listOf(
                            PhoneAction.CloseConnection,
                            PhoneAction.ReleaseLocks,
                            PhoneAction.ShowMessage(SessionMessage.HANDSHAKE_FAILED),
                        ),
                    )
                } else {
                    reconnectAttempt += 1
                    accept(
                        prev,
                        PhoneSessionState.Reconnecting,
                        listOf(
                            PhoneAction.StartReconnect(
                                attempt = reconnectAttempt,
                                delayMs = options.backoffDelayMs(reconnectAttempt),
                            ),
                        ),
                    )
                }
            }
            PhoneSessionEvent.GiveUp -> {
                val endReason = if (isNetworkRetryOnly) EndReason.NETWORK_CHANGE else EndReason.LINK_LOSS
                val message = if (isNetworkRetryOnly) {
                    SessionMessage.NETWORK_RETRY_FAILED
                } else {
                    SessionMessage.RECONNECT_TIMED_OUT
                }
                finishReconnectToHome(prev, endReason, message)
            }
            PhoneSessionEvent.NetworkChanged -> {
                if (isNetworkRetryOnly) {
                    finishReconnectToHome(prev, EndReason.NETWORK_CHANGE, SessionMessage.NETWORK_RETRY_FAILED)
                } else {
                    startNetworkRetry(prev, stopSensors = false)
                }
            }
            PhoneSessionEvent.ScreenOff,
            PhoneSessionEvent.AppBackground -> {
                reconnectAttempt = 0
                isNetworkRetryOnly = false
                lastEndReason = EndReason.SUSPEND
                accept(
                    prev,
                    PhoneSessionState.Suspended,
                    listOf(PhoneAction.CloseConnection, PhoneAction.ReleaseLocks),
                )
            }
            PhoneSessionEvent.UserDisconnect -> endToHome(prev, EndReason.USER, sendBye = null)
            else -> reject(prev)
        }

    private fun handleSuspended(prev: PhoneSessionState, event: PhoneSessionEvent): PhoneSessionTransition =
        when (event) {
            PhoneSessionEvent.AppForeground -> attemptFastReconnect(prev)
            PhoneSessionEvent.UserDisconnect -> endToHome(prev, EndReason.USER, sendBye = null)
            else -> reject(prev)
        }

    private fun handleIdle(prev: PhoneSessionState, event: PhoneSessionEvent): PhoneSessionTransition =
        when (event) {
            PhoneSessionEvent.FirstTouchAfterIdle -> attemptFastReconnect(prev)
            PhoneSessionEvent.UserDisconnect -> endToHome(prev, EndReason.USER, sendBye = null)
            else -> reject(prev)
        }

    private fun handleFailed(prev: PhoneSessionState, event: PhoneSessionEvent): PhoneSessionTransition =
        when (event) {
            PhoneSessionEvent.UserConnect -> startDiscovery(prev)
            PhoneSessionEvent.UserDisconnect -> endToHome(prev, EndReason.USER, sendBye = null)
            else -> reject(prev)
        }

    private fun startDiscovery(prev: PhoneSessionState): PhoneSessionTransition {
        reconnectAttempt = 0
        isNetworkRetryOnly = false
        isFastPathConnect = false
        return accept(prev, PhoneSessionState.Discovering, listOf(PhoneAction.StartDiscovery))
    }

    private fun enterActive(prev: PhoneSessionState): PhoneSessionTransition {
        reconnectAttempt = 0
        isNetworkRetryOnly = false
        isFastPathConnect = false
        return accept(prev, PhoneSessionState.Active, listOf(PhoneAction.StartSensorsAndSender))
    }

    private fun startNetworkRetry(prev: PhoneSessionState, stopSensors: Boolean): PhoneSessionTransition {
        lastEndReason = EndReason.NETWORK_CHANGE
        isNetworkRetryOnly = true
        reconnectAttempt = 1
        val actions = buildList {
            add(PhoneAction.CloseConnection)
            if (stopSensors) add(PhoneAction.StopSensorsAndSender)
            add(PhoneAction.ShowMessage(SessionMessage.NETWORK_CHANGED))
            add(PhoneAction.StartReconnect(attempt = 1, delayMs = options.backoffDelayMs(1)))
        }
        return accept(prev, PhoneSessionState.Reconnecting, actions)
    }

    private fun attemptFastReconnect(prev: PhoneSessionState): PhoneSessionTransition {
        if (!canAutoReconnect) {
            isFastPathConnect = false
            return accept(prev, PhoneSessionState.Home, listOf(PhoneAction.CloseConnection))
        }
        isFastPathConnect = true
        return accept(
            prev,
            PhoneSessionState.Connecting,
            listOf(PhoneAction.StartReconnect(attempt = 0, delayMs = 0L, fastPath = true)),
        )
    }

    private fun finishReconnectToHome(
        prev: PhoneSessionState,
        endReason: EndReason,
        message: SessionMessage,
    ): PhoneSessionTransition {
        reconnectAttempt = 0
        isNetworkRetryOnly = false
        isFastPathConnect = false
        lastEndReason = endReason
        return accept(
            prev,
            PhoneSessionState.Home,
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.ReleaseLocks,
                PhoneAction.ShowMessage(message),
            ),
        )
    }

    private fun endToHome(
        prev: PhoneSessionState,
        endReason: EndReason,
        sendBye: ByeReason?,
    ): PhoneSessionTransition {
        reconnectAttempt = 0
        isNetworkRetryOnly = false
        isFastPathConnect = false
        lastEndReason = endReason
        val actions = buildList {
            if (sendBye != null) {
                add(PhoneAction.SendBye(sendBye))
                add(PhoneAction.StopSensorsAndSender)
            }
            add(PhoneAction.ReleaseLocks)
            add(PhoneAction.CloseConnection)
        }
        return accept(prev, PhoneSessionState.Home, actions)
    }

    private fun accept(
        prev: PhoneSessionState,
        next: PhoneSessionState,
        actions: List<PhoneAction>,
    ): PhoneSessionTransition {
        state = next
        return PhoneSessionTransition(
            previousState = prev,
            newState = next,
            lastEndReason = lastEndReason,
            accepted = true,
            actions = actions,
        )
    }

    private fun reject(prev: PhoneSessionState): PhoneSessionTransition {
        illegalEventCount += 1L
        return PhoneSessionTransition(
            previousState = prev,
            newState = state,
            lastEndReason = lastEndReason,
            accepted = false,
            actions = emptyList(),
        )
    }

    private fun syncTimers(prev: PhoneSessionState, next: PhoneSessionState) {
        if (clock == null) return
        val wasConnected = prev == PhoneSessionState.Active || prev == PhoneSessionState.Weak
        val isConnected = next == PhoneSessionState.Active || next == PhoneSessionState.Weak
        if (isConnected && !wasConnected) {
            scheduleAckTimer()
            scheduleIdleTimer()
        } else if (!isConnected && wasConnected) {
            cancelAckTimer()
            cancelIdleTimer()
        }

        if (next == PhoneSessionState.Reconnecting && prev != PhoneSessionState.Reconnecting) {
            scheduleGiveUpTimer()
        } else if (next != PhoneSessionState.Reconnecting && prev == PhoneSessionState.Reconnecting) {
            cancelGiveUpTimer()
        }
    }

    private fun scheduleAckTimer() {
        val c = clock ?: return
        ackTask?.cancel()
        ackTask = c.schedule(options.ackTimeoutMs * MS_TO_NS) {
            apply(PhoneSessionEvent.AckTimeout)
        }
    }

    private fun scheduleIdleTimer() {
        val c = clock ?: return
        idleTask?.cancel()
        idleTask = c.schedule(options.idleTimeoutMs * MS_TO_NS) {
            apply(PhoneSessionEvent.IdleTimeout)
        }
    }

    private fun scheduleGiveUpTimer() {
        val c = clock ?: return
        giveUpTask?.cancel()
        giveUpTask = c.schedule(options.giveUpTimeoutMs * MS_TO_NS) {
            apply(PhoneSessionEvent.GiveUp)
        }
    }

    private fun cancelAckTimer() {
        ackTask?.cancel()
        ackTask = null
    }

    private fun cancelIdleTimer() {
        idleTask?.cancel()
        idleTask = null
    }

    private fun cancelGiveUpTimer() {
        giveUpTask?.cancel()
        giveUpTask = null
    }

    private companion object {
        const val MS_TO_NS: Long = 1_000_000L
    }
}
