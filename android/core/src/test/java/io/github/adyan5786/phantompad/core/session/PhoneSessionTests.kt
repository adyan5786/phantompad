package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.protocol.ByeReason
import io.github.adyan5786.phantompad.core.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSessionTests {
    private data class MatrixRow(
        val label: String,
        val setup: () -> PhoneSession,
        val expectedInitialState: PhoneSessionState,
        val event: PhoneSessionEvent,
        val expectedState: PhoneSessionState,
        val expectedEndReason: EndReason?,
        val expectedAccepted: Boolean,
        val expectedActions: List<PhoneAction>,
    )

    private fun buildMatrixRows(): List<MatrixRow> {
        val rows = ArrayList<MatrixRow>()

        fun add(
            label: String,
            setup: () -> PhoneSession,
            initialState: PhoneSessionState,
            event: PhoneSessionEvent,
            newState: PhoneSessionState,
            endReason: EndReason?,
            accepted: Boolean,
            actions: List<PhoneAction>,
        ) {
            rows.add(MatrixRow(label, setup, initialState, event, newState, endReason, accepted, actions))
        }

        fun addIllegalForAllExcept(
            stateLabel: String,
            setup: () -> PhoneSession,
            initialState: PhoneSessionState,
            expectedEndReason: EndReason?,
            legalKinds: Set<PhoneSessionEventKind>,
        ) {
            for (evt in allSampleEvents()) {
                if (evt.kind !in legalKinds) {
                    add(
                        "$stateLabel+${evt.kind}",
                        setup,
                        initialState,
                        evt,
                        initialState,
                        expectedEndReason,
                        false,
                        emptyList(),
                    )
                }
            }
        }

        // Home
        add(
            "Home+USER_CONNECT",
            { PhoneSession() },
            PhoneSessionState.Home,
            PhoneSessionEvent.UserConnect,
            PhoneSessionState.Discovering,
            null,
            true,
            listOf(PhoneAction.StartDiscovery),
        )
        addIllegalForAllExcept(
            "Home",
            { PhoneSession() },
            PhoneSessionState.Home,
            null,
            setOf(PhoneSessionEventKind.USER_CONNECT),
        )

        // Discovering
        add(
            "Discovering+HOST_FOUND",
            { sessionInDiscovering() },
            PhoneSessionState.Discovering,
            PhoneSessionEvent.HostFound,
            PhoneSessionState.Connecting,
            null,
            true,
            listOf(PhoneAction.StartHandshake),
        )
        add(
            "Discovering+USER_DISCONNECT",
            { sessionInDiscovering() },
            PhoneSessionState.Discovering,
            PhoneSessionEvent.UserDisconnect,
            PhoneSessionState.Home,
            EndReason.USER,
            true,
            listOf(PhoneAction.ReleaseLocks, PhoneAction.CloseConnection),
        )
        addIllegalForAllExcept(
            "Discovering",
            { sessionInDiscovering() },
            PhoneSessionState.Discovering,
            null,
            setOf(PhoneSessionEventKind.HOST_FOUND, PhoneSessionEventKind.USER_DISCONNECT),
        )

        // Connecting (normal)
        add(
            "Connecting+HANDSHAKE_OK",
            { sessionInConnecting() },
            PhoneSessionState.Connecting,
            PhoneSessionEvent.HandshakeOk,
            PhoneSessionState.Active,
            null,
            true,
            listOf(PhoneAction.StartSensorsAndSender),
        )
        add(
            "Connecting+HANDSHAKE_FAIL",
            { sessionInConnecting() },
            PhoneSessionState.Connecting,
            PhoneSessionEvent.HandshakeFail(FailReason.AUTH_FAILED),
            PhoneSessionState.Failed(FailReason.AUTH_FAILED),
            EndReason.HANDSHAKE_FAILED,
            true,
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.ReleaseLocks,
                PhoneAction.ShowMessage(SessionMessage.HANDSHAKE_FAILED),
            ),
        )
        add(
            "Connecting+USER_DISCONNECT",
            { sessionInConnecting() },
            PhoneSessionState.Connecting,
            PhoneSessionEvent.UserDisconnect,
            PhoneSessionState.Home,
            EndReason.USER,
            true,
            listOf(PhoneAction.ReleaseLocks, PhoneAction.CloseConnection),
        )
        add(
            "Connecting(fastPath)+HANDSHAKE_FAIL",
            { sessionInSuspended().apply { apply(PhoneSessionEvent.AppForeground) } },
            PhoneSessionState.Connecting,
            PhoneSessionEvent.HandshakeFail(FailReason.HANDSHAKE_TIMEOUT),
            PhoneSessionState.Home,
            EndReason.HANDSHAKE_FAILED,
            true,
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.ReleaseLocks,
                PhoneAction.ShowMessage(SessionMessage.FAST_RECONNECT_FAILED),
            ),
        )
        addIllegalForAllExcept(
            "Connecting",
            { sessionInConnecting() },
            PhoneSessionState.Connecting,
            null,
            setOf(
                PhoneSessionEventKind.HANDSHAKE_OK,
                PhoneSessionEventKind.HANDSHAKE_FAIL,
                PhoneSessionEventKind.USER_DISCONNECT,
            ),
        )

        // Active
        add(
            "Active+LOSS_HIGH",
            { sessionInActive() },
            PhoneSessionState.Active,
            PhoneSessionEvent.LossHigh,
            PhoneSessionState.Weak,
            null,
            true,
            listOf(PhoneAction.ShowMessage(SessionMessage.CONNECTION_WEAK)),
        )
        add(
            "Active+ACK_TIMEOUT",
            { sessionInActive() },
            PhoneSessionState.Active,
            PhoneSessionEvent.AckTimeout,
            PhoneSessionState.Reconnecting,
            EndReason.LINK_LOSS,
            true,
            listOf(PhoneAction.StopSensorsAndSender, PhoneAction.StartReconnect(attempt = 1, delayMs = 250L)),
        )
        add(
            "Active+NETWORK_CHANGED",
            { sessionInActive() },
            PhoneSessionState.Active,
            PhoneSessionEvent.NetworkChanged,
            PhoneSessionState.Reconnecting,
            EndReason.NETWORK_CHANGE,
            true,
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.StopSensorsAndSender,
                PhoneAction.ShowMessage(SessionMessage.NETWORK_CHANGED),
                PhoneAction.StartReconnect(attempt = 1, delayMs = 250L),
            ),
        )
        add(
            "Active+SCREEN_OFF",
            { sessionInActive() },
            PhoneSessionState.Active,
            PhoneSessionEvent.ScreenOff,
            PhoneSessionState.Suspended,
            EndReason.SUSPEND,
            true,
            listOf(
                PhoneAction.SendBye(ByeReason.SUSPEND),
                PhoneAction.StopSensorsAndSender,
                PhoneAction.ReleaseLocks,
            ),
        )
        add(
            "Active+APP_BACKGROUND",
            { sessionInActive() },
            PhoneSessionState.Active,
            PhoneSessionEvent.AppBackground,
            PhoneSessionState.Suspended,
            EndReason.SUSPEND,
            true,
            listOf(
                PhoneAction.SendBye(ByeReason.SUSPEND),
                PhoneAction.StopSensorsAndSender,
                PhoneAction.ReleaseLocks,
            ),
        )
        add(
            "Active+IDLE_TIMEOUT",
            { sessionInActive() },
            PhoneSessionState.Active,
            PhoneSessionEvent.IdleTimeout,
            PhoneSessionState.Idle,
            EndReason.IDLE,
            true,
            listOf(
                PhoneAction.SendBye(ByeReason.IDLE),
                PhoneAction.StopSensorsAndSender,
                PhoneAction.ReleaseLocks,
                PhoneAction.ShowMessage(SessionMessage.PAUSED_IDLE),
            ),
        )
        add(
            "Active+USER_DISCONNECT",
            { sessionInActive() },
            PhoneSessionState.Active,
            PhoneSessionEvent.UserDisconnect,
            PhoneSessionState.Home,
            EndReason.USER,
            true,
            listOf(
                PhoneAction.SendBye(ByeReason.USER),
                PhoneAction.StopSensorsAndSender,
                PhoneAction.ReleaseLocks,
                PhoneAction.CloseConnection,
            ),
        )
        addIllegalForAllExcept(
            "Active",
            { sessionInActive() },
            PhoneSessionState.Active,
            null,
            setOf(
                PhoneSessionEventKind.LOSS_HIGH,
                PhoneSessionEventKind.ACK_TIMEOUT,
                PhoneSessionEventKind.NETWORK_CHANGED,
                PhoneSessionEventKind.SCREEN_OFF,
                PhoneSessionEventKind.APP_BACKGROUND,
                PhoneSessionEventKind.IDLE_TIMEOUT,
                PhoneSessionEventKind.USER_DISCONNECT,
            ),
        )

        // Weak
        add(
            "Weak+LOSS_RECOVERED",
            { sessionInWeak() },
            PhoneSessionState.Weak,
            PhoneSessionEvent.LossRecovered,
            PhoneSessionState.Active,
            null,
            true,
            emptyList(),
        )
        add(
            "Weak+ACK_TIMEOUT",
            { sessionInWeak() },
            PhoneSessionState.Weak,
            PhoneSessionEvent.AckTimeout,
            PhoneSessionState.Reconnecting,
            EndReason.LINK_LOSS,
            true,
            listOf(PhoneAction.StopSensorsAndSender, PhoneAction.StartReconnect(attempt = 1, delayMs = 250L)),
        )
        add(
            "Weak+NETWORK_CHANGED",
            { sessionInWeak() },
            PhoneSessionState.Weak,
            PhoneSessionEvent.NetworkChanged,
            PhoneSessionState.Reconnecting,
            EndReason.NETWORK_CHANGE,
            true,
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.StopSensorsAndSender,
                PhoneAction.ShowMessage(SessionMessage.NETWORK_CHANGED),
                PhoneAction.StartReconnect(attempt = 1, delayMs = 250L),
            ),
        )
        add(
            "Weak+SCREEN_OFF",
            { sessionInWeak() },
            PhoneSessionState.Weak,
            PhoneSessionEvent.ScreenOff,
            PhoneSessionState.Suspended,
            EndReason.SUSPEND,
            true,
            listOf(
                PhoneAction.SendBye(ByeReason.SUSPEND),
                PhoneAction.StopSensorsAndSender,
                PhoneAction.ReleaseLocks,
            ),
        )
        add(
            "Weak+APP_BACKGROUND",
            { sessionInWeak() },
            PhoneSessionState.Weak,
            PhoneSessionEvent.AppBackground,
            PhoneSessionState.Suspended,
            EndReason.SUSPEND,
            true,
            listOf(
                PhoneAction.SendBye(ByeReason.SUSPEND),
                PhoneAction.StopSensorsAndSender,
                PhoneAction.ReleaseLocks,
            ),
        )
        add(
            "Weak+IDLE_TIMEOUT",
            { sessionInWeak() },
            PhoneSessionState.Weak,
            PhoneSessionEvent.IdleTimeout,
            PhoneSessionState.Idle,
            EndReason.IDLE,
            true,
            listOf(
                PhoneAction.SendBye(ByeReason.IDLE),
                PhoneAction.StopSensorsAndSender,
                PhoneAction.ReleaseLocks,
                PhoneAction.ShowMessage(SessionMessage.PAUSED_IDLE),
            ),
        )
        add(
            "Weak+USER_DISCONNECT",
            { sessionInWeak() },
            PhoneSessionState.Weak,
            PhoneSessionEvent.UserDisconnect,
            PhoneSessionState.Home,
            EndReason.USER,
            true,
            listOf(
                PhoneAction.SendBye(ByeReason.USER),
                PhoneAction.StopSensorsAndSender,
                PhoneAction.ReleaseLocks,
                PhoneAction.CloseConnection,
            ),
        )
        addIllegalForAllExcept(
            "Weak",
            { sessionInWeak() },
            PhoneSessionState.Weak,
            null,
            setOf(
                PhoneSessionEventKind.LOSS_RECOVERED,
                PhoneSessionEventKind.ACK_TIMEOUT,
                PhoneSessionEventKind.NETWORK_CHANGED,
                PhoneSessionEventKind.SCREEN_OFF,
                PhoneSessionEventKind.APP_BACKGROUND,
                PhoneSessionEventKind.IDLE_TIMEOUT,
                PhoneSessionEventKind.USER_DISCONNECT,
            ),
        )

        // Reconnecting (link loss + network-change 1-retry variants)
        add(
            "Reconnecting+HANDSHAKE_OK",
            { sessionInReconnecting() },
            PhoneSessionState.Reconnecting,
            PhoneSessionEvent.HandshakeOk,
            PhoneSessionState.Active,
            EndReason.LINK_LOSS,
            true,
            listOf(PhoneAction.StartSensorsAndSender),
        )
        add(
            "Reconnecting+HANDSHAKE_FAIL(transient)",
            { sessionInReconnecting() },
            PhoneSessionState.Reconnecting,
            PhoneSessionEvent.HandshakeFail(FailReason.HANDSHAKE_TIMEOUT),
            PhoneSessionState.Reconnecting,
            EndReason.LINK_LOSS,
            true,
            listOf(PhoneAction.StartReconnect(attempt = 2, delayMs = 500L)),
        )
        add(
            "Reconnecting+HANDSHAKE_FAIL(fatal)",
            { sessionInReconnecting() },
            PhoneSessionState.Reconnecting,
            PhoneSessionEvent.HandshakeFail(FailReason.AUTH_FAILED),
            PhoneSessionState.Failed(FailReason.AUTH_FAILED),
            EndReason.HANDSHAKE_FAILED,
            true,
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.ReleaseLocks,
                PhoneAction.ShowMessage(SessionMessage.HANDSHAKE_FAILED),
            ),
        )
        add(
            "Reconnecting+GIVE_UP",
            { sessionInReconnecting() },
            PhoneSessionState.Reconnecting,
            PhoneSessionEvent.GiveUp,
            PhoneSessionState.Home,
            EndReason.LINK_LOSS,
            true,
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.ReleaseLocks,
                PhoneAction.ShowMessage(SessionMessage.RECONNECT_TIMED_OUT),
            ),
        )
        add(
            "Reconnecting+NETWORK_CHANGED",
            { sessionInReconnecting() },
            PhoneSessionState.Reconnecting,
            PhoneSessionEvent.NetworkChanged,
            PhoneSessionState.Reconnecting,
            EndReason.NETWORK_CHANGE,
            true,
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.ShowMessage(SessionMessage.NETWORK_CHANGED),
                PhoneAction.StartReconnect(attempt = 1, delayMs = 250L),
            ),
        )
        add(
            "Reconnecting(netRetry)+HANDSHAKE_FAIL",
            { sessionInNetworkRetry() },
            PhoneSessionState.Reconnecting,
            PhoneSessionEvent.HandshakeFail(FailReason.TRANSPORT_ERROR),
            PhoneSessionState.Home,
            EndReason.NETWORK_CHANGE,
            true,
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.ReleaseLocks,
                PhoneAction.ShowMessage(SessionMessage.NETWORK_RETRY_FAILED),
            ),
        )
        add(
            "Reconnecting(netRetry)+GIVE_UP",
            { sessionInNetworkRetry() },
            PhoneSessionState.Reconnecting,
            PhoneSessionEvent.GiveUp,
            PhoneSessionState.Home,
            EndReason.NETWORK_CHANGE,
            true,
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.ReleaseLocks,
                PhoneAction.ShowMessage(SessionMessage.NETWORK_RETRY_FAILED),
            ),
        )
        add(
            "Reconnecting(netRetry)+NETWORK_CHANGED",
            { sessionInNetworkRetry() },
            PhoneSessionState.Reconnecting,
            PhoneSessionEvent.NetworkChanged,
            PhoneSessionState.Home,
            EndReason.NETWORK_CHANGE,
            true,
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.ReleaseLocks,
                PhoneAction.ShowMessage(SessionMessage.NETWORK_RETRY_FAILED),
            ),
        )
        add(
            "Reconnecting+SCREEN_OFF",
            { sessionInReconnecting() },
            PhoneSessionState.Reconnecting,
            PhoneSessionEvent.ScreenOff,
            PhoneSessionState.Suspended,
            EndReason.SUSPEND,
            true,
            listOf(PhoneAction.CloseConnection, PhoneAction.ReleaseLocks),
        )
        add(
            "Reconnecting+APP_BACKGROUND",
            { sessionInReconnecting() },
            PhoneSessionState.Reconnecting,
            PhoneSessionEvent.AppBackground,
            PhoneSessionState.Suspended,
            EndReason.SUSPEND,
            true,
            listOf(PhoneAction.CloseConnection, PhoneAction.ReleaseLocks),
        )
        add(
            "Reconnecting+USER_DISCONNECT",
            { sessionInReconnecting() },
            PhoneSessionState.Reconnecting,
            PhoneSessionEvent.UserDisconnect,
            PhoneSessionState.Home,
            EndReason.USER,
            true,
            listOf(PhoneAction.ReleaseLocks, PhoneAction.CloseConnection),
        )
        addIllegalForAllExcept(
            "Reconnecting",
            { sessionInReconnecting() },
            PhoneSessionState.Reconnecting,
            EndReason.LINK_LOSS,
            setOf(
                PhoneSessionEventKind.HANDSHAKE_OK,
                PhoneSessionEventKind.HANDSHAKE_FAIL,
                PhoneSessionEventKind.GIVE_UP,
                PhoneSessionEventKind.NETWORK_CHANGED,
                PhoneSessionEventKind.SCREEN_OFF,
                PhoneSessionEventKind.APP_BACKGROUND,
                PhoneSessionEventKind.USER_DISCONNECT,
            ),
        )

        // Suspended
        add(
            "Suspended+APP_FOREGROUND",
            { sessionInSuspended() },
            PhoneSessionState.Suspended,
            PhoneSessionEvent.AppForeground,
            PhoneSessionState.Connecting,
            EndReason.SUSPEND,
            true,
            listOf(PhoneAction.StartReconnect(attempt = 0, delayMs = 0L, fastPath = true)),
        )
        add(
            "Suspended+USER_DISCONNECT",
            { sessionInSuspended() },
            PhoneSessionState.Suspended,
            PhoneSessionEvent.UserDisconnect,
            PhoneSessionState.Home,
            EndReason.USER,
            true,
            listOf(PhoneAction.ReleaseLocks, PhoneAction.CloseConnection),
        )
        addIllegalForAllExcept(
            "Suspended",
            { sessionInSuspended() },
            PhoneSessionState.Suspended,
            EndReason.SUSPEND,
            setOf(PhoneSessionEventKind.APP_FOREGROUND, PhoneSessionEventKind.USER_DISCONNECT),
        )

        // Idle
        add(
            "Idle+FIRST_TOUCH_AFTER_IDLE",
            { sessionInIdle() },
            PhoneSessionState.Idle,
            PhoneSessionEvent.FirstTouchAfterIdle,
            PhoneSessionState.Connecting,
            EndReason.IDLE,
            true,
            listOf(PhoneAction.StartReconnect(attempt = 0, delayMs = 0L, fastPath = true)),
        )
        add(
            "Idle+USER_DISCONNECT",
            { sessionInIdle() },
            PhoneSessionState.Idle,
            PhoneSessionEvent.UserDisconnect,
            PhoneSessionState.Home,
            EndReason.USER,
            true,
            listOf(PhoneAction.ReleaseLocks, PhoneAction.CloseConnection),
        )
        addIllegalForAllExcept(
            "Idle",
            { sessionInIdle() },
            PhoneSessionState.Idle,
            EndReason.IDLE,
            setOf(PhoneSessionEventKind.FIRST_TOUCH_AFTER_IDLE, PhoneSessionEventKind.USER_DISCONNECT),
        )

        // Failed
        add(
            "Failed+USER_CONNECT",
            { sessionInFailed() },
            PhoneSessionState.Failed(FailReason.AUTH_FAILED),
            PhoneSessionEvent.UserConnect,
            PhoneSessionState.Discovering,
            EndReason.HANDSHAKE_FAILED,
            true,
            listOf(PhoneAction.StartDiscovery),
        )
        add(
            "Failed+USER_DISCONNECT",
            { sessionInFailed() },
            PhoneSessionState.Failed(FailReason.AUTH_FAILED),
            PhoneSessionEvent.UserDisconnect,
            PhoneSessionState.Home,
            EndReason.USER,
            true,
            listOf(PhoneAction.ReleaseLocks, PhoneAction.CloseConnection),
        )
        addIllegalForAllExcept(
            "Failed",
            { sessionInFailed() },
            PhoneSessionState.Failed(FailReason.AUTH_FAILED),
            EndReason.HANDSHAKE_FAILED,
            setOf(PhoneSessionEventKind.USER_CONNECT, PhoneSessionEventKind.USER_DISCONNECT),
        )

        return rows
    }

    @Test
    fun transitionMatrix_coversEveryStateByEventPair() {
        val rows = buildMatrixRows()
        val covered = rows.map { it.expectedInitialState.kind to it.event.kind }.toSet()

        for (stateKind in PhoneSessionStateKind.entries) {
            for (eventKind in PhoneSessionEventKind.entries) {
                assertTrue(
                    "Missing (state, event) pair: ($stateKind, $eventKind)",
                    (stateKind to eventKind) in covered,
                )
            }
        }
        assertEquals(PhoneSessionStateKind.entries.size * PhoneSessionEventKind.entries.size, covered.size)
    }

    @Test
    fun stateByEventMatrix_producesExpectedStateAndActions() {
        for (row in buildMatrixRows()) {
            val session = row.setup()
            assertEquals("Initial state mismatch for ${row.label}", row.expectedInitialState, session.state)

            val transition = session.apply(row.event)

            assertEquals("Previous state mismatch for ${row.label}", row.expectedInitialState, transition.previousState)
            assertEquals("New state mismatch for ${row.label}", row.expectedState, transition.newState)
            assertEquals("End reason mismatch for ${row.label}", row.expectedEndReason, transition.lastEndReason)
            assertEquals("Accepted mismatch for ${row.label}", row.expectedAccepted, transition.accepted)
            assertEquals("Actions mismatch for ${row.label}", row.expectedActions, transition.actions)
            assertEquals("Session state mismatch for ${row.label}", row.expectedState, session.state)
            assertEquals(
                "Illegal count mismatch for ${row.label}",
                if (row.expectedAccepted) 0L else 1L,
                session.illegalEventCount,
            )
        }
    }

    @Test
    fun autoReconnect_allowedOnlyForSuspendIdleAndLinkLoss_neverAfterUserDisconnect() {
        val suspended = sessionInSuspended()
        assertEquals(EndReason.SUSPEND, suspended.lastEndReason)
        assertTrue(suspended.canAutoReconnect)
        assertTrue(suspended.apply(PhoneSessionEvent.AppForeground).accepted)
        assertEquals(PhoneSessionState.Connecting, suspended.state)

        val idle = sessionInIdle()
        assertEquals(EndReason.IDLE, idle.lastEndReason)
        assertTrue(idle.canAutoReconnect)
        assertTrue(idle.apply(PhoneSessionEvent.FirstTouchAfterIdle).accepted)
        assertEquals(PhoneSessionState.Connecting, idle.state)

        val linkLost = sessionInReconnecting()
        assertEquals(EndReason.LINK_LOSS, linkLost.lastEndReason)
        assertTrue(linkLost.canAutoReconnect)

        val disconnected = sessionInActive()
        assertTrue(disconnected.apply(PhoneSessionEvent.UserDisconnect).accepted)
        assertEquals(PhoneSessionState.Home, disconnected.state)
        assertEquals(EndReason.USER, disconnected.lastEndReason)
        assertFalse(disconnected.canAutoReconnect)
        assertFalse(disconnected.apply(PhoneSessionEvent.AppForeground).accepted)
        assertFalse(disconnected.apply(PhoneSessionEvent.FirstTouchAfterIdle).accepted)
        assertEquals(PhoneSessionState.Home, disconnected.state)
        assertEquals(2L, disconnected.illegalEventCount)

        val networkFailed = sessionInNetworkRetry().apply { apply(PhoneSessionEvent.GiveUp) }
        assertEquals(EndReason.NETWORK_CHANGE, networkFailed.lastEndReason)
        assertFalse(networkFailed.canAutoReconnect)

        val handshakeFailed = sessionInFailed()
        assertEquals(EndReason.HANDSHAKE_FAILED, handshakeFailed.lastEndReason)
        assertFalse(handshakeFailed.canAutoReconnect)
    }

    @Test
    fun reconnectBackoff_progressesAndCaps_thenGiveUpReturnsHome() {
        val session = sessionInActive()
        val first = session.apply(PhoneSessionEvent.AckTimeout)
        assertEquals(
            listOf(PhoneAction.StopSensorsAndSender, PhoneAction.StartReconnect(1, 250L)),
            first.actions,
        )

        val expectedDelays = listOf(500L, 1_000L, 2_000L, 4_000L, 4_000L)
        expectedDelays.forEachIndexed { idx, delayMs ->
            val t = session.apply(PhoneSessionEvent.HandshakeFail(FailReason.HANDSHAKE_TIMEOUT))
            assertEquals(PhoneSessionState.Reconnecting, t.newState)
            assertEquals(listOf(PhoneAction.StartReconnect(idx + 2, delayMs)), t.actions)
        }

        val giveUp = session.apply(PhoneSessionEvent.GiveUp)
        assertEquals(PhoneSessionState.Home, giveUp.newState)
        assertEquals(
            listOf(
                PhoneAction.CloseConnection,
                PhoneAction.ReleaseLocks,
                PhoneAction.ShowMessage(SessionMessage.RECONNECT_TIMED_OUT),
            ),
            giveUp.actions,
        )
    }

    @Test
    fun clockTimers_driveAckTimeoutIdleTimeoutAndGiveUp_andIdleTimeoutIsConfigurable() {
        val clock = FakeClock()
        val session = PhoneSession(
            options = PhoneSessionOptions(
                ackTimeoutMs = 1_500L,
                idleTimeoutMs = 10_000L,
                giveUpTimeoutMs = 20_000L,
            ),
            clock = clock,
        )
        assertEquals(300_000L, PhoneSessionOptions().idleTimeoutMs)

        assertTrue(session.apply(PhoneSessionEvent.UserConnect).accepted)
        assertTrue(session.apply(PhoneSessionEvent.HostFound).accepted)
        assertTrue(session.apply(PhoneSessionEvent.HandshakeOk).accepted)
        assertEquals(PhoneSessionState.Active, session.state)

        // Keeping ACKs alive resets the 1.5 s ACK timer while idle timer approaches 10 s.
        repeat(9) {
            clock.advanceMs(1_000L)
            session.onAckReceived()
            assertEquals(PhoneSessionState.Active, session.state)
        }
        clock.advanceMs(1_000L) // Total 10_000 ms without input -> IdleTimeout fires before 1.5 s ACK timeout.
        assertEquals(PhoneSessionState.Idle, session.state)
        assertEquals(EndReason.IDLE, session.lastEndReason)
        assertEquals(0, clock.pendingCount)

        // Touch wakes via fast path; ACK timeout at 1.5 s starts reconnecting; GiveUp at 20 s returns Home.
        assertTrue(session.apply(PhoneSessionEvent.FirstTouchAfterIdle).accepted)
        assertTrue(session.apply(PhoneSessionEvent.HandshakeOk).accepted)
        session.onInputActivity()
        clock.advanceMs(1_500L)
        assertEquals(PhoneSessionState.Reconnecting, session.state)
        clock.advanceMs(19_999L)
        assertEquals(PhoneSessionState.Reconnecting, session.state)
        clock.advanceMs(1L)
        assertEquals(PhoneSessionState.Home, session.state)
        assertEquals(0, clock.pendingCount)
    }

    @Test
    fun illegalEvents_areIgnoredAndCountedWithoutChangingState() {
        val session = PhoneSession()
        assertNull(session.lastEndReason)

        assertFalse(session.apply(PhoneSessionEvent.HandshakeOk).accepted)
        assertFalse(session.apply(PhoneSessionEvent.AckTimeout).accepted)
        assertFalse(session.apply(PhoneSessionEvent.GiveUp).accepted)

        assertEquals(PhoneSessionState.Home, session.state)
        assertEquals(3L, session.illegalEventCount)
        assertNull(session.lastEndReason)
    }

    private fun allSampleEvents(): List<PhoneSessionEvent> = listOf(
        PhoneSessionEvent.UserConnect,
        PhoneSessionEvent.HostFound,
        PhoneSessionEvent.HandshakeOk,
        PhoneSessionEvent.HandshakeFail(FailReason.AUTH_FAILED),
        PhoneSessionEvent.AckTimeout,
        PhoneSessionEvent.LossHigh,
        PhoneSessionEvent.LossRecovered,
        PhoneSessionEvent.NetworkChanged,
        PhoneSessionEvent.ScreenOff,
        PhoneSessionEvent.AppBackground,
        PhoneSessionEvent.AppForeground,
        PhoneSessionEvent.IdleTimeout,
        PhoneSessionEvent.FirstTouchAfterIdle,
        PhoneSessionEvent.UserDisconnect,
        PhoneSessionEvent.GiveUp,
    )

    private fun sessionInDiscovering(): PhoneSession =
        PhoneSession().apply { apply(PhoneSessionEvent.UserConnect) }

    private fun sessionInConnecting(): PhoneSession =
        sessionInDiscovering().apply { apply(PhoneSessionEvent.HostFound) }

    private fun sessionInActive(): PhoneSession =
        sessionInConnecting().apply { apply(PhoneSessionEvent.HandshakeOk) }

    private fun sessionInWeak(): PhoneSession =
        sessionInActive().apply { apply(PhoneSessionEvent.LossHigh) }

    private fun sessionInReconnecting(): PhoneSession =
        sessionInActive().apply { apply(PhoneSessionEvent.AckTimeout) }

    private fun sessionInNetworkRetry(): PhoneSession =
        sessionInActive().apply { apply(PhoneSessionEvent.NetworkChanged) }

    private fun sessionInSuspended(): PhoneSession =
        sessionInActive().apply { apply(PhoneSessionEvent.AppBackground) }

    private fun sessionInIdle(): PhoneSession =
        sessionInActive().apply { apply(PhoneSessionEvent.IdleTimeout) }

    private fun sessionInFailed(): PhoneSession =
        sessionInConnecting().apply { apply(PhoneSessionEvent.HandshakeFail(FailReason.AUTH_FAILED)) }
}
