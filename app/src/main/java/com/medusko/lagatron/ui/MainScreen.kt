package com.medusko.lagatron.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.medusko.lagatron.BuildConfig
import com.medusko.lagatron.LagatronApp
import com.medusko.lagatron.R
import com.medusko.lagatron.data.PingHistoryRepository
import com.medusko.lagatron.model.AppFont
import com.medusko.lagatron.model.DisplayMode
import com.medusko.lagatron.model.PresetServer
import com.medusko.lagatron.model.ThemeMode
import com.medusko.lagatron.ui.components.BlockedAppsCard
import com.medusko.lagatron.ui.components.DisplayModeSelector
import com.medusko.lagatron.ui.components.OverlayPreview
import com.medusko.lagatron.ui.components.PingGraphCard
import com.medusko.lagatron.ui.components.PositionAdjuster
import com.medusko.lagatron.ui.components.TargetSelector
import com.medusko.lagatron.ui.components.ThemeModeSelector
import com.medusko.lagatron.ui.theme.PingGreen
import com.medusko.lagatron.ui.theme.PingRed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    isRunning: Boolean,
    isDarkMode: Boolean,
    selectedTheme: ThemeMode = ThemeMode.SYSTEM,
    selectedPreset: PresetServer,
    customHost: String,
    displayMode: DisplayMode,
    selectedFont: AppFont,
    isBold: Boolean,
    isItalic: Boolean,
    hasShadow: Boolean,
    showMsUnit: Boolean,
    fontSizeSp: Float,
    greenThresholdMs: Int,
    orangeThresholdMs: Int,
    startOnBoot: Boolean,
    lockOverlayPosition: Boolean = false,
    blockAppsEnabled: Boolean = false,
    blockedPackages: Set<String> = emptySet(),
    hasUsageAccessPermission: Boolean = false,
    portraitX: Int,
    portraitY: Int,
    landscapeX: Int,
    landscapeY: Int,
    lastSavedPortraitX: Int = portraitX,
    lastSavedPortraitY: Int = portraitY,
    lastSavedLandscapeX: Int = landscapeX,
    lastSavedLandscapeY: Int = landscapeY,
    isDeviceLandscape: Boolean,
    activeHost: String,
    onToggleTheme: () -> Unit,
    onThemeSelected: (ThemeMode) -> Unit = {},
    onPresetSelected: (PresetServer) -> Unit,
    onCustomHostChanged: (String) -> Unit,
    onModeSelected: (DisplayMode) -> Unit,
    onFontSelected: (AppFont) -> Unit,
    onBoldToggled: (Boolean) -> Unit,
    onItalicToggled: (Boolean) -> Unit,
    onShadowToggled: (Boolean) -> Unit,
    onShowMsToggled: (Boolean) -> Unit,
    onFontSizeChanged: (Float) -> Unit,
    onThresholdsChanged: (greenMs: Int, orangeMs: Int) -> Unit,
    onStartOnBootToggled: (Boolean) -> Unit,
    onLockOverlayPositionToggled: (Boolean) -> Unit = {},
    onBlockAppsEnabledToggled: (Boolean) -> Unit = {},
    onBlockedPackagesChanged: (Set<String>) -> Unit = {},
    onRequestUsageAccess: () -> Unit = {},
    onPositionChanged: (isLandscape: Boolean, newX: Int, newY: Int, isUserManual: Boolean) -> Unit,
    onSwitchOrientation: (toLandscape: Boolean) -> Unit,
    intervalMs: Long = 1000L,
    onIntervalChanged: (Long) -> Unit = {},
    onManualRefresh: () -> Unit = {},
    onToggleService: () -> Unit
) {
    var showAboutDialog by remember { mutableStateOf(false) }

    if (showAboutDialog) {
        AboutLagatronDialog(
            isRunning = isRunning,
            activeHost = activeHost,
            pingIntervalMs = intervalMs,
            onDismiss = { showAboutDialog = false }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Lagatron",
                                fontWeight = FontWeight.Black,
                                fontSize = 22.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = if (isRunning) PingGreen.copy(alpha = 0.15f) else PingRed.copy(alpha = 0.15f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isRunning) PingGreen else PingRed
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(if (isRunning) PingGreen else PingRed)
                                    )
                                    Text(
                                        text = if (isRunning) "ACTIVE" else "STOPPED",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isRunning) PingGreen else PingRed
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { showAboutDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = "About Lagatron",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        val nextTheme = selectedTheme.nextQuickToggle(isDarkMode)
                        val toggleIcon = when (nextTheme) {
                            ThemeMode.OLED -> Icons.Default.Contrast
                            ThemeMode.LIGHT -> Icons.Default.LightMode
                            ThemeMode.DARK, ThemeMode.SYSTEM -> Icons.Default.DarkMode
                        }
                        IconButton(onClick = onToggleTheme) {
                            Icon(
                                imageVector = toggleIcon,
                                contentDescription = "Switch to ${nextTheme.title} Theme",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (BuildConfig.SHOW_ADS) {
                    AdBannerView()
                }
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onToggleService,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isRunning) PingRed else MaterialTheme.colorScheme.primary,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        Icon(
                            imageVector = if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isRunning) "Stop Overlay" else "Start Overlay ($activeHost)",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            }
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                TargetSelector(
                    selectedPreset = selectedPreset,
                    customHost = customHost,
                    intervalMs = intervalMs,
                    onPresetSelected = onPresetSelected,
                    onCustomHostChanged = onCustomHostChanged,
                    onIntervalChanged = onIntervalChanged
                )
            }

            // Real-time Ping Latency Graph (isolated recomposition scope)
            item {
                LivePingGraphSection(
                    isRunning = isRunning,
                    showMsUnit = showMsUnit,
                    greenThresholdMs = greenThresholdMs,
                    orangeThresholdMs = orangeThresholdMs
                )
            }

            item {
                DisplayModeSelector(
                    selectedMode = displayMode,
                    selectedFont = selectedFont,
                    isBold = isBold,
                    isItalic = isItalic,
                    hasShadow = hasShadow,
                    showMsUnit = showMsUnit,
                    fontSizeSp = fontSizeSp,
                    greenThresholdMs = greenThresholdMs,
                    orangeThresholdMs = orangeThresholdMs,
                    onModeSelected = onModeSelected,
                    onFontSelected = onFontSelected,
                    onBoldToggled = onBoldToggled,
                    onItalicToggled = onItalicToggled,
                    onShadowToggled = onShadowToggled,
                    onShowMsToggled = onShowMsToggled,
                    onFontSizeChanged = onFontSizeChanged,
                    onThresholdsChanged = onThresholdsChanged
                )
            }

            item {
                OverlayPreview(
                    displayMode = displayMode,
                    font = selectedFont,
                    isBold = isBold,
                    isItalic = isItalic,
                    hasShadow = hasShadow,
                    showMsUnit = showMsUnit,
                    fontSizeSp = fontSizeSp,
                    greenThresholdMs = greenThresholdMs,
                    orangeThresholdMs = orangeThresholdMs
                )
            }

            item {
                ThemeModeSelector(
                    selectedTheme = selectedTheme,
                    onThemeSelected = onThemeSelected
                )
            }

            item {
                PositionAdjuster(
                    portraitX = portraitX,
                    portraitY = portraitY,
                    landscapeX = landscapeX,
                    landscapeY = landscapeY,
                    lastSavedPortraitX = lastSavedPortraitX,
                    lastSavedPortraitY = lastSavedPortraitY,
                    lastSavedLandscapeX = lastSavedLandscapeX,
                    lastSavedLandscapeY = lastSavedLandscapeY,
                    isDeviceLandscape = isDeviceLandscape,
                    onPositionChanged = onPositionChanged,
                    onSwitchOrientation = onSwitchOrientation
                )
            }

            // Orientation & Status Bar Memory Info Card (positioned at the bottom of Overlay Position section)
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "Orientation & Status Bar Memory",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Lagatron remembers independent screen coordinates for portrait and landscape modes. As you rotate your device, the overlay automatically snaps to your configured position for that orientation.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 16.sp,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                }
            }

            // Lock Overlay Position (Touch Pass-Through) Setting Card
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Lock Overlay Position",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Pass touches through the overlay to prevent accidental drags in games and system dialogs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }

                        Switch(
                            checked = lockOverlayPosition,
                            onCheckedChange = onLockOverlayPositionToggled,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.primary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                            )
                        )
                    }
                }
            }

            // Block Overlay in Selected Apps Setting Card
            item {
                BlockedAppsCard(
                    blockAppsEnabled = blockAppsEnabled,
                    blockedPackages = blockedPackages,
                    hasUsageAccessPermission = hasUsageAccessPermission,
                    onBlockAppsEnabledToggled = onBlockAppsEnabledToggled,
                    onBlockedPackagesChanged = onBlockedPackagesChanged,
                    onRequestUsageAccess = onRequestUsageAccess
                )
            }

            // Start on Boot Setting Card
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Start on Boot",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Automatically resume floating overlay when your phone boots",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }

                        Switch(
                            checked = startOnBoot,
                            onCheckedChange = onStartOnBootToggled,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.primary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LivePingGraphSection(
    isRunning: Boolean,
    showMsUnit: Boolean,
    greenThresholdMs: Int,
    orangeThresholdMs: Int
) {
    val pingHistory by PingHistoryRepository.history.collectAsState()
    val latestPing by PingHistoryRepository.latestPing.collectAsState()
    val pingStats by PingHistoryRepository.stats.collectAsState()

    PingGraphCard(
        history = pingHistory,
        latestPing = latestPing,
        isRunning = isRunning,
        showMsUnit = showMsUnit,
        greenThresholdMs = greenThresholdMs,
        orangeThresholdMs = orangeThresholdMs,
        stats = pingStats
    )
}

@Composable
private fun AboutLagatronDialog(
    isRunning: Boolean,
    activeHost: String,
    pingIntervalMs: Long = 1000L,
    onDismiss: () -> Unit
) {
    val uriHandler = LocalUriHandler.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.86f),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                // Top Header Row: Icon + Title + Close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "About Lagatron",
                            fontWeight = FontWeight.Black,
                            fontSize = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Scrollable Content
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // 1. HERO IDENTITY CARD
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Image(
                                    painter = painterResource(id = R.mipmap.ic_launcher),
                                    contentDescription = "App Icon",
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                )

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Lagatron",
                                        fontWeight = FontWeight.Black,
                                        fontSize = 16.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Subprocess ICMP & TCP Network Latency HUD",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Column(horizontalAlignment = Alignment.End) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                                    ) {
                                        Text(
                                            text = "v${BuildConfig.VERSION_NAME}",
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                        )
                                    }
                                    Text(
                                        text = "Build ${BuildConfig.VERSION_CODE}",
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 9.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                            )

                            // Quick Diagnostic Status Bar
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(if (isRunning) PingGreen else PingRed)
                                    )
                                    Text(
                                        text = if (isRunning) "Engine Active ($activeHost)" else "Engine Stopped",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isRunning) PingGreen else PingRed
                                    )
                                }

                                Text(
                                    text = "Interval: ${pingIntervalMs / 1000f}s",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Text(
                                    text = "Subprocess ICMP",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // 2. ARCHITECTURE & TELEMETRY ENGINE
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "ZERO-OVERHEAD TELEMETRY",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.primary,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = "Lagatron is an ultra-lightweight mobile telemetry HUD engineered to provide continuous, real-time round-trip latency visibility for network engineers, gamers, and mobile power users.\n\nRuns as an unobtrusive Android foreground service with a persistent floating HUD that stays visible above full-screen games, streaming video, and benchmarks.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 17.sp
                        )
                    }

                    // Feature highlights container
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AboutFeatureItem(
                                title = "Native Subprocess Streaming",
                                description = "Executes /system/bin/ping asynchronously with low-overhead line-buffered parsing and sub-millisecond precision."
                            )
                            AboutFeatureItem(
                                title = "Always-on-Top Floating HUD",
                                description = "SYSTEM_ALERT_WINDOW overlay with real-time X/Y dragging and separate orientation coordinates for portrait & landscape."
                            )
                            AboutFeatureItem(
                                title = "Adaptive Latency Thresholds",
                                description = "Dynamic color-coding (<50ms optimal green, 50-100ms moderate amber, >100ms degraded red) to surface network jitter immediately."
                            )
                            AboutFeatureItem(
                                title = "Custom Typography & Display Modes",
                                description = "4 distinct telemetry display modes (RTT, Jitter, Both, Minimal) paired with customizable Poppins fonts and shadows."
                            )
                            AboutFeatureItem(
                                title = "Zero-Waste Power Management",
                                description = "Optimized background coroutine execution with automated CPU wake-lock conservation and minimal battery consumption."
                            )
                        }
                    }

                    // 3. RELEASE NOTES & WHAT'S NEW
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "RELEASE NOTES & WHAT'S NEW",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.primary,
                            letterSpacing = 0.8.sp
                        )

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = "• v1.2.0: New Dark OLED pure #000000 theme for AMOLED power savings",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "• Per-app overlay blocklist & touch pass-through position lock",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "• Lean :overlay service process cutting background RAM by 82% (24.5 MB PSS)",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "• Automatic ICMP-to-TCP fallback, offline pause & Battery Saver gating",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "• System, Dark, Dark OLED, and Light themes with 8sp to 50sp font scaling",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "• Full Android & macOS v1.2.0 feature, telemetry, and battery parity",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // 4. LINKS & RESOURCES
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "LINKS & RESOURCES",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.primary,
                            letterSpacing = 0.8.sp
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AboutResourceLink(
                                text = "Changelog ↗",
                                modifier = Modifier.weight(1f)
                            ) {
                                uriHandler.openUri("https://github.com/medusko/Lagatron/blob/main/CHANGELOG.md")
                            }
                            AboutResourceLink(
                                text = "Releases ↗",
                                modifier = Modifier.weight(1f)
                            ) {
                                uriHandler.openUri("https://github.com/medusko/Lagatron/releases")
                            }
                            AboutResourceLink(
                                text = "Source ↗",
                                modifier = Modifier.weight(1f)
                            ) {
                                uriHandler.openUri("https://github.com/medusko/Lagatron")
                            }
                            AboutResourceLink(
                                text = "Sponsor ☕ ↗",
                                modifier = Modifier.weight(1.1f)
                            ) {
                                uriHandler.openUri("https://github.com/sponsors/Zlatty")
                            }
                        }

                        // Contact Details Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outline,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Website:",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(64.dp)
                                )
                                Text(
                                    text = "medusko.com",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable {
                                        uriHandler.openUri("https://medusko.com")
                                    }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Support:",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(64.dp)
                                )
                                Text(
                                    text = "support@medusko.com",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable {
                                        uriHandler.openUri("mailto:support@medusko.com")
                                    }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Social:",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(64.dp)
                                )
                                Text(
                                    text = "@meduskodev",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable {
                                        uriHandler.openUri("https://twitter.com/meduskodev")
                                    }
                                )
                                Text(
                                    text = " (on Twitter)",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // 5. FOOTER
                    Text(
                        text = "Lagatron v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) • Production • Built for Android 15 / Pixel • Designed & Engineered by Medusko",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Bottom Action Button
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.primary
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Text("Close", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun AboutFeatureItem(
    title: String,
    description: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "• $title",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = description,
            fontSize = 10.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 14.5.sp
        )
    }
}

@Composable
private fun AboutResourceLink(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        onClick = onClick
    ) {
        Box(
            modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1
            )
        }
    }
}

@Composable
fun AdBannerView(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var adsReady by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        LagatronApp.ensureMobileAdsInitialized(context) {
            adsReady = true
        }
    }

    if (!adsReady) return

    val adView = remember(context) {
        com.google.android.gms.ads.AdView(context).apply {
            setAdSize(com.google.android.gms.ads.AdSize.BANNER)
            // Google's official Test Ad Unit ID for banners
            adUnitId = "ca-app-pub-3940256099942544/6300978111"
            loadAd(com.google.android.gms.ads.AdRequest.Builder().build())
        }
    }

    DisposableEffect(lifecycleOwner, adView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> adView.resume()
                Lifecycle.Event.ON_PAUSE -> adView.pause()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            adView.destroy()
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { adView }
        )
    }
}
