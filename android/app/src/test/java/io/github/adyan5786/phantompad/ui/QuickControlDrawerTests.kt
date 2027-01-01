package io.github.adyan5786.phantompad.ui

import android.content.pm.ActivityInfo
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.LayoutOrientation
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.session.PhoneSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickControlDrawerTests {

    @Test
    fun openingDrawerCallsResetAllAndReleasesInputs() {
        var resetCount = 0
        val initial = PlayScreenOverlayState(drawerOpen = false, isDimmed = true, lastActivityNs = 10L)

        val opened = initial.openDrawer(nowNs = 50L) { resetCount++ }

        assertEquals(1, resetCount)
        assertTrue(opened.drawerOpen)
        assertFalse(opened.isDimmed)
        assertEquals(50L, opened.lastActivityNs)
    }

    @Test
    fun backPressClosesDrawerBeforeWakeOrHint() {
        val openState = PlayScreenOverlayState(drawerOpen = true, isDimmed = false, lastActivityNs = 10L)
        val (afterDrawer, action1) = openState.onBackPressed(nowNs = 20L)
        assertEquals(PlayBackAction.CloseDrawer, action1)
        assertFalse(afterDrawer.drawerOpen)
        assertEquals(20L, afterDrawer.lastActivityNs)

        val dimmedState = PlayScreenOverlayState(drawerOpen = false, isDimmed = true, lastActivityNs = 20L)
        val (afterWake, action2) = dimmedState.onBackPressed(nowNs = 30L)
        assertEquals(PlayBackAction.WakeDim, action2)
        assertFalse(afterWake.isDimmed)
        assertEquals(30L, afterWake.lastActivityNs)

        val (afterHint, action3) = afterWake.onBackPressed(nowNs = 40L)
        assertEquals(PlayBackAction.ShowHint, action3)
        assertEquals(afterWake, afterHint)
    }

    @Test
    fun portraitDsuGuardMatchesExistingRuleInDrawer() {
        assertFalse(isNativeDsuAllowed(LayoutOrientation.PORTRAIT))
        assertTrue(isNativeDsuAllowed(LayoutOrientation.LANDSCAPE))

        val dsuConfig = MotionConfig.OFF.copy(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.ALWAYS)
        assertEquals(MotionUiMode.OFF, motionUiModeFor(dsuConfig, LayoutOrientation.PORTRAIT))
        assertEquals(MotionUiMode.NATIVE_DSU, motionUiModeFor(dsuConfig, LayoutOrientation.LANDSCAPE))
    }

    @Test
    fun liveLayoutSwitchResetsInputsAndUpdatesOrientation() {
        var resetCount = 0
        var appliedLayoutId: String? = null
        val state = PlayScreenOverlayState(drawerOpen = true, isDimmed = false, lastActivityNs = 100L)

        state.selectLayout(
            layoutId = BuiltinLayouts.MEDIA_MOUSE.id,
            currentLayoutId = BuiltinLayouts.SWITCH.id,
            onResetInputs = { resetCount++ },
            onApplyLayout = { appliedLayoutId = it },
        )

        assertEquals(1, resetCount)
        assertEquals(BuiltinLayouts.MEDIA_MOUSE.id, appliedLayoutId)
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            controllerOrientationFor(MotionOutput.STICK, BuiltinLayouts.MEDIA_MOUSE.orientation, isDsuActive = false),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            controllerOrientationFor(MotionOutput.STICK, BuiltinLayouts.SWITCH.orientation, isDsuActive = false),
        )
    }

    @Test
    fun autoDimTimeoutTriggersAfterInactivityAndWakesOnTouch() {
        val startNs = 1_000_000_000L
        val state = PlayScreenOverlayState(drawerOpen = false, isDimmed = false, lastActivityNs = startNs)

        assertEquals(AutoDimTimeout.OFF, AutoDimTimeout.fromSeconds(0))
        assertEquals(AutoDimTimeout.SEC_30, AutoDimTimeout.fromSeconds(30))
        assertEquals(AutoDimTimeout.SEC_60, AutoDimTimeout.fromSeconds(60))
        assertEquals(AutoDimTimeout.MIN_2, AutoDimTimeout.fromSeconds(120))
        assertEquals(AutoDimTimeout.OFF, AutoDimTimeout.fromSeconds(99))

        // OFF never dims
        val stayedOff = state.onTickIdle(startNs + 120_000_000_000L, AutoDimTimeout.OFF, isActive = true)
        assertFalse(stayedOff.isDimmed)

        // Before 30s does not dim
        val before30 = state.onTickIdle(startNs + 29_000_000_000L, AutoDimTimeout.SEC_30, isActive = true)
        assertFalse(before30.isDimmed)

        // At 30s dims
        val dimmed = state.onTickIdle(startNs + 30_000_000_000L, AutoDimTimeout.SEC_30, isActive = true)
        assertTrue(dimmed.isDimmed)

        // Drawer open blocks auto-dim
        val withDrawer = state.copy(drawerOpen = true)
            .onTickIdle(startNs + 60_000_000_000L, AutoDimTimeout.SEC_30, isActive = true)
        assertFalse(withDrawer.isDimmed)

        // Wake clears dim and resets lastActivityNs
        val woken = dimmed.wakeFromDim(startNs + 45_000_000_000L)
        assertFalse(woken.isDimmed)
        assertEquals(startNs + 45_000_000_000L, woken.lastActivityNs)
    }

    @Test
    fun screenDimControllerAlwaysRestoresBrightnessOnLifecycleExit() {
        val applied = mutableListOf<Float>()
        val controller = ScreenDimController { applied += it }

        controller.setDimmed(true)
        assertTrue(controller.isDimmed)
        assertEquals(DIM_SCREEN_BRIGHTNESS, applied.last(), 0.0001f)

        controller.onPauseOrStop()
        assertFalse(controller.isDimmed)
        assertEquals(BRIGHTNESS_OVERRIDE_NONE_VALUE, applied.last(), 0.0001f)

        controller.setDimmed(true)
        controller.onDisconnect()
        assertFalse(controller.isDimmed)
        assertEquals(BRIGHTNESS_OVERRIDE_NONE_VALUE, applied.last(), 0.0001f)

        controller.setDimmed(true)
        controller.onDispose()
        assertFalse(controller.isDimmed)
        assertEquals(BRIGHTNESS_OVERRIDE_NONE_VALUE, applied.last(), 0.0001f)
    }

    @Test
    fun resolveDrawerStatusProvidesPlainTextWithColor() {
        assertEquals("Connected" to DesignColors.Success, resolveDrawerStatus(false, PhoneSessionState.Active))
        assertEquals("Connection weak" to DesignColors.Warning, resolveDrawerStatus(false, PhoneSessionState.Weak))
        assertEquals("Reconnecting" to DesignColors.Warning, resolveDrawerStatus(false, PhoneSessionState.Reconnecting))
        assertEquals("Connected" to DesignColors.Success, resolveDrawerStatus(true, PhoneSessionState.Home))
    }
}
