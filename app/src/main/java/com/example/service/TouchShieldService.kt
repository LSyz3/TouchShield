package com.example.service

import android.app.*
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.PreferencesManager
import com.example.overlay.FloatingShieldManager
import com.example.overlay.TouchOverlayManager
import kotlinx.coroutines.*

class TouchShieldService : Service() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Default + serviceJob)
    private lateinit var prefs: PreferencesManager
    private lateinit var overlayManager: TouchOverlayManager
    private lateinit var floatingShieldManager: FloatingShieldManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var isRunning = false
    private var currentForegroundApp: String? = null
    private var lastEventTimestamp = 0L

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_ACTIVATE_OVERLAY = "ACTION_ACTIVATE_OVERLAY"
        const val ACTION_DEACTIVATE_OVERLAY = "ACTION_DEACTIVATE_OVERLAY"
        const val CHANNEL_ID = "TouchShieldChannel"
        const val ALERT_CHANNEL_ID = "TouchShieldAlertChannel"
        const val NOTIFICATION_ID = 1001
        const val NOTIFICATION_ALERT_ID = 1002
    }

    override fun onCreate() {
        super.onCreate()
        prefs = PreferencesManager(this)
        overlayManager = TouchOverlayManager(this)
        floatingShieldManager = FloatingShieldManager(this)
        overlayManager.setOnUnlockedListener {
            releaseWakeLock()
            val pkg = currentForegroundApp
            if (pkg != null && prefs.isAppMonitored(pkg)) {
                showMonitoredControls(pkg)
            } else {
                val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                notificationManager.cancel(NOTIFICATION_ALERT_ID)
            }
        }
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isRunning = false
                floatingShieldManager.hide()
                overlayManager.hideOverlay()
                releaseWakeLock()
                val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                notificationManager.cancel(NOTIFICATION_ALERT_ID)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_ACTIVATE_OVERLAY -> {
                showTouchOverlay()
            }
            ACTION_DEACTIVATE_OVERLAY -> {
                overlayManager.hideOverlay()
                releaseWakeLock()
            }
            else -> {
                startForeground(NOTIFICATION_ID, createPersistentNotification())
                startMonitoring()
            }
        }
        return START_STICKY
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)

            val serviceChannel = NotificationChannel(
                CHANNEL_ID,
                "TouchShield Background Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Monitors foreground apps for Touch Protection"
            }
            manager.createNotificationChannel(serviceChannel)

            val alertChannel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "Touch Protection Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when a monitored app opens so you can activate Touch Protection"
            }
            manager.createNotificationChannel(alertChannel)
        }
    }

    private fun createPersistentNotification(): Notification {
        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, notificationIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val activateIntent = Intent(this, TouchShieldService::class.java).apply {
            action = ACTION_ACTIVATE_OVERLAY
        }
        val activatePendingIntent = PendingIntent.getService(
            this, 2, activateIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TouchShield Active")
            .setContentText("Monitoring selected apps for touch protection")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingIntent)
            .addAction(R.drawable.ic_launcher_foreground, "Lock Screen Now", activatePendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun showProtectionAlertNotification(appName: String) {
        val activateIntent = Intent(this, TouchShieldService::class.java).apply {
            action = ACTION_ACTIVATE_OVERLAY
        }
        val activatePendingIntent = PendingIntent.getService(
            this, 1, activateIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setContentTitle("Touch Protection Ready")
            .setContentText("$appName is open. Tap Activate Shield to lock touches.")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(activatePendingIntent)
            .addAction(R.drawable.ic_launcher_foreground, "Activate Shield", activatePendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(NOTIFICATION_ALERT_ID, notification)
    }

    private fun getTopForegroundPackage(usageStatsManager: UsageStatsManager): String? {
        val endTime = System.currentTimeMillis()
        val beginTime = if (lastEventTimestamp > 0L) {
            lastEventTimestamp - 1000L
        } else {
            endTime - 60_000L
        }

        val events = usageStatsManager.queryEvents(beginTime, endTime)
        val event = UsageEvents.Event()
        var latestPackage: String? = null
        var latestTs = lastEventTimestamp

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val isResumed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                @Suppress("DEPRECATION")
                event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
            }
            if (isResumed && event.timeStamp > latestTs) {
                latestTs = event.timeStamp
                latestPackage = event.packageName
            }
        }

        if (latestPackage != null) {
            lastEventTimestamp = latestTs
            return latestPackage
        }

        if (currentForegroundApp == null) {
            val stats = usageStatsManager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                endTime - 3_600_000L,
                endTime
            )
            return stats?.maxByOrNull { it.lastTimeUsed }?.packageName
        }

        return currentForegroundApp
    }

    private fun showMonitoredControls(pkg: String) {
        val appLabel = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
        showProtectionAlertNotification(appLabel)
        if (prefs.showFloatingButton && !overlayManager.isShowing()) {
            floatingShieldManager.show {
                showTouchOverlay()
            }
        }
    }

    private fun hideMonitoredControls() {
        floatingShieldManager.hide()
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(NOTIFICATION_ALERT_ID)
    }

    private fun startMonitoring() {
        if (isRunning) return
        isRunning = true

        serviceScope.launch {
            val usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

            while (isRunning && isActive) {
                try {
                    if (usageStatsManager != null) {
                        val pkg = getTopForegroundPackage(usageStatsManager)
                        if (pkg != null) {
                            val previousApp = currentForegroundApp
                            currentForegroundApp = pkg

                            if (pkg != packageName && prefs.isAppMonitored(pkg)) {
                                if (pkg != previousApp || (!floatingShieldManager.isShowing() && prefs.showFloatingButton && !overlayManager.isShowing())) {
                                    withContext(Dispatchers.Main) {
                                        showMonitoredControls(pkg)
                                    }
                                }
                            } else if (previousApp != pkg) {
                                withContext(Dispatchers.Main) {
                                    hideMonitoredControls()
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                delay(1500)
            }
        }
    }

    private fun showTouchOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return
        }
        floatingShieldManager.hide()
        if (overlayManager.showOverlay()) {
            acquireWakeLock()
        }
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "TouchShield::OverlayWakeLock"
            ).apply {
                acquire(10 * 60 * 1000L)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) it.release()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        isRunning = false
        serviceJob.cancel()
        floatingShieldManager.hide()
        overlayManager.hideOverlay()
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
