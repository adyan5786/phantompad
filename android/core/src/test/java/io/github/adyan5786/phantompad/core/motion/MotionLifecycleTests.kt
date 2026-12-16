package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.session.FailReason
import io.github.adyan5786.phantompad.core.session.PhoneSession
import io.github.adyan5786.phantompad.core.session.PhoneSessionEvent
import io.github.adyan5786.phantompad.core.session.PhoneSessionOptions
import io.github.adyan5786.phantompad.core.session.PhoneSessionState
import io.github.adyan5786.phantompad.core.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionLifecycleTests {

    private class RecordingListener : MotionSampleListener {
        val gyroTimestamps = mutableListOf<Long>()
        val rotTimestamps = mutableListOf<Long>()
        val gravityTimestamps = mutableListOf<Long>()
        var lastGyro: FloatArray? = null
        var lastRot: FloatArray? = null
        var lastGravity: FloatArray? = null

        override fun onGyro(rxRadPerSec: Float, ryRadPerSec: Float, rzRadPerSec: Float, timestampNs: Long) {
            gyroTimestamps.add(timestampNs)
            lastGyro = floatArrayOf(rxRadPerSec, ryRadPerSec, rzRadPerSec)
        }

        override fun onGameRotationVector(qx: Float, qy: Float, qz: Float, qw: Float, timestampNs: Long) {
            rotTimestamps.add(timestampNs)
            lastRot = floatArrayOf(qx, qy, qz, qw)
        }

        override fun onGravity(gx: Float, gy: Float, gz: Float, timestampNs: Long) {
            gravityTimestamps.add(timestampNs)
            lastGravity = floatArrayOf(gx, gy, gz)
        }
    }

    @Test
    fun motionConfigNeedsMotionMatchesSchema() {
        assertFalse(MotionConfig.OFF.needsMotion())
        assertFalse(MotionConfig(gyroMode = GyroMode.OFF, tiltEnabled = false).needsMotion())
        assertTrue(MotionConfig(gyroMode = GyroMode.TOGGLE, tiltEnabled = false).needsMotion())
        assertTrue(MotionConfig(gyroMode = GyroMode.HOLD, tiltEnabled = false).needsMotion())
        assertTrue(MotionConfig(gyroMode = GyroMode.ALWAYS, tiltEnabled = false).needsMotion())
        assertTrue(MotionConfig(gyroMode = GyroMode.OFF, tiltEnabled = true, motionOutput = MotionOutput.STICK).needsMotion())
        assertFalse(MotionConfig(gyroMode = GyroMode.OFF, tiltEnabled = true, motionOutput = MotionOutput.DSU).needsMotion())
        assertTrue(MotionConfig(gyroMode = GyroMode.TOGGLE, tiltEnabled = true, motionOutput = MotionOutput.DSU).needsMotion())
    }

    @Test
    fun motionConfigRejectsInvalidFields() {
        assertThrows(IllegalArgumentException::class.java) {
            MotionConfig(sensitivityX = -0.1f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MotionConfig(sensitivityY = Float.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MotionConfig(smoothing = 1.1f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MotionConfig(tiltRangeDegrees = 0f)
        }
    }

    @Test
    fun registersOnlyWhileActiveOrWeakAndLayoutNeedsMotion() {
        val fake = FakeMotionSource()
        val listener = RecordingListener()
        val controller = MotionLifecycleController(
            source = fake,
            listener = listener,
            initialConfig = MotionConfig(gyroMode = GyroMode.ALWAYS),
        )

        val nonActiveStates = listOf(
            PhoneSessionState.Home,
            PhoneSessionState.Discovering,
            PhoneSessionState.Connecting,
            PhoneSessionState.Suspended,
            PhoneSessionState.Idle,
            PhoneSessionState.Reconnecting,
            PhoneSessionState.Failed(FailReason.TRANSPORT_ERROR),
        )
        for (state in nonActiveStates) {
            controller.onSessionStateChanged(state)
            assertFalse("Should not register in $state", fake.isRegistered)
        }
        assertEquals(0, fake.registerCalls)

        controller.onSessionStateChanged(PhoneSessionState.Active)
        assertTrue(fake.isRegistered)
        assertEquals(1, fake.registerCalls)

        controller.onSessionStateChanged(PhoneSessionState.Weak)
        assertTrue(fake.isRegistered)
        assertEquals(1, fake.registerCalls)

        controller.onSessionStateChanged(PhoneSessionState.Suspended)
        assertFalse(fake.isRegistered)
        assertEquals(1, fake.unregisterCalls)

        controller.onSessionStateChanged(PhoneSessionState.Active)
        assertTrue(fake.isRegistered)
        assertEquals(2, fake.registerCalls)

        controller.onSessionStateChanged(PhoneSessionState.Idle)
        assertFalse(fake.isRegistered)
        assertEquals(2, fake.unregisterCalls)

        controller.onSessionStateChanged(PhoneSessionState.Active)
        assertTrue(fake.isRegistered)
        assertEquals(3, fake.registerCalls)

        controller.onSessionStateChanged(PhoneSessionState.Reconnecting)
        assertFalse(fake.isRegistered)
        assertEquals(3, fake.unregisterCalls)
    }

    @Test
    fun layoutChangeTogglesRegistrationWhileActive() {
        val fake = FakeMotionSource()
        val listener = RecordingListener()
        val controller = MotionLifecycleController(
            source = fake,
            listener = listener,
            initialConfig = MotionConfig.OFF,
        )

        controller.onSessionStateChanged(PhoneSessionState.Active)
        assertFalse(fake.isRegistered)
        assertEquals(0, fake.registerCalls)

        controller.setMotionConfig(MotionConfig(gyroMode = GyroMode.OFF, tiltEnabled = true))
        assertTrue(fake.isRegistered)
        assertEquals(1, fake.registerCalls)

        controller.setMotionConfig(MotionConfig.OFF)
        assertFalse(fake.isRegistered)
        assertEquals(1, fake.unregisterCalls)

        controller.setMotionConfig(MotionConfig(gyroMode = GyroMode.HOLD))
        assertTrue(fake.isRegistered)
        assertEquals(2, fake.registerCalls)

        controller.close()
        assertFalse(fake.isRegistered)
        assertEquals(2, fake.unregisterCalls)

        controller.onSessionStateChanged(PhoneSessionState.Active)
        assertFalse(fake.isRegistered)
    }

    @Test
    fun deliversTimestampedSamplesOnlyWhileRegistered() {
        val fake = FakeMotionSource()
        val listener = RecordingListener()
        val controller = MotionLifecycleController(
            source = fake,
            listener = listener,
            initialConfig = MotionConfig(gyroMode = GyroMode.ALWAYS),
        )

        fake.emitGyro(1f, 2f, 3f, 100L)
        assertTrue(listener.gyroTimestamps.isEmpty())

        controller.onSessionStateChanged(PhoneSessionState.Active)
        fake.emitGyro(0.5f, -0.25f, 1.0f, 1_000_000L)
        fake.emitGameRotationVector(0.1f, 0.2f, 0.3f, 0.9f, 2_000_000L)
        fake.emitGravity(0f, 9.81f, 0f, 3_000_000L)

        assertEquals(listOf(1_000_000L), listener.gyroTimestamps)
        assertEquals(listOf(2_000_000L), listener.rotTimestamps)
        assertEquals(listOf(3_000_000L), listener.gravityTimestamps)
        assertEquals(0.5f, listener.lastGyro!![0], 0.0001f)
        assertEquals(0.9f, listener.lastRot!![3], 0.0001f)
        assertEquals(9.81f, listener.lastGravity!![1], 0.0001f)

        controller.onSessionStateChanged(PhoneSessionState.Idle)
        fake.emitGyro(9f, 9f, 9f, 4_000_000L)
        assertEquals(listOf(1_000_000L), listener.gyroTimestamps)
    }

    @Test
    fun phoneSessionLifecycleDrivesRegisterAndUnregisterAcrossSuspendIdleAndLinkLoss() {
        val clock = FakeClock()
        val fake = FakeMotionSource()
        val listener = RecordingListener()
        val controller = MotionLifecycleController(
            source = fake,
            listener = listener,
            initialConfig = MotionConfig(
                gyroMode = GyroMode.TOGGLE,
                yawSpace = YawSpace.GRAVITY,
                tiltEnabled = true,
                tiltRangeDegrees = 35f,
                tiltAxis = TiltAxis.PITCH,
            ),
        )

        val options = PhoneSessionOptions(
            ackTimeoutMs = 1_500L,
            idleTimeoutMs = 5_000L,
            giveUpTimeoutMs = 20_000L,
        )
        val session = PhoneSession(options, clock) { transition ->
            controller.onSessionStateChanged(transition.newState)
        }

        assertFalse(fake.isRegistered)
        session.apply(PhoneSessionEvent.UserConnect)
        assertFalse(fake.isRegistered)
        session.apply(PhoneSessionEvent.HostFound)
        assertFalse(fake.isRegistered)
        session.apply(PhoneSessionEvent.HandshakeOk)
        assertTrue(fake.isRegistered)

        // Link loss -> Reconnecting unregisters
        clock.advanceMs(1_500L)
        assertEquals(PhoneSessionState.Reconnecting, session.state)
        assertFalse(fake.isRegistered)

        // Reconnect succeeds -> Active re-registers
        session.apply(PhoneSessionEvent.HandshakeOk)
        assertEquals(PhoneSessionState.Active, session.state)
        assertTrue(fake.isRegistered)

        // Screen off -> Suspended unregisters
        session.apply(PhoneSessionEvent.ScreenOff)
        assertEquals(PhoneSessionState.Suspended, session.state)
        assertFalse(fake.isRegistered)

        // Foreground -> Active re-registers
        session.apply(PhoneSessionEvent.AppForeground)
        session.apply(PhoneSessionEvent.HandshakeOk)
        assertEquals(PhoneSessionState.Active, session.state)
        assertTrue(fake.isRegistered)

        // Idle timeout -> Idle unregisters (keep ACKs alive while idle timer counts down)
        repeat(5) {
            clock.advanceMs(1_000L)
            if (session.state == PhoneSessionState.Active) {
                session.onAckReceived()
            }
        }
        assertEquals(PhoneSessionState.Idle, session.state)
        assertFalse(fake.isRegistered)

        // Touch after idle -> Active re-registers
        session.apply(PhoneSessionEvent.FirstTouchAfterIdle)
        session.apply(PhoneSessionEvent.HandshakeOk)
        assertEquals(PhoneSessionState.Active, session.state)
        assertTrue(fake.isRegistered)

        // User disconnect -> Home unregisters
        session.apply(PhoneSessionEvent.UserDisconnect)
        assertEquals(PhoneSessionState.Home, session.state)
        assertFalse(fake.isRegistered)
        assertEquals(4, fake.registerCalls)
        assertEquals(4, fake.unregisterCalls)
    }

    @Test
    fun accelerometerRegisteredOnlyWhenMotionOutputIsDsu() {
        val fake = FakeMotionSource()
        var accelCount = 0
        val listener = object : MotionSampleListener {
            override fun onAccel(axMps2: Float, ayMps2: Float, azMps2: Float, timestampNs: Long) {
                accelCount++
            }
        }
        val controller = MotionLifecycleController(
            source = fake,
            listener = listener,
            initialConfig = MotionConfig(gyroMode = GyroMode.ALWAYS, motionOutput = MotionOutput.STICK),
        )

        controller.onSessionStateChanged(PhoneSessionState.Active)
        assertTrue(fake.isRegistered)
        assertFalse(fake.accelerometerRegistered)
        fake.emitAccel(0f, 0f, 9.80665f, 1_000L)
        assertEquals(0, accelCount)

        // Switching to DSU while active registers accelerometer.
        controller.setMotionConfig(MotionConfig(gyroMode = GyroMode.ALWAYS, motionOutput = MotionOutput.DSU))
        assertTrue(fake.isRegistered)
        assertTrue(fake.accelerometerRegistered)
        fake.emitAccel(0f, 0f, 9.80665f, 2_000L)
        assertEquals(1, accelCount)

        // Switching back to STICK while active unregisters accelerometer.
        controller.setMotionConfig(MotionConfig(gyroMode = GyroMode.ALWAYS, motionOutput = MotionOutput.STICK))
        assertTrue(fake.isRegistered)
        assertFalse(fake.accelerometerRegistered)
        fake.emitAccel(0f, 0f, 9.80665f, 3_000L)
        assertEquals(1, accelCount)

        // Tilt-only in DSU mode does not need motion (tilt is bypassed in DSU).
        controller.setMotionConfig(MotionConfig(gyroMode = GyroMode.OFF, tiltEnabled = true, motionOutput = MotionOutput.DSU))
        assertFalse(fake.isRegistered)
        assertFalse(fake.accelerometerRegistered)
    }
}
