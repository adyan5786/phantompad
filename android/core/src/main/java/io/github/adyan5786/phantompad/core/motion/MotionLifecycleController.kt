package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.session.PhoneSessionState
import java.io.Closeable

/**
 * Pure lifecycle coordinator that registers [MotionSource] only while the session is
 * [PhoneSessionState.Active] or [PhoneSessionState.Weak] and the active layout [MotionConfig.needsMotion].
 * Unregisters on Suspend, Idle, link loss (Reconnecting), disconnect, or layout change to no-motion.
 */
class MotionLifecycleController(
    private val source: MotionSource,
    private val listener: MotionSampleListener,
    initialConfig: MotionConfig = MotionConfig.OFF,
) : Closeable {

    private var sessionState: PhoneSessionState = PhoneSessionState.Home
    private var config: MotionConfig = initialConfig
    private var registeredWithAccel: Boolean = false
    private var closed: Boolean = false

    val isActive: Boolean
        get() = source.isRegistered

    val currentConfig: MotionConfig
        get() = config

    val currentState: PhoneSessionState
        get() = sessionState

    fun onSessionStateChanged(state: PhoneSessionState) {
        if (closed) return
        sessionState = state
        syncRegistration()
    }

    fun setMotionConfig(newConfig: MotionConfig) {
        if (closed) return
        config = newConfig
        syncRegistration()
    }

    override fun close() {
        if (closed) return
        closed = true
        registeredWithAccel = false
        source.unregister()
    }

    private fun shouldRegister(): Boolean =
        !closed &&
            (sessionState == PhoneSessionState.Active || sessionState == PhoneSessionState.Weak) &&
            config.needsMotion()

    private fun syncRegistration() {
        val want = shouldRegister()
        val wantAccel = config.needsAccelerometer()
        if (!want && source.isRegistered) {
            source.unregister()
            registeredWithAccel = false
        } else if (want && (!source.isRegistered || registeredWithAccel != wantAccel)) {
            if (source.register(listener, includeAccelerometer = wantAccel)) {
                registeredWithAccel = wantAccel
            }
        }
    }
}
