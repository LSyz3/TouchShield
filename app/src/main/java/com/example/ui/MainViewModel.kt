package com.example.ui

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppInfo
import com.example.data.AppRepository
import com.example.data.PreferencesManager
import com.example.overlay.TouchOverlayManager
import com.example.service.TouchShieldService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiState(
    val apps: List<AppInfo> = emptyList(),
    val filteredApps: List<AppInfo> = emptyList(),
    val searchQuery: String = "",
    val monitoredPackages: Set<String> = emptySet(),
    val dimLevel: Float = 0.85f,
    val unlockMode: String = "double_tap",
    val showFloatingButton: Boolean = true,
    val amoledMode: Boolean = true,
    val isServiceActive: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val hasUsageStatsPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val isBatteryOptimizationIgnored: Boolean = true,
    val isLoading: Boolean = true
)

class MainViewModel : ViewModel() {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var isInitialized = false
    private lateinit var appRepository: AppRepository
    private lateinit var prefs: PreferencesManager
    private lateinit var overlayManager: TouchOverlayManager

    fun init(context: Context) {
        val appContext = context.applicationContext
        refreshPermissions(appContext)

        if (isInitialized) return
        isInitialized = true

        appRepository = AppRepository(appContext)
        prefs = PreferencesManager(appContext)
        overlayManager = TouchOverlayManager(appContext)

        loadApps()

        _state.update {
            it.copy(
                monitoredPackages = prefs.getMonitoredApps(),
                dimLevel = prefs.dimLevel,
                unlockMode = prefs.unlockMode,
                showFloatingButton = prefs.showFloatingButton,
                amoledMode = prefs.amoledMode,
                isServiceActive = prefs.isServiceActive
            )
        }
    }

    fun refreshPermissions(context: Context) {
        val appContext = context.applicationContext
        val overlay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(appContext)
        } else {
            true
        }

        val usage = hasUsageAccess(appContext)

        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val batteryIgnored = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
            powerManager.isIgnoringBatteryOptimizations(appContext.packageName)
        } else {
            true
        }

        _state.update {
            it.copy(
                hasOverlayPermission = overlay,
                hasUsageStatsPermission = usage,
                hasNotificationPermission = notification,
                isBatteryOptimizationIgnored = batteryIgnored
            )
        }
    }

    private fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun loadApps() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true) }
            val apps = appRepository.getInstalledApps()
            _state.update { currentState ->
                val query = currentState.searchQuery
                val filtered = if (query.isBlank()) {
                    apps
                } else {
                    apps.filter {
                        it.name.contains(query, ignoreCase = true) ||
                                it.packageName.contains(query, ignoreCase = true)
                    }
                }
                currentState.copy(
                    apps = apps,
                    filteredApps = filtered,
                    isLoading = false
                )
            }
        }
    }

    fun setSearchQuery(query: String) {
        _state.update { currentState ->
            val filtered = if (query.isBlank()) {
                currentState.apps
            } else {
                currentState.apps.filter {
                    it.name.contains(query, ignoreCase = true) ||
                            it.packageName.contains(query, ignoreCase = true)
                }
            }
            currentState.copy(searchQuery = query, filteredApps = filtered)
        }
    }

    fun toggleAppMonitored(packageName: String, monitored: Boolean, context: Context) {
        val prefsManager = PreferencesManager(context.applicationContext)
        prefsManager.toggleAppMonitored(packageName, monitored)
        _state.update {
            it.copy(monitoredPackages = prefsManager.getMonitoredApps())
        }
    }

    fun setDimLevel(level: Float, context: Context) {
        val clamped = level.coerceIn(0.5f, 1.0f)
        val prefsManager = PreferencesManager(context.applicationContext)
        prefsManager.dimLevel = clamped
        _state.update { it.copy(dimLevel = clamped) }
    }

    fun setUnlockMode(mode: String, context: Context) {
        val prefsManager = PreferencesManager(context.applicationContext)
        prefsManager.unlockMode = mode
        _state.update { it.copy(unlockMode = mode) }
    }

    fun setShowFloatingButton(enabled: Boolean, context: Context) {
        val prefsManager = PreferencesManager(context.applicationContext)
        prefsManager.showFloatingButton = enabled
        _state.update { it.copy(showFloatingButton = enabled) }
    }

    fun setAmoledMode(enabled: Boolean, context: Context) {
        val prefsManager = PreferencesManager(context.applicationContext)
        prefsManager.amoledMode = enabled
        _state.update { it.copy(amoledMode = enabled) }
    }

    fun toggleService(context: Context) {
        val appContext = context.applicationContext
        val newState = !_state.value.isServiceActive

        if (newState && !hasUsageAccess(appContext)) {
            Toast.makeText(
                context,
                "Please grant Usage Access so TouchShield can detect selected apps",
                Toast.LENGTH_LONG
            ).show()
        }

        val prefsManager = PreferencesManager(appContext)
        prefsManager.isServiceActive = newState
        _state.update { it.copy(isServiceActive = newState) }

        val intent = Intent(appContext, TouchShieldService::class.java)
        if (newState) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(intent)
            } else {
                appContext.startService(intent)
            }
        } else {
            intent.action = TouchShieldService.ACTION_STOP
            appContext.startService(intent)
        }
    }

    fun testOverlay(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
            Toast.makeText(
                context,
                "Please grant 'Display over other apps' permission first",
                Toast.LENGTH_SHORT
            ).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            context.startActivity(intent)
            return
        }
        overlayManager.showOverlay()
    }
}
