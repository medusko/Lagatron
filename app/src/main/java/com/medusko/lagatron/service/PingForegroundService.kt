package com.medusko.lagatron.service

import android.app.ActivityManager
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
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.medusko.lagatron.MainActivity
import com.medusko.lagatron.R
import com.medusko.lagatron.data.AppPreferences
import com.medusko.lagatron.data.PingHistoryRepository
import com.medusko.lagatron.data.PingPoint
import com.medusko.lagatron.model.LatencyStatus
import com.medusko.lagatron.model.OverlayConfig
import com.medusko.lagatron.model.PingResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList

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

        private const val EXTRA_CONFIG_BUNDLE = "extra_overlay_config"

        // Cross-process Messenger protocol (:overlay <-> MainActivity while UI is visible)
        const val MSG_REGISTER_CLIENT = 1
        const val MSG_UNREGISTER_CLIENT = 2
        const val MSG_SNAPSHOT_SYNC = 3
        const val MSG_COORDS_DRAGGED = 4

        fun start(context: Context, prefs: AppPreferences = AppPreferences(context)) {
            val intent = Intent(context, PingForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_CONFIG_BUNDLE, OverlayConfig.fromPreferences(prefs).toBundle())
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

        fun updateConfig(context: Context, prefs: AppPreferences = AppPreferences(context)) {
            val intent = Intent(context, PingForegroundService::class.java).apply {
                action = ACTION_UPDATE_CONFIG
                putExtra(EXTRA_CONFIG_BUNDLE, OverlayConfig.fromPreferences(prefs).toBundle())
            }
            context.startService(intent)
        }

        fun updatePosition(context: Context, x: Int, y: Int, isLandscape: Boolean? = null) {
            val intent = Intent(context, PingForegroundService::class.java).apply {
                action = ACTION_UPDATE_POSITION
                putExtra("x", x)
                putExtra("y", y)
                if (isLandscape != null) {
                    putExtra("is_landscape", isLandscape)
                }
            }
            context.startService(intent)
        }

        /**
         * Checks whether PingForegroundService (:overlay process) is actively running for this UID.
         */
        fun isServiceAlive(context: Context): Boolean {
            return try {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    ?: return AppPreferences.readCrossProcessServiceRunning(context)
                @Suppress("DEPRECATION")
                val services = am.getRunningServices(Int.MAX_VALUE)
                services.any { it.service.className == PingForegroundService::class.java.name }
            } catch (_: Exception) {
                AppPreferences.readCrossProcessServiceRunning(context)
            }
        }

        fun unpackSnapshotMessage(bundle: Bundle): Triple<Boolean, PingResult?, List<PingPoint>> {
            val running = bundle.getBoolean("running", false)
            val hasLatest = bundle.getBoolean("has_latest", false)
            val latest = if (hasLatest) {
                val hasLat = bundle.getBoolean("latest_has_lat", false)
                val lat = if (hasLat) bundle.getFloat("latest_lat") else null
                PingResult(
                    latencyMs = lat,
                    isSuccess = bundle.getBoolean("latest_ok", false),
                    host = bundle.getString("latest_host", "8.8.8.8")
                )
            } else {
                null
            }
            val latencies = bundle.getFloatArray("hist_lat") ?: FloatArray(0)
            val interrupts = bundle.getBooleanArray("hist_int") ?: BooleanArray(0)
            val labels = bundle.getStringArray("hist_lbl") ?: emptyArray()
            val count = minOf(latencies.size, interrupts.size, labels.size)
            val points = ArrayList<PingPoint>(count)
            for (i in 0 until count) {
                points.add(
                    PingPoint(
                        latencyMs = latencies[i],
                        isInterruption = interrupts[i],
                        label = labels[i] ?: ""
                    )
                )
            }
            return Triple(running, latest, points)
        }
    }

    @Volatile
    private lateinit var activeConfig: OverlayConfig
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
    private var isMonitoringActive: Boolean = false

    @Volatile
    private var isDeviceInteractiveAndUnlocked: Boolean = true

    @Volatile
    private var isNetworkAvailable: Boolean = true

    @Volatile
    private var isPowerSaveMode: Boolean = false

    @Volatile
    private var isSuppressedByBlockedApp: Boolean = false

    @Volatile
    private var cachedHasUsagePermission: Boolean = false

    private val uiClients = CopyOnWriteArrayList<Messenger>()

    private val incomingMessenger = Messenger(
        Handler(Looper.getMainLooper()) { msg ->
            when (msg.what) {
                MSG_REGISTER_CLIENT -> {
                    msg.replyTo?.let { client ->
                        if (!uiClients.contains(client)) {
                            uiClients.add(client)
                        }
                        sendSnapshotToClient(client)
                    }
                    true
                }
                MSG_UNREGISTER_CLIENT -> {
                    msg.replyTo?.let { uiClients.remove(it) }
                    true
                }
                else -> false
            }
        }
    )

    // Cached notification artifacts
    private var openAppPendingIntent: PendingIntent? = null
    private var stopPendingIntent: PendingIntent? = null
    private var refreshPendingIntent: PendingIntent? = null
    private var notificationBuilder: NotificationCompat.Builder? = null
    private var lastNotifiedStatus: LatencyStatus? = null
    private var lastNotifiedHost: String = ""
    private var lastEffectiveIntervalMs: Long = 1000L

    private fun buildSnapshotBundle(): Bundle {
        val historySnapshot = PingHistoryRepository.history.value
        val latest = PingHistoryRepository.latestPing.value
        val size = historySnapshot.size
        val latencies = FloatArray(size)
        val interrupts = BooleanArray(size)
        val labels = Array(size) { "" }
        for (i in 0 until size) {
            val pt = historySnapshot[i]
            latencies[i] = pt.latencyMs
            interrupts[i] = pt.isInterruption
            labels[i] = pt.label
        }
        return Bundle().apply {
            putBoolean("running", isMonitoringActive)
            putBoolean("has_latest", latest != null)
            if (latest != null) {
                putBoolean("latest_has_lat", latest.latencyMs != null)
                if (latest.latencyMs != null) {
                    putFloat("latest_lat", latest.latencyMs)
                }
                putBoolean("latest_ok", latest.isSuccess)
                putString("latest_host", latest.host)
            }
            putFloatArray("hist_lat", latencies)
            putBooleanArray("hist_int", interrupts)
            putStringArray("hist_lbl", labels)
        }
    }

    private fun sendSnapshotToClient(client: Messenger) {
        try {
            val msg = Message.obtain(null, MSG_SNAPSHOT_SYNC).apply {
                data = buildSnapshotBundle()
            }
            client.send(msg)
        } catch (_: Exception) {
            uiClients.remove(client)
        }
    }

    private fun broadcastSnapshotToClients() {
        if (uiClients.isEmpty()) return
        val bundle = buildSnapshotBundle()
        for (client in uiClients) {
            try {
                val msg = Message.obtain(null, MSG_SNAPSHOT_SYNC).apply {
                    data = bundle
                }
                client.send(msg)
            } catch (_: Exception) {
                uiClients.remove(client)
            }
        }
    }

    private fun broadcastDraggedCoordinates(isLandscape: Boolean, x: Int, y: Int) {
        if (uiClients.isEmpty()) return
        val bundle = Bundle().apply {
            putBoolean("is_landscape", isLandscape)
            putInt("x", x)
            putInt("y", y)
        }
        for (client in uiClients) {
            try {
                val msg = Message.obtain(null, MSG_COORDS_DRAGGED).apply {
                    data = bundle
                }
                client.send(msg)
            } catch (_: Exception) {
                uiClients.remove(client)
            }
        }
    }

    private fun recordPingAndNotifyUi(result: PingResult) {
        PingHistoryRepository.recordPing(result)
        broadcastSnapshotToClients()
    }

    private fun recordInterruptionAndNotifyUi(reason: String) {
        PingHistoryRepository.recordInterruption(reason)
        broadcastSnapshotToClients()
    }

    private fun refreshUsagePermissionCache() {
        cachedHasUsagePermission = if (activeConfig.blockAppsEnabled) {
            ForegroundAppDetector.hasUsageStatsPermission(this)
        } else {
            false
        }
    }

    private fun effectiveIntervalMs(): Long {
        val configured = activeConfig.intervalMs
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

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isDeviceInteractiveAndUnlocked = false
                    recordInterruptionAndNotifyUi("Screen Off")
                    stopAppWatcherLoop()
                    pausePingLoop()
                }
                Intent.ACTION_SCREEN_ON -> {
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
                        if (isMonitoringActive) {
                            recordInterruptionAndNotifyUi(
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
        refreshUsagePermissionCache()
        if (isMonitoringActive) {
            recordInterruptionAndNotifyUi(reason)
            syncBlockedAppsState(forceRestartIfActive = true)
        }
    }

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

        if (!isMonitoringActive) return

        serviceScope.launch(Dispatchers.Main) {
            if (!isMonitoringActive) return@launch
            if (!available) {
                pausePingLoop()
                recordInterruptionAndNotifyUi("No Network")
                val offlineResult = PingResult(
                    latencyMs = null,
                    isSuccess = false,
                    host = activeConfig.activeHost
                )
                lastResult = offlineResult
                if (!isSuppressedByBlockedApp) {
                    overlayController.updatePing(offlineResult, activeConfig.displayMode, activeConfig.appFont)
                }
                lastNotifiedStatus = null
                notificationManager.notify(
                    NOTIFICATION_ID,
                    getOrCreateNotification("Paused (Waiting for network...)")
                )
            } else {
                recordInterruptionAndNotifyUi("Network Restored")
                if (isDeviceInteractiveAndUnlocked && !isSuppressedByBlockedApp) {
                    startPingLoop()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val initialPrefs = AppPreferences(this).also { it.syncDraggedCoordinatesFromOverlay() }
        activeConfig = OverlayConfig.fromPreferences(initialPrefs)

        overlayController = OverlayController(
            context = this,
            configProvider = { activeConfig },
            onCoordinatesDragged = { isLand, x, y ->
                activeConfig = activeConfig.withCoordinates(isLand, x, y)
                broadcastDraggedCoordinates(isLand, x, y)
            }
        )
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
        intent?.getBundleExtra(EXTRA_CONFIG_BUNDLE)?.let { bundle ->
            OverlayConfig.fromBundle(bundle)?.let { activeConfig = it }
        }

        when (intent?.action) {
            ACTION_STOP -> {
                stopMonitoring()
            }
            ACTION_MANUAL_REFRESH -> {
                if (isMonitoringActive && !isSuppressedByBlockedApp) {
                    serviceScope.launch {
                        val host = activeConfig.activeHost
                        val result = if (queryHasActiveNetwork()) {
                            PingEngine.ping(host)
                        } else {
                            PingResult(latencyMs = null, isSuccess = false, host = host)
                        }
                        lastResult = result
                        recordPingAndNotifyUi(result)
                        overlayController.updatePing(result, activeConfig.displayMode, activeConfig.appFont)
                        throttledUpdateNotification(result)
                    }
                }
            }
            ACTION_UPDATE_POSITION -> {
                val isLand = if (intent.hasExtra("is_landscape")) {
                    intent.getBooleanExtra("is_landscape", false)
                } else {
                    overlayController.isCurrentlyLandscape()
                }
                val x = intent.getIntExtra("x", activeConfig.getX(isLand))
                val y = intent.getIntExtra("y", activeConfig.getY(isLand))
                activeConfig = activeConfig.withCoordinates(isLand, x, y)
                if (isLand == overlayController.isCurrentlyLandscape()) {
                    overlayController.setPosition(x, y)
                }
            }
            ACTION_UPDATE_CONFIG -> {
                refreshUsagePermissionCache()
                overlayController.updateTouchLock(activeConfig.lockOverlayPosition)
                overlayController.applyTypographyAndMode(activeConfig.displayMode, activeConfig.appFont)
                lastResult?.let {
                    overlayController.updatePing(it, activeConfig.displayMode, activeConfig.appFont)
                }
                if (isMonitoringActive) {
                    val hostOrIntervalChanged =
                        activeConfig.activeHost != lastNotifiedHost ||
                            effectiveIntervalMs() != lastEffectiveIntervalMs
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
        return activeConfig.blockAppsEnabled &&
            activeConfig.blockedPackages.isNotEmpty() &&
            cachedHasUsagePermission
    }

    private fun startMonitoring() {
        if (!Settings.canDrawOverlays(this)) {
            stopMonitoring()
            return
        }

        val initialNotification = getOrCreateNotification("Starting ping monitor (${activeConfig.activeHost})...")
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
            isMonitoringActive = false
            AppPreferences.writeCrossProcessServiceRunning(this, false)
            PingHistoryRepository.setServiceRunning(false)
            broadcastSnapshotToClients()
            stopSelf()
            return
        }

        isMonitoringActive = true
        AppPreferences.writeCrossProcessServiceRunning(this, true)
        isDeviceInteractiveAndUnlocked = queryInteractiveAndUnlocked()
        isNetworkAvailable = queryHasActiveNetwork()
        isPowerSaveMode = try {
            powerManager.isPowerSaveMode
        } catch (_: Exception) {
            false
        }
        isSuppressedByBlockedApp = false
        foregroundTracker.reset()
        refreshUsagePermissionCache()
        PingHistoryRepository.setServiceRunning(true)
        recordInterruptionAndNotifyUi("Started")

        if (isDeviceInteractiveAndUnlocked) {
            syncBlockedAppsState(forceRestartIfActive = true)
        } else {
            overlayController.show()
            overlayController.updateTouchLock(activeConfig.lockOverlayPosition)
        }
    }

    private fun syncBlockedAppsState(forceRestartIfActive: Boolean = false) {
        if (!isMonitoringActive || !isDeviceInteractiveAndUnlocked) return

        if (!shouldWatchForegroundApps()) {
            stopAppWatcherLoop()
            val wasSuppressed = isSuppressedByBlockedApp
            isSuppressedByBlockedApp = false
            overlayController.show()
            overlayController.updateTouchLock(activeConfig.lockOverlayPosition)
            lastResult?.let { overlayController.updatePing(it, activeConfig.displayMode, activeConfig.appFont) }
            if (isNetworkAvailable) {
                if (wasSuppressed || forceRestartIfActive || pingJob?.isActive != true) {
                    startPingLoop()
                }
            } else {
                pausePingLoop()
                val offlineResult = PingResult(latencyMs = null, isSuccess = false, host = activeConfig.activeHost)
                overlayController.updatePing(offlineResult, activeConfig.displayMode, activeConfig.appFont)
            }
            return
        }

        val blockedSet = activeConfig.blockedPackages
        val fgPkg = foregroundTracker.getForegroundPackage(assumePermissionGranted = true)
        val shouldSuppress = fgPkg != null && fgPkg != packageName && fgPkg in blockedSet

        if (shouldSuppress) {
            if (!isSuppressedByBlockedApp) {
                isSuppressedByBlockedApp = true
                pausePingLoop()
                overlayController.hide()
                recordInterruptionAndNotifyUi("Blocked App")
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
            overlayController.updateTouchLock(activeConfig.lockOverlayPosition)
            lastResult?.let { overlayController.updatePing(it, activeConfig.displayMode, activeConfig.appFont) }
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
            while (isActive && isMonitoringActive && isDeviceInteractiveAndUnlocked) {
                if (ticksSinceRefresh >= WATCHER_CACHE_REFRESH_TICKS) {
                    refreshUsagePermissionCache()
                    ticksSinceRefresh = 0
                }
                if (!shouldWatchForegroundApps()) break

                val blockedSet = activeConfig.blockedPackages
                val fgPkg = foregroundTracker.getForegroundPackage(assumePermissionGranted = true)
                val shouldSuppress = fgPkg != null && fgPkg != packageName && fgPkg in blockedSet

                if (shouldSuppress && !isSuppressedByBlockedApp) {
                    isSuppressedByBlockedApp = true
                    pausePingLoop()
                    recordInterruptionAndNotifyUi("Blocked App")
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
                    recordInterruptionAndNotifyUi("Resumed")
                    withContext(Dispatchers.Main) {
                        if (!isSuppressedByBlockedApp && isMonitoringActive && isDeviceInteractiveAndUnlocked) {
                            overlayController.show()
                            overlayController.updateTouchLock(activeConfig.lockOverlayPosition)
                            lastResult?.let {
                                overlayController.updatePing(it, activeConfig.displayMode, activeConfig.appFont)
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

        val host = activeConfig.activeHost
        val interval = effectiveIntervalMs()
        if (host != lastNotifiedHost && lastNotifiedHost.isNotEmpty()) {
            recordInterruptionAndNotifyUi("Target: $host")
        }
        lastNotifiedHost = host
        lastEffectiveIntervalMs = interval

        pingJob = serviceScope.launch {
            PingEngine.stream(host, interval).collect { result ->
                if (!isActive || !isMonitoringActive || isSuppressedByBlockedApp || !isNetworkAvailable) {
                    return@collect
                }

                lastResult = result
                recordPingAndNotifyUi(result)
                overlayController.updatePing(result, activeConfig.displayMode, activeConfig.appFont)
                throttledUpdateNotification(result)
            }
        }
    }

    private fun stopMonitoring() {
        isMonitoringActive = false
        isSuppressedByBlockedApp = false
        AppPreferences.writeCrossProcessServiceRunning(this, false)
        PingHistoryRepository.setServiceRunning(false)
        recordInterruptionAndNotifyUi("Stopped")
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
        val cfg = activeConfig
        val status = result.statusForThresholds(cfg.greenThresholdMs, cfg.orangeThresholdMs)

        val statusChanged = status != lastNotifiedStatus
        val hostChanged = result.host != lastNotifiedHost

        if (statusChanged || hostChanged) {
            lastNotifiedStatus = status
            lastNotifiedHost = result.host

            val text = "${result.host}: ${result.formattedLatency(showMs = cfg.showMsUnit)} (${status.name})"
            notificationManager.notify(NOTIFICATION_ID, getOrCreateNotification(text))
        }
    }

    override fun onDestroy() {
        isMonitoringActive = false
        isSuppressedByBlockedApp = false
        AppPreferences.writeCrossProcessServiceRunning(this, false)
        PingHistoryRepository.setServiceRunning(false)
        stopAppWatcherLoop()
        pausePingLoop()
        serviceScope.cancel()
        overlayController.hide()
        uiClients.clear()
        try {
            unregisterReceiver(systemStateReceiver)
        } catch (_: Exception) {}
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder = incomingMessenger.binder
}
