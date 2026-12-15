package com.draftpad.app.data

import android.content.Context
import android.content.SharedPreferences

class AppPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_HAPTICS, false) // Default OFF per user request
        set(value) = prefs.edit().putBoolean(KEY_HAPTICS, value).apply()

    var volumeTriggersEnabled: Boolean
        get() = prefs.getBoolean(KEY_VOLUME_TRIGGERS, true)
        set(value) = prefs.edit().putBoolean(KEY_VOLUME_TRIGGERS, value).apply()

    var gyroEnabled: Boolean
        get() = prefs.getBoolean(KEY_GYRO, false)
        set(value) = prefs.edit().putBoolean(KEY_GYRO, value).apply()

    var showTelemetry: Boolean
        get() = prefs.getBoolean(KEY_TELEMETRY, false) // Clean play canvas by default
        set(value) = prefs.edit().putBoolean(KEY_TELEMETRY, value).apply()

    var stickDeadzone: Float
        get() = prefs.getFloat(KEY_DEADZONE, 0.06f).coerceIn(0f, 0.24f)
        set(value) = prefs.edit().putFloat(KEY_DEADZONE, value.coerceIn(0f, 0.24f)).apply()

    var activeProfile: ControlProfile
        get() = ControlProfile.fromName(prefs.getString(KEY_PROFILE, ControlProfile.STANDARD.name))
        set(value) = prefs.edit().putString(KEY_PROFILE, value.name).apply()

    fun getLayout(profile: ControlProfile): List<ControlLayoutItem> {
        val raw = prefs.getString(layoutKey(profile), null)
        return ProfileLayouts.fromJson(raw, profile)
    }

    fun saveLayout(profile: ControlProfile, items: List<ControlLayoutItem>) {
        prefs.edit().putString(layoutKey(profile), ProfileLayouts.toJson(items)).apply()
    }

    fun resetLayout(profile: ControlProfile): List<ControlLayoutItem> {
        prefs.edit().remove(layoutKey(profile)).apply()
        return ProfileLayouts.defaultLayout(profile)
    }

    private fun layoutKey(profile: ControlProfile): String = "layout_${profile.name}"

    companion object {
        private const val PREFS_NAME = "draftpad_prefs"
        private const val KEY_HAPTICS = "haptics_enabled"
        private const val KEY_VOLUME_TRIGGERS = "volume_triggers_enabled"
        private const val KEY_GYRO = "gyro_enabled"
        private const val KEY_TELEMETRY = "show_telemetry"
        private const val KEY_DEADZONE = "stick_deadzone"
        private const val KEY_PROFILE = "active_profile"
    }
}
