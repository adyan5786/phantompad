package io.github.adyan5786.phantompad.ui

import io.github.adyan5786.phantompad.core.motion.MotionOutput
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionSettingsCardTests {

    @Test
    fun showStickMotionControls_visibleInStickAndHiddenInDsu() {
        assertTrue(showStickMotionControls(MotionOutput.STICK))
        assertFalse(showStickMotionControls(MotionOutput.DSU))
    }
}
