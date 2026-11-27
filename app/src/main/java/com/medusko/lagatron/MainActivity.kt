package com.medusko.lagatron

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.medusko.lagatron.data.AppPreferences
import com.medusko.lagatron.data.PingHistoryRepository
import com.medusko.lagatron.model.AppFont
import com.medusko.lagatron.model.DisplayMode
import com.medusko.lagatron.model.PresetServer
import com.medusko.lagatron.model.ThemeMode
import com.medusko.lagatron.service.ForegroundAppDetector
import com.medusko.lagatron.service.PingForegroundService
import com.medusko.lagatron.ui.MainScreen
import com.medusko.lagatron.ui.theme.LagatronTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var prefs: AppPreferences
    private var customHostDebounceJob: Job? = null
    private var configDebounceJob: Job? = null
    private var positionDebounceJob: Job? = null
    private var configPrefsDirty = false
    private var positionPrefsDirty = false

    private fun flushPendingConfigPrefs() {
        if (!configPrefsDirty) return
        configPrefsDirty = false
        prefs.fontSizeSp = fontSizeSp
        prefs.greenThresholdMs = greenThresholdMs
        prefs.orangeThresholdMs = orangeThresholdMs
    }

    private fun flushPendingPositionPrefs() {
        if (!positionPrefsDirty) return
        positionPrefsDirty = false
        prefs.setCoordinates(false, portraitX, portraitY)
        prefs.setCoordinates(true, landscapeX, landscapeY)
        prefs.setLastSavedCoordinates(false, lastSavedPortraitX, lastSavedPortraitY)
        prefs.setLastSavedCoordinates(true, lastSavedLandscapeX, lastSavedLandscapeY)
    }

    private fun debounceUpdateConfig() {
        configPrefsDirty = true
        configDebounceJob?.cancel()
        configDebounceJob = lifecycleScope.launch {
            delay(150L)
            flushPendingConfigPrefs()
            if (isRunning) {
                PingForegroundService.updateConfig(this@MainActivity)
            }
        }
    }

    private fun debounceUpdatePosition(x: Int, y: Int, updateServiceOverlay: Boolean) {
        positionPrefsDirty = true
        positionDebounceJob?.cancel()
        positionDebounceJob = lifecycleScope.launch {
            delay(65L)
            flushPendingPositionPrefs()
            if (updateServiceOverlay && isRunning) {
                PingForegroundService.updatePosition(this@MainActivity, x, y)
            }
        }
    }

    private var isRunning by mutableStateOf(false)
    private var isDarkMode by mutableStateOf(true)
    private var themeMode by mutableStateOf(ThemeMode.SYSTEM)
    private var selectedPreset by mutableStateOf(PresetServer.GOOGLE)
    private var customHost by mutableStateOf("")
    private var displayMode by mutableStateOf(DisplayMode.BOTH)
    private var selectedFont by mutableStateOf(AppFont.MONOSPACE)
    private var isBold by mutableStateOf(true)
    private var isItalic by mutableStateOf(false)
    private var hasShadow by mutableStateOf(false)
    private var showMsUnit by mutableStateOf(true)
    private var fontSizeSp by mutableFloatStateOf(11.5f)
    private var greenThresholdMs by mutableIntStateOf(10)
    private var orangeThresholdMs by mutableIntStateOf(100)
    private var startOnBoot by mutableStateOf(false)
    private var lockOverlayPosition by mutableStateOf(false)
    private var blockAppsEnabled by mutableStateOf(false)
    private var blockedPackages by mutableStateOf<Set<String>>(emptySet())
    private var hasUsageAccessPermission by mutableStateOf(false)
    private var intervalMs by mutableLongStateOf(1000L)
    private var portraitX by mutableIntStateOf(700)
    private var portraitY by mutableIntStateOf(30)
    private var landscapeX by mutableIntStateOf(2150)
    private var landscapeY by mutableIntStateOf(30)
    private var lastSavedPortraitX by mutableIntStateOf(700)
    private var lastSavedPortraitY by mutableIntStateOf(30)
    private var lastSavedLandscapeX by mutableIntStateOf(2150)
    private var lastSavedLandscapeY by mutableIntStateOf(30)
    private var isDeviceLandscape by mutableStateOf(false)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            checkOverlayAndStart()
        } else {
            Toast.makeText(this, "Notification permission is needed for the persistent monitor", Toast.LENGTH_LONG).show()
        }
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (Settings.canDrawOverlays(this)) {
            startOverlayService()
        } else {
            Toast.makeText(this, "Overlay permission is required to display over other apps", Toast.LENGTH_LONG).show()
        }
    }

    private val usageAccessPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        hasUsageAccessPermission = ForegroundAppDetector.hasUsageStatsPermission(this)
        if (isRunning) {
            PingForegroundService.updateConfig(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = AppPreferences(this)

        loadPreferences()
        updateOrientationState()

        setContent {
            val serviceRunning by PingHistoryRepository.isRunning.collectAsState()
            val pingHistory by PingHistoryRepository.history.collectAsState()
            val latestPing by PingHistoryRepository.latestPing.collectAsState()
            val pingStats by PingHistoryRepository.stats.collectAsState()

            LaunchedEffect(serviceRunning) {
                isRunning = serviceRunning
            }

            val systemInDark = isSystemInDarkTheme()
            val effectiveDark = when (themeMode) {
                ThemeMode.SYSTEM -> systemInDark
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }
            isDarkMode = effectiveDark

            SideEffect {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    @Suppress("DEPRECATION")
                    window.statusBarColor = if (effectiveDark) {
                        android.graphics.Color.parseColor("#15181E")
                    } else {
                        android.graphics.Color.parseColor("#F8F9FA")
                    }
                }
                WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !effectiveDark
            }

            LagatronTheme(darkTheme = effectiveDark) {
                MainScreen(
                    isRunning = isRunning,
                    isDarkMode = effectiveDark,
                    selectedTheme = themeMode,
                    selectedPreset = selectedPreset,
                    customHost = customHost,
                    displayMode = displayMode,
                    selectedFont = selectedFont,
                    isBold = isBold,
                    isItalic = isItalic,
                    hasShadow = hasShadow,
                    showMsUnit = showMsUnit,
                    fontSizeSp = fontSizeSp,
                    greenThresholdMs = greenThresholdMs,
                    orangeThresholdMs = orangeThresholdMs,
                    startOnBoot = startOnBoot,
                    lockOverlayPosition = lockOverlayPosition,
                    blockAppsEnabled = blockAppsEnabled,
                    blockedPackages = blockedPackages,
                    hasUsageAccessPermission = hasUsageAccessPermission,
                    portraitX = portraitX,
                    portraitY = portraitY,
                    landscapeX = landscapeX,
                    landscapeY = landscapeY,
                    lastSavedPortraitX = lastSavedPortraitX,
                    lastSavedPortraitY = lastSavedPortraitY,
                    lastSavedLandscapeX = lastSavedLandscapeX,
                    lastSavedLandscapeY = lastSavedLandscapeY,
                    isDeviceLandscape = isDeviceLandscape,
                    activeHost = prefs.getActiveHost(),
                    pingHistory = pingHistory,
                    latestPing = latestPing,
                    pingStats = pingStats,
                    onToggleTheme = {
                        val next = if (effectiveDark) ThemeMode.LIGHT else ThemeMode.DARK
                        themeMode = next
                        prefs.themeMode = next
                    },
                    onThemeSelected = { newTheme ->
                        themeMode = newTheme
                        prefs.themeMode = newTheme
                    },
                    onPresetSelected = { preset ->
                        customHostDebounceJob?.cancel()
                        selectedPreset = preset
                        prefs.selectedPreset = preset
                        com.medusko.lagatron.data.PingHistoryRepository.recordInterruption("Target: ${preset.title}")
                        if (isRunning) {
                            PingForegroundService.updateConfig(this)
                        }
                    },
                    onCustomHostChanged = { host ->
                        customHost = host
                        prefs.customHost = host
                        customHostDebounceJob?.cancel()
                        customHostDebounceJob = lifecycleScope.launch {
                            delay(500L)
                            val active = prefs.getActiveHost()
                            com.medusko.lagatron.data.PingHistoryRepository.recordInterruption("Target: $active")
                            if (isRunning) {
                                PingForegroundService.updateConfig(this@MainActivity)
                            }
                        }
                    },
                    onModeSelected = { mode ->
                        displayMode = mode
                        prefs.displayMode = mode
                        if (isRunning) {
                            PingForegroundService.updateConfig(this)
                        }
                    },
                    onFontSelected = { font ->
                        selectedFont = font
                        prefs.appFont = font
                        if (isRunning) {
                            PingForegroundService.updateConfig(this)
                        }
                    },
                    onBoldToggled = { bold ->
                        isBold = bold
                        prefs.isBold = bold
                        if (isRunning) {
                            PingForegroundService.updateConfig(this)
                        }
                    },
                    onItalicToggled = { italic ->
                        isItalic = italic
                        prefs.isItalic = italic
                        if (isRunning) {
                            PingForegroundService.updateConfig(this)
                        }
                    },
                    onShadowToggled = { shadow ->
                        hasShadow = shadow
                        prefs.hasTextShadow = shadow
                        if (isRunning) {
                            PingForegroundService.updateConfig(this)
                        }
                    },
                    onShowMsToggled = { showMs ->
                        showMsUnit = showMs
                        prefs.showMsUnit = showMs
                        if (isRunning) {
                            PingForegroundService.updateConfig(this)
                        }
                    },
                    onFontSizeChanged = { size ->
                        fontSizeSp = size
                        debounceUpdateConfig()
                    },
                    onThresholdsChanged = { greenMs, orangeMs ->
                        greenThresholdMs = greenMs
                        orangeThresholdMs = orangeMs
                        debounceUpdateConfig()
                    },
                    onStartOnBootToggled = { boot ->
                        startOnBoot = boot
                        prefs.startOnBoot = boot
                    },
                    onLockOverlayPositionToggled = { locked ->
                        lockOverlayPosition = locked
                        prefs.lockOverlayPosition = locked
                        if (isRunning) {
                            PingForegroundService.updateConfig(this)
                        }
                    },
                    onBlockAppsEnabledToggled = { enabled ->
                        blockAppsEnabled = enabled
                        prefs.blockAppsEnabled = enabled
                        hasUsageAccessPermission = ForegroundAppDetector.hasUsageStatsPermission(this)
                        if (isRunning) {
                            PingForegroundService.updateConfig(this)
                        }
                    },
                    onBlockedPackagesChanged = { updated ->
                        blockedPackages = updated
                        prefs.blockedPackages = updated
                        if (isRunning) {
                            PingForegroundService.updateConfig(this)
                        }
                    },
                    onRequestUsageAccess = {
                        openUsageAccessSettings()
                    },
                    onPositionChanged = { isLandscape, newX, newY, isUserManual ->
                        if (isLandscape) {
                            landscapeX = newX
                            landscapeY = newY
                            if (isUserManual) {
                                lastSavedLandscapeX = newX
                                lastSavedLandscapeY = newY
                            }
                        } else {
                            portraitX = newX
                            portraitY = newY
                            if (isUserManual) {
                                lastSavedPortraitX = newX
                                lastSavedPortraitY = newY
                            }
                        }

                        val currentIsLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                        debounceUpdatePosition(newX, newY, updateServiceOverlay = (currentIsLandscape == isLandscape))
                    },
                    onSwitchOrientation = { toLandscape ->
                        requestedOrientation = if (toLandscape) {
                            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        }
                        isDeviceLandscape = toLandscape
                    },
                    intervalMs = intervalMs,
                    onIntervalChanged = { ms ->
                        intervalMs = ms
                        prefs.intervalMs = ms
                        if (isRunning) {
                            PingForegroundService.updateConfig(this)
                        }
                    },
                    onToggleService = {
                        if (isRunning) {
                            stopOverlayService()
                        } else {
                            requestPermissionsAndStart()
                        }
                    },
                    onManualRefresh = {
                        if (isRunning) {
                            PingForegroundService.manualRefresh(this)
                        }
                    }
                )
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateOrientationState()
    }

    override fun onPause() {
        flushPendingConfigPrefs()
        flushPendingPositionPrefs()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        val prevUsageAccess = hasUsageAccessPermission
        loadPreferences()
        updateOrientationState()
        if (hasUsageAccessPermission != prevUsageAccess && isRunning) {
            PingForegroundService.updateConfig(this)
        }
    }

    private fun updateOrientationState() {
        isDeviceLandscape = (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }

    private fun loadPreferences() {
        selectedPreset = prefs.selectedPreset
        customHost = prefs.customHost
        displayMode = prefs.displayMode
        selectedFont = prefs.appFont
        isBold = prefs.isBold
        isItalic = prefs.isItalic
        hasShadow = prefs.hasTextShadow
        showMsUnit = prefs.showMsUnit
        fontSizeSp = prefs.fontSizeSp
        greenThresholdMs = prefs.greenThresholdMs
        orangeThresholdMs = prefs.orangeThresholdMs
        startOnBoot = prefs.startOnBoot
        lockOverlayPosition = prefs.lockOverlayPosition
        blockAppsEnabled = prefs.blockAppsEnabled
        blockedPackages = prefs.blockedPackages
        hasUsageAccessPermission = ForegroundAppDetector.hasUsageStatsPermission(this)
        intervalMs = prefs.intervalMs
        val actuallyRunning = PingHistoryRepository.isRunning.value
        if (prefs.isServiceRunning != actuallyRunning) {
            prefs.isServiceRunning = actuallyRunning
        }
        isRunning = actuallyRunning
        portraitX = prefs.overlayX
        portraitY = prefs.overlayY
        landscapeX = prefs.landscapeX
        landscapeY = prefs.landscapeY
        lastSavedPortraitX = prefs.lastSavedPortraitX
        lastSavedPortraitY = prefs.lastSavedPortraitY
        lastSavedLandscapeX = prefs.lastSavedLandscapeX
        lastSavedLandscapeY = prefs.lastSavedLandscapeY
        themeMode = prefs.themeMode
    }

    private fun requestPermissionsAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasNotificationPermission = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasNotificationPermission) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }

        checkOverlayAndStart()
    }

    private fun checkOverlayAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Please enable 'Allow display over other apps' for Lagatron",
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
            return
        }

        startOverlayService()
    }

    private fun openUsageAccessSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_USAGE_ACCESS_SETTINGS,
                Uri.parse("package:$packageName")
            )
            usageAccessPermissionLauncher.launch(intent)
        } catch (_: Exception) {
            try {
                usageAccessPermissionLauncher.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Unable to open Usage Access settings", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun startOverlayService() {
        PingForegroundService.start(this)
        isRunning = true
        prefs.isServiceRunning = true
        PingHistoryRepository.setServiceRunning(true)
    }

    private fun stopOverlayService() {
        PingForegroundService.stop(this)
        isRunning = false
        prefs.isServiceRunning = false
        PingHistoryRepository.setServiceRunning(false)
    }
}
