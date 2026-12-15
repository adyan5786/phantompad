package io.github.adyan5786.phantompad.core.pad

import io.github.adyan5786.phantompad.core.protocol.RumblePayload
import io.github.adyan5786.phantompad.core.session.FailReason
import io.github.adyan5786.phantompad.core.session.PhoneSessionState
import io.github.adyan5786.phantompad.core.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RumbleControllerTests {

    @Test
    fun motorToAmplitude_mapsZeroWeightedAndMax() {
        assertEquals(0, RumbleMapper.motorToAmplitude(0, 0))
        assertEquals(255, RumbleMapper.motorToAmplitude(65535, 65535))
        // 0.7 * 65535 = 45874.5 -> ~179
        assertEquals(179, RumbleMapper.motorToAmplitude(65535, 0))
        // 0.3 * 65535 -> ~77
        assertEquals(77, RumbleMapper.motorToAmplitude(0, 65535))
        // Small non-zero motor still produces at least amplitude 1
        assertEquals(1, RumbleMapper.motorToAmplitude(1, 0))
    }

    @Test
    fun pressStrengthToAmplitude_mapsOffTo100Percent() {
        assertEquals(0, RumbleMapper.pressStrengthToAmplitude(0))
        assertEquals(0, RumbleMapper.pressStrengthToAmplitude(-10))
        assertEquals(3, RumbleMapper.pressStrengthToAmplitude(1))
        assertEquals(128, RumbleMapper.pressStrengthToAmplitude(50))
        assertEquals(255, RumbleMapper.pressStrengthToAmplitude(100))
        assertEquals(255, RumbleMapper.pressStrengthToAmplitude(150))
    }

    @Test
    fun scaleAmplitude_zeroGivesNone_hundredGivesMax_andRisesSteadily() {
        assertEquals(0, RumbleMapper.scaleAmplitude(255, 0))
        assertEquals(0, RumbleMapper.scaleAmplitude(255, -5))
        assertEquals(0, RumbleMapper.scaleAmplitude(0, 70))
        assertEquals(255, RumbleMapper.scaleAmplitude(255, 100))
        assertEquals(179, RumbleMapper.scaleAmplitude(179, 100))

        var previous = 0
        for (pct in 10..100 step 10) {
            val scaled = RumbleMapper.scaleAmplitude(255, pct)
            assertTrue("Expected $scaled > $previous at $pct%", scaled > previous)
            previous = scaled
        }
        assertEquals(255, previous)
    }

    @Test
    fun controller_respectsRumbleStrengthProvider() {
        val clock = FakeClock()
        val sink = RecordingRumbleSink()
        var strength = 0
        val controller = RumbleController(clock, sink) { strength }

        controller.onRumble(RumblePayload(leftMotor = 65535, rightMotor = 65535, durationMs = 200))
        assertTrue(sink.vibrations.isEmpty())
        assertFalse(controller.isActive)

        strength = 70
        controller.onRumble(RumblePayload(leftMotor = 65535, rightMotor = 65535, durationMs = 200))
        assertEquals(listOf(179 to 200), sink.vibrations)
        assertTrue(controller.isActive)

        strength = 0
        controller.onRumble(RumblePayload(leftMotor = 65535, rightMotor = 65535, durationMs = 200))
        assertFalse(controller.isActive)
        assertEquals(1, sink.cancels)
    }

    @Test
    fun durationClamped_andExpiresOnClock() {
        val clock = FakeClock()
        val sink = RecordingRumbleSink()
        val controller = RumbleController(clock, sink)

        controller.onRumble(RumblePayload(leftMotor = 65535, rightMotor = 65535, durationMs = 2000))
        assertEquals(listOf(255 to 500), sink.vibrations)
        assertTrue(controller.isActive)

        clock.advanceMs(499)
        assertTrue(controller.isActive)
        assertEquals(0, sink.cancels)

        clock.advanceMs(1)
        assertFalse(controller.isActive)
        assertEquals(1, sink.cancels)
        assertEquals(0, clock.pendingCount)
    }

    @Test
    fun stopsOnZeroRumbleAndSessionEndAndSuspendAndLinkLoss() {
        val clock = FakeClock()
        val sink = RecordingRumbleSink()
        val controller = RumbleController(clock, sink)

        // Zero payload stops active rumble.
        controller.onRumble(RumblePayload(32768, 0, 150))
        assertTrue(controller.isActive)
        controller.onRumble(RumblePayload(0, 0, 0))
        assertFalse(controller.isActive)
        assertEquals(1, sink.cancels)
        assertEquals(0, clock.pendingCount)

        // Link loss (Reconnecting) stops active rumble.
        controller.onRumble(RumblePayload(32768, 32768, 150))
        assertTrue(controller.isActive)
        controller.onSessionStateChanged(PhoneSessionState.Reconnecting)
        assertFalse(controller.isActive)
        assertEquals(2, sink.cancels)
        assertEquals(0, clock.pendingCount)

        // Weak stays active, Suspend stops it.
        controller.onSessionStateChanged(PhoneSessionState.Weak)
        controller.onRumble(RumblePayload(32768, 32768, 150))
        assertTrue(controller.isActive)
        controller.onSessionStateChanged(PhoneSessionState.Suspended)
        assertFalse(controller.isActive)
        assertEquals(3, sink.cancels)

        // Session end (Home / Failed) stops it.
        controller.onRumble(RumblePayload(32768, 32768, 150))
        controller.onSessionStateChanged(PhoneSessionState.Failed(FailReason.TRANSPORT_ERROR))
        assertFalse(controller.isActive)
        assertEquals(4, sink.cancels)

        controller.onRumble(RumblePayload(32768, 32768, 150))
        controller.onSessionStateChanged(PhoneSessionState.Home)
        assertFalse(controller.isActive)
        assertEquals(5, sink.cancels)
    }

    private class RecordingRumbleSink : RumbleSink {
        val vibrations = mutableListOf<Pair<Int, Int>>()
        var cancels = 0

        override fun vibrate(amplitude: Int, durationMs: Int) {
            vibrations.add(amplitude to durationMs)
        }

        override fun cancel() {
            cancels++
        }
    }
}
