package com.example.data

import android.content.Context
import android.content.SharedPreferences

class PreferencesManager(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("touch_shield_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_MONITORED_APPS = "monitored_apps"
        private const val KEY_DIM_LEVEL = "dim_level"
        private const val KEY_UNLOCK_MODE = "unlock_mode"
        private const val KEY_SERVICE_ACTIVE = "service_active"
        private const val KEY_SHOW_FLOATING_BUTTON = "show_floating_button"
        private const val KEY_FLOATING_X = "floating_x"
        private const val KEY_FLOATING_Y = "floating_y"
        private const val KEY_AMOLED_MODE = "amoled_mode"
    }

    fun getMonitoredApps(): Set<String> {
        return prefs.getStringSet(KEY_MONITORED_APPS, emptySet()) ?: emptySet()
    }

    fun setMonitoredApps(packages: Set<String>) {
        prefs.edit().putStringSet(KEY_MONITORED_APPS, packages).apply()
    }

    fun isAppMonitored(packageName: String): Boolean {
        return getMonitoredApps().contains(packageName)
    }

    fun toggleAppMonitored(packageName: String, monitored: Boolean) {
        val current = getMonitoredApps().toMutableSet()
        if (monitored) {
            current.add(packageName)
        } else {
            current.remove(packageName)
        }
        setMonitoredApps(current)
    }

    var dimLevel: Float
        get() = prefs.getFloat(KEY_DIM_LEVEL, 0.85f)
        set(value) = prefs.edit().putFloat(KEY_DIM_LEVEL, value.coerceIn(0.5f, 1.0f)).apply()

    var unlockMode: String
        get() = prefs.getString(KEY_UNLOCK_MODE, "double_tap") ?: "double_tap"
        set(value) = prefs.edit().putString(KEY_UNLOCK_MODE, value).apply()

    var isServiceActive: Boolean
        get() = prefs.getBoolean(KEY_SERVICE_ACTIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_SERVICE_ACTIVE, value).apply()

    var showFloatingButton: Boolean
        get() = prefs.getBoolean(KEY_SHOW_FLOATING_BUTTON, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_FLOATING_BUTTON, value).apply()

    var amoledMode: Boolean
        get() = prefs.getBoolean(KEY_AMOLED_MODE, true)
        set(value) = prefs.edit().putBoolean(KEY_AMOLED_MODE, value).apply()

    var floatingButtonX: Int
        get() = prefs.getInt(KEY_FLOATING_X, 24)
        set(value) = prefs.edit().putInt(KEY_FLOATING_X, value).apply()

    var floatingButtonY: Int
        get() = prefs.getInt(KEY_FLOATING_Y, 360)
        set(value) = prefs.edit().putInt(KEY_FLOATING_Y, value).apply()
}
