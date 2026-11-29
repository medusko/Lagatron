package com.medusko.lagatron.service

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.medusko.lagatron.MainActivity
import com.medusko.lagatron.R
import com.medusko.lagatron.data.AppPreferences
import com.medusko.lagatron.data.PingHistoryRepository
import com.medusko.lagatron.model.LatencyStatus
import com.medusko.lagatron.model.PingResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PingForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "lagatron_monitor_channel"
        const val NOTIFICATION_ID = 1001
        private const val BATTERY_SAVER_MIN_INTERVAL_MS = 5_000L
        private const val WATCHER_CACHE_REFRESH_TICKS = 10

        const val ACTION_START = "com.medusko.lagatron.ACTION_START"
        const val ACTION_STOP = "com.medusko.lagatron.ACTION_STOP"
        const val ACTION_MANUAL_REFRESH = "com.medusko.lagatron.ACTION_MANUAL_REFRESH"
        const val ACTION_UPDATE_CONFIG = "com.medusko.lagatron.ACTION_UPDATE_CONFIG"
        const val ACTION_UPDATE_POSITION = "com.medusko.lagatron.ACTION_UPDATE_POSITION"

        fun start(context: Context) {
            val intent = Intent(context, PingForegroundService::class.java).apply {
                action = ACTION_START
            }
            context.startForegroundService(intent)
        }

        fun manualRefresh(context: Context) {
            val intent = Intent(context, PingForegroundService::class.java).apply {
                action = ACTION_MANUAL_REFRESH
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, PingForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun updateConfig(context: Context) {
            val intent = Intent(context, PingForegroundService::class.java).apply {
                action = ACTION_UPDATE_CONFIG
            }
            context.startService(intent)
        }

        fun updatePosition(context: Context, x: Int, y: Int) {
            val intent = Intent(context, PingForegroundService::class.java).apply {
                action = ACTION_UPDATE_POSITION
                putExtra("x", x)
                putExtra("y", y)
            }
            context.startService(intent)
        }
    }

    private lateinit var prefs: AppPreferences
    private lateinit var overlayController: OverlayController
    private lateinit var foregroundTracker: ForegroundAppTracker
    private lateinit var notificationManager: NotificationManager
    private lateinit var connectivityManager: ConnectivityManager
    private lateinit var powerManager: PowerManager
    private lateinit var keyguardManager: KeyguardManager
    private val serviceScope = CoroutineScope(Dispatchers.Default + Job())
    private var pingJob: Job? = null
    private var appWatchJob: Job? = null
    private var lastResult: PingResult? = null

    @Volatile
    private var isDeviceInteractiveAndUnlocked: Boolean = true

    @Volatile
    private var isNetworkAvailable: Boolean = true

    @Volatile
    private var isPowerSaveMode: Boolean = false

    @Volatile
    private var isSuppressedByBlockedApp: Boolean = false

    // Cached watcher configuration refreshed on config changes or every 10s
    @Volatile
    private var cachedBlockAppsEnabled: Boolean = false
    @Volatile
    private var cachedBlockedPackages: Set<String> = emptySet()
    @Volatile
    private var cachedHasUsagePermission: Boolean = false

    // Cached notification artifacts
    private var openAppPendingIntent: PendingIntent? = null
    private var stopPendingIntent: PendingIntent? = null
    private var refreshPendingIntent: PendingIntent? = null
    private var notificationBuilder: NotificationCompat.Builder? = null
    private var lastNotifiedStatus: LatencyStatus? = null
    private var lastNotifiedHost: String = ""
    private var lastEffectiveIntervalMs: Long = 1000L

    private fun refreshWatcherConfigCache() {
        val enabled = prefs.blockAppsEnabled
        cachedBlockAppsEnabled = enabled
        if (enabled) {
            cachedBlockedPackages = prefs.blockedPackages
            cachedHasUsagePermission = ForegroundAppDetector.hasUsageStatsPermission(this)
        } else {
            cachedBlockedPackages = emptySet()
            cachedHasUsagePermission = false
        }
    }

    private fun effectiveIntervalMs(): Long {
        val configured = prefs.intervalMs
        return if (isPowerSaveMode) {
            maxOf(configured, BATTERY_SAVER_MIN_INTERVAL_MS)
        } else {
            configured
        }
    }

    private fun queryInteractiveAndUnlocked(): Boolean {
        val interactive = try {
            powerManager.isInteractive
        } catch (_: Exception) {
            true
        }
        val locked = try {
            keyguardManager.isKeyguardLocked
        } catch (_: Exception) {
            false
        }
        return interactive && !locked
    }

    // Screen, Unlock, and Battery Saver Receiver
    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isDeviceInteractiveAndUnlocked = false
                    PingHistoryRepository.recordInterruption("Screen Off")
                    stopAppWatcherLoop()
                    pausePingLoop()
                }
                Intent.ACTION_SCREEN_ON -> {
                    // Only resume immediately if no lock screen is active; otherwise wait for ACTION_USER_PRESENT
                    if (!keyguardManager.isKeyguardLocked) {
                        resumeAfterUnlock("Screen On")
                    }
                }
                Intent.ACTION_USER_PRESENT -> {
                    resumeAfterUnlock("Unlocked")
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    val newPowerSave = try {
                        powerManager.isPowerSaveMode
                    } catch (_: Exception) {
                        false
                    }
                    if (newPowerSave != isPowerSaveMode) {
                        isPowerSaveMode = newPowerSave
                        if (prefs.isServiceRunning) {
                            PingHistoryRepository.recordInterruption(
                                if (newPowerSave) "Battery Saver On" else "Battery Saver Off"
                            )
                            val updatedInterval = effectiveIntervalMs()
                            if (updatedInterval != lastEffectiveIntervalMs &&
                                isDeviceInteractiveAndUnlocked &&
                                !isSuppressedByBlockedApp &&
                                isNetworkAvailable
                            ) {
                                startPingLoop()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun resumeAfterUnlock(reason: String) {
        if (isDeviceInteractiveAndUnlocked) return
        isDeviceInteractiveAndUnlocked = true
        isNetworkAvailable = queryHasActiveNetwork()
        isPowerSaveMode = try {
            powerManager.isPowerSaveMode
        } catch (_: Exception) {
            false
        }
        foregroundTracker.reset()
        refreshWatcherConfigCache()
        if (prefs.isServiceRunning) {
            PingHistoryRepository.recordInterruption(reason)
            syncBlockedAppsState(forceRestartIfActive = true)
        }
    }

    // Network Connectivity Callback to avoid radio/socket timeouts when offline or in Airplane Mode
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            handleConnectivityChanged(queryHasActiveNetwork())
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            handleConnectivityChanged(hasInternet || queryHasActiveNetwork())
        }

        override fun onLost(network: Network) {
            handleConnectivityChanged(queryHasActiveNetwork())
        }
    }

    private fun queryHasActiveNetwork(): Boolean {
        return try {
            val active = connectivityManager.activeNetwork ?: return false
            val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun handleConnectivityChanged(available: Boolean) {
        val previous = isNetworkAvailable
        if (previous == available) return
        isNetworkAvailable = available

        if (!prefs.isServiceRunning) return

        serviceScope.launch(Dispatchers.Main) {
            if (!prefs.isServiceRunning) return@launch
            if (!available) {
                pausePingLoop()
                PingHistoryRepository.recordInterruption("No Network")
                val offlineResult = PingResult(
                    latencyMs = null,
                    isSuccess = false,
                    host = prefs.getActiveHost()
                )
                lastResult = offlineResult
                if (!isSuppressedByBlockedApp) {
                    overlayController.updatePing(offlineResult, prefs.displayMode, prefs.appFont)
                }
                lastNotifiedStatus = null
                notificationManager.notify(
                    NOTIFICATION_ID,
                    getOrCreateNotification("Paused (Waiting for network...)")
                )
            } else {
                PingHistoryRepository.recordInterruption("Network Restored")
                if (isDeviceInteractiveAndUnlocked && !isSuppressedByBlockedApp) {
                    startPingLoop()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = AppPreferences(this)
        overlayController = OverlayController(this)
        foregroundTracker = ForegroundAppTracker(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

        isNetworkAvailable = queryHasActiveNetwork()
        isPowerSaveMode = try {
            powerManager.isPowerSaveMode
        } catch (_: Exception) {
            false
        }
        isDeviceInteractiveAndUnlocked = queryInteractiveAndUnlocked()

        createNotificationChannel()
        initPendingIntents()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        registerReceiver(systemStateReceiver, filter)
        try {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
        } catch (_: Exception) {}
    }

    private fun initPendingIntents() {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, PingForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val refreshIntent = Intent(this, PingForegroundService::class.java).apply {
            action = ACTION_MANUAL_REFRESH
        }
        refreshPendingIntent = PendingIntent.getService(
            this,
            2,
            refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopMonitoring()
            }
            ACTION_MANUAL_REFRESH -> {
                if (!isSuppressedByBlockedApp) {
                    serviceScope.launch {
                        val host = prefs.getActiveHost()
                        val result = if (queryHasActiveNetwork()) {
                            PingEngine.ping(host)
                        } else {
                            PingResult(latencyMs = null, isSuccess = false, host = host)
                        }
                        lastResult = result
                        PingHistoryRepository.recordPing(result)
                        overlayController.updatePing(result, prefs.displayMode, prefs.appFont)
                        throttledUpdateNotification(result)
                    }
                }
            }
            ACTION_UPDATE_POSITION -> {
                val x = intent.getIntExtra("x", prefs.overlayX)
                val y = intent.getIntExtra("y", prefs.overlayY)
                overlayController.setPosition(x, y)
            }
            ACTION_UPDATE_CONFIG -> {
                refreshWatcherConfigCache()
                overlayController.updateTouchLock(prefs.lockOverlayPosition)
                overlayController.applyTypographyAndMode(prefs.displayMode, prefs.appFont)
                lastResult?.let {
                    overlayController.updatePing(it, prefs.displayMode, prefs.appFont)
                }
                if (prefs.isServiceRunning) {
                    val hostOrIntervalChanged =
                        prefs.getActiveHost() != lastNotifiedHost || effectiveIntervalMs() != lastEffectiveIntervalMs
                    syncBlockedAppsState(forceRestartIfActive = hostOrIntervalChanged)
                }
            }
            else -> {
                startMonitoring()
            }
        }
        return START_STICKY
    }

    private fun shouldWatchForegroundApps(): Boolean {
        return cachedBlockAppsEnabled &&
            cachedBlockedPackages.isNotEmpty() &&
            cachedHasUsagePermission
    }

    private fun startMonitoring() {
        if (!Settings.canDrawOverlays(this)) {
            stopMonitoring()
            return
        }

        val initialNotification = getOrCreateNotification("Starting ping monitor (${prefs.getActiveHost()})...")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    initialNotification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, initialNotification)
            }
        } catch (_: Exception) {
            // ForegroundServiceStartNotAllowedException (API 31+) or SecurityException on restricted background restart
            prefs.isServiceRunning = false
            PingHistoryRepository.setServiceRunning(false)
            stopSelf()
            return
        }

        prefs.isServiceRunning = true
        isDeviceInteractiveAndUnlocked = queryInteractiveAndUnlocked()
        isNetworkAvailable = queryHasActiveNetwork()
        isPowerSaveMode = try {
            powerManager.isPowerSaveMode
        } catch (_: Exception) {
            false
        }
        isSuppressedByBlockedApp = false
        foregroundTracker.reset()
        refreshWatcherConfigCache()
        PingHistoryRepository.setServiceRunning(true)
        PingHistoryRepository.recordInterruption("Started")

        if (isDeviceInteractiveAndUnlocked) {
            syncBlockedAppsState(forceRestartIfActive = true)
        } else {
            overlayController.show()
            overlayController.updateTouchLock(prefs.lockOverlayPosition)
        }
    }

    private fun syncBlockedAppsState(forceRestartIfActive: Boolean = false) {
        if (!prefs.isServiceRunning || !isDeviceInteractiveAndUnlocked) return

        if (!shouldWatchForegroundApps()) {
            stopAppWatcherLoop()
            val wasSuppressed = isSuppressedByBlockedApp
            isSuppressedByBlockedApp = false
            overlayController.show()
            overlayController.updateTouchLock(prefs.lockOverlayPosition)
            lastResult?.let { overlayController.updatePing(it, prefs.displayMode, prefs.appFont) }
            if (isNetworkAvailable) {
                if (wasSuppressed || forceRestartIfActive || pingJob?.isActive != true) {
                    startPingLoop()
                }
            } else {
                pausePingLoop()
                val offlineResult = PingResult(latencyMs = null, isSuccess = false, host = prefs.getActiveHost())
                overlayController.updatePing(offlineResult, prefs.displayMode, prefs.appFont)
            }
            return
        }

        val blockedSet = cachedBlockedPackages
        val fgPkg = foregroundTracker.getForegroundPackage(assumePermissionGranted = true)
        val shouldSuppress = fgPkg != null && fgPkg != packageName && fgPkg in blockedSet

        if (shouldSuppress) {
            if (!isSuppressedByBlockedApp) {
                isSuppressedByBlockedApp = true
                pausePingLoop()
                overlayController.hide()
                PingHistoryRepository.recordInterruption("Blocked App")
                lastNotifiedStatus = null
                notificationManager.notify(
                    NOTIFICATION_ID,
                    getOrCreateNotification("Overlay hidden in blocked app")
                )
            }
        } else {
            val wasSuppressed = isSuppressedByBlockedApp
            isSuppressedByBlockedApp = false
            overlayController.show()
            overlayController.updateTouchLock(prefs.lockOverlayPosition)
            lastResult?.let { overlayController.updatePing(it, prefs.displayMode, prefs.appFont) }
            if (isNetworkAvailable) {
                if (wasSuppressed || forceRestartIfActive || pingJob?.isActive != true) {
                    startPingLoop()
                }
            } else {
                pausePingLoop()
            }
        }

        if (appWatchJob?.isActive != true) {
            startAppWatcherLoop()
        }
    }

    private fun startAppWatcherLoop() {
        stopAppWatcherLoop()
        appWatchJob = serviceScope.launch {
            var ticksSinceRefresh = 0
            while (isActive && prefs.isServiceRunning && isDeviceInteractiveAndUnlocked) {
                if (ticksSinceRefresh >= WATCHER_CACHE_REFRESH_TICKS) {
                    refreshWatcherConfigCache()
                    ticksSinceRefresh = 0
                }
                if (!shouldWatchForegroundApps()) break

                val blockedSet = cachedBlockedPackages
                val fgPkg = foregroundTracker.getForegroundPackage(assumePermissionGranted = true)
                val shouldSuppress = fgPkg != null && fgPkg != packageName && fgPkg in blockedSet

                if (shouldSuppress && !isSuppressedByBlockedApp) {
                    isSuppressedByBlockedApp = true
                    pausePingLoop()
                    PingHistoryRepository.recordInterruption("Blocked App")
                    lastNotifiedStatus = null
                    withContext(Dispatchers.Main) {
                        if (isSuppressedByBlockedApp) {
                            overlayController.hide()
                            notificationManager.notify(
                                NOTIFICATION_ID,
                                getOrCreateNotification("Overlay hidden in blocked app")
                            )
                        }
                    }
                } else if (!shouldSuppress && isSuppressedByBlockedApp) {
                    isSuppressedByBlockedApp = false
                    PingHistoryRepository.recordInterruption("Resumed")
                    withContext(Dispatchers.Main) {
                        if (!isSuppressedByBlockedApp && prefs.isServiceRunning && isDeviceInteractiveAndUnlocked) {
                            overlayController.show()
                            overlayController.updateTouchLock(prefs.lockOverlayPosition)
                            lastResult?.let {
                                overlayController.updatePing(it, prefs.displayMode, prefs.appFont)
                            }
                            if (isNetworkAvailable) {
                                startPingLoop()
                            }
                        }
                    }
                }

                ticksSinceRefresh++
                delay(1000L)
            }
        }
    }

    private fun stopAppWatcherLoop() {
        appWatchJob?.cancel()
        appWatchJob = null
    }

    private fun pausePingLoop() {
        pingJob?.cancel()
        pingJob = null
    }

    private fun startPingLoop() {
        pausePingLoop()
        if (isSuppressedByBlockedApp || !isNetworkAvailable || !isDeviceInteractiveAndUnlocked) return

        val host = prefs.getActiveHost()
        val interval = effectiveIntervalMs()
        if (host != lastNotifiedHost && lastNotifiedHost.isNotEmpty()) {
            PingHistoryRepository.recordInterruption("Target: $host")
        }
        lastNotifiedHost = host
        lastEffectiveIntervalMs = interval

        pingJob = serviceScope.launch {
            PingEngine.stream(host, interval).collect { result ->
                if (!isActive || !prefs.isServiceRunning || isSuppressedByBlockedApp || !isNetworkAvailable) {
                    return@collect
                }

                lastResult = result
                PingHistoryRepository.recordPing(result)
                overlayController.updatePing(result, prefs.displayMode, prefs.appFont)
                throttledUpdateNotification(result)
            }
        }
    }

    private fun stopMonitoring() {
        prefs.isServiceRunning = false
        isSuppressedByBlockedApp = false
        PingHistoryRepository.setServiceRunning(false)
        PingHistoryRepository.recordInterruption("Stopped")
        stopAppWatcherLoop()
        pausePingLoop()
        overlayController.hide()

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun getOrCreateNotification(statusText: String): Notification {
        val builder = notificationBuilder ?: NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(R.drawable.ic_notification, getString(R.string.action_refresh), refreshPendingIntent)
            .addAction(R.drawable.ic_notification, getString(R.string.action_stop), stopPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .also { notificationBuilder = it }

        return builder.setContentText(statusText).build()
    }

    private fun throttledUpdateNotification(result: PingResult) {
        val status = result.statusForThresholds(prefs.greenThresholdMs, prefs.orangeThresholdMs)

        // Only update notification when latency status band or target host changes
        val statusChanged = status != lastNotifiedStatus
        val hostChanged = result.host != lastNotifiedHost

        if (statusChanged || hostChanged) {
            lastNotifiedStatus = status
            lastNotifiedHost = result.host

            val text = "${result.host}: ${result.formattedLatency(showMs = prefs.showMsUnit)} (${status.name})"
            notificationManager.notify(NOTIFICATION_ID, getOrCreateNotification(text))
        }
    }

    override fun onDestroy() {
        prefs.isServiceRunning = false
        isSuppressedByBlockedApp = false
        PingHistoryRepository.setServiceRunning(false)
        stopAppWatcherLoop()
        pausePingLoop()
        serviceScope.cancel()
        overlayController.hide()
        try {
            unregisterReceiver(systemStateReceiver)
        } catch (_: Exception) {}
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
