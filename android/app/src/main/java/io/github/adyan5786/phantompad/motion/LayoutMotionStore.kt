package io.github.adyan5786.phantompad.motion

import android.content.SharedPreferences
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutMotionConfig
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput

interface MotionPrefStore {
    fun getString(key: String, default: String?): String?
    fun getFloat(key: String, default: Float): Float
    fun getBoolean(key: String, default: Boolean): Boolean
    fun contains(key: String): Boolean
    fun putString(key: String, value: String)
    fun putBoolean(key: String, value: Boolean)
    fun remove(key: String)
}

class SharedPrefsMotionPrefStore(
    private val prefs: SharedPreferences,
) : MotionPrefStore {
    override fun getString(key: String, default: String?): String? = prefs.getString(key, default)
    override fun getFloat(key: String, default: Float): Float = prefs.getFloat(key, default)
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun contains(key: String): Boolean = prefs.contains(key)
    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }
    override fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }
    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
}

/**
 * Per-layout motion override store.
 * Effective motion config = override stored under layout id, else layout.motion.
 * Migrates legacy global motion preferences into the two built-in layouts on first run.
 */
class LayoutMotionStore(
    private val store: MotionPrefStore,
) {
    fun migrateLegacyIfNeeded() {
        if (store.getBoolean(KEY_MIGRATED, false)) return
        val hasLegacy = store.contains(LEGACY_GYRO_MODE) ||
            store.contains(LEGACY_SENSITIVITY) ||
            store.contains(LEGACY_TILT_ENABLED) ||
            store.contains(LEGACY_TILT_RANGE_DEG) ||
            store.contains(LEGACY_MOTION_OUTPUT)
        if (hasLegacy) {
            val modeName = store.getString(LEGACY_GYRO_MODE, GyroMode.OFF.name) ?: GyroMode.OFF.name
            val mode = GyroMode.entries.firstOrNull { it.name == modeName } ?: GyroMode.OFF
            val sensitivity = store.getFloat(LEGACY_SENSITIVITY, 1.0f)
                .coerceIn(PhoneMotionCoordinator.MIN_SENSITIVITY, PhoneMotionCoordinator.MAX_SENSITIVITY)
            val tiltEnabled = store.getBoolean(LEGACY_TILT_ENABLED, false)
            val tiltRange = store.getFloat(LEGACY_TILT_RANGE_DEG, 45.0f)
                .coerceIn(MotionConfig.MIN_TILT_RANGE_DEGREES, MotionConfig.MAX_TILT_RANGE_DEGREES)
            val outputName = store.getString(LEGACY_MOTION_OUTPUT, MotionOutput.STICK.name) ?: MotionOutput.STICK.name
            val motionOutput = MotionOutput.entries.firstOrNull { it.name == outputName } ?: MotionOutput.STICK
            val migrated = MotionConfig(
                gyroMode = mode,
                sensitivityX = sensitivity,
                sensitivityY = sensitivity,
                tiltEnabled = tiltEnabled,
                tiltRangeDegrees = tiltRange,
                motionOutput = motionOutput,
            )
            val encoded = LayoutMotionConfig.encodeJson(LayoutMotionConfig.fromMotionConfig(migrated))
            if (!store.contains(overrideKey(BuiltinLayouts.SWITCH_ID))) {
                store.putString(overrideKey(BuiltinLayouts.SWITCH_ID), encoded)
            }
            if (!store.contains(overrideKey(BuiltinLayouts.XBOX_ID))) {
                store.putString(overrideKey(BuiltinLayouts.XBOX_ID), encoded)
            }
        }
        store.putBoolean(KEY_MIGRATED, true)
    }

    fun getOverride(layoutId: String): MotionConfig? {
        val raw = store.getString(overrideKey(layoutId), null) ?: return null
        return LayoutMotionConfig.decodeJson(raw)?.toMotionConfig()
    }

    fun getEffective(layout: LayoutDocument): MotionConfig =
        getOverride(layout.id) ?: layout.motion.toMotionConfig()

    fun saveOverride(layoutId: String, config: MotionConfig) {
        val encoded = LayoutMotionConfig.encodeJson(LayoutMotionConfig.fromMotionConfig(config))
        store.putString(overrideKey(layoutId), encoded)
    }

    fun removeOverride(id: String) {
        store.remove(overrideKey(id))
    }

    companion object {
        const val KEY_MIGRATED: String = "motion_overrides_migrated_v1"
        const val OVERRIDE_PREFIX: String = "motion_override_"
        const val LEGACY_GYRO_MODE: String = "motion_gyro_mode"
        const val LEGACY_SENSITIVITY: String = "motion_sensitivity"
        const val LEGACY_TILT_ENABLED: String = "motion_tilt_enabled"
        const val LEGACY_TILT_RANGE_DEG: String = "motion_tilt_range_deg"
        const val LEGACY_MOTION_OUTPUT: String = "motion_output"

        fun overrideKey(layoutId: String): String = "$OVERRIDE_PREFIX$layoutId"
    }
}
