package com.medusko.lagatron.model

import android.os.Bundle
import com.medusko.lagatron.data.AppPreferences

data class OverlayConfig(
    val activeHost: String,
    val intervalMs: Long,
    val displayMode: DisplayMode,
    val appFont: AppFont,
    val isBold: Boolean,
    val isItalic: Boolean,
    val hasTextShadow: Boolean,
    val showMsUnit: Boolean,
    val fontSizeSp: Float,
    val greenThresholdMs: Int,
    val orangeThresholdMs: Int,
    val lockOverlayPosition: Boolean,
    val blockAppsEnabled: Boolean,
    val blockedPackages: Set<String>,
    val portraitX: Int,
    val portraitY: Int,
    val landscapeX: Int,
    val landscapeY: Int
) {
    fun getX(isLandscape: Boolean): Int = if (isLandscape) landscapeX else portraitX
    fun getY(isLandscape: Boolean): Int = if (isLandscape) landscapeY else portraitY

    fun withCoordinates(isLandscape: Boolean, x: Int, y: Int): OverlayConfig {
        return if (isLandscape) {
            copy(landscapeX = x, landscapeY = y)
        } else {
            copy(portraitX = x, portraitY = y)
        }
    }

    fun toBundle(): Bundle = Bundle().apply {
        putString(EXTRA_ACTIVE_HOST, activeHost)
        putLong(EXTRA_INTERVAL_MS, intervalMs)
        putString(EXTRA_DISPLAY_MODE, displayMode.name)
        putString(EXTRA_APP_FONT, appFont.name)
        putBoolean(EXTRA_IS_BOLD, isBold)
        putBoolean(EXTRA_IS_ITALIC, isItalic)
        putBoolean(EXTRA_HAS_SHADOW, hasTextShadow)
        putBoolean(EXTRA_SHOW_MS_UNIT, showMsUnit)
        putFloat(EXTRA_FONT_SIZE_SP, fontSizeSp)
        putInt(EXTRA_GREEN_THRESHOLD_MS, greenThresholdMs)
        putInt(EXTRA_ORANGE_THRESHOLD_MS, orangeThresholdMs)
        putBoolean(EXTRA_LOCK_POSITION, lockOverlayPosition)
        putBoolean(EXTRA_BLOCK_APPS_ENABLED, blockAppsEnabled)
        putStringArray(EXTRA_BLOCKED_PACKAGES, blockedPackages.toTypedArray())
        putInt(EXTRA_PORTRAIT_X, portraitX)
        putInt(EXTRA_PORTRAIT_Y, portraitY)
        putInt(EXTRA_LANDSCAPE_X, landscapeX)
        putInt(EXTRA_LANDSCAPE_Y, landscapeY)
    }

    companion object {
        private const val EXTRA_ACTIVE_HOST = "cfg_active_host"
        private const val EXTRA_INTERVAL_MS = "cfg_interval_ms"
        private const val EXTRA_DISPLAY_MODE = "cfg_display_mode"
        private const val EXTRA_APP_FONT = "cfg_app_font"
        private const val EXTRA_IS_BOLD = "cfg_is_bold"
        private const val EXTRA_IS_ITALIC = "cfg_is_italic"
        private const val EXTRA_HAS_SHADOW = "cfg_has_shadow"
        private const val EXTRA_SHOW_MS_UNIT = "cfg_show_ms_unit"
        private const val EXTRA_FONT_SIZE_SP = "cfg_font_size_sp"
        private const val EXTRA_GREEN_THRESHOLD_MS = "cfg_green_threshold_ms"
        private const val EXTRA_ORANGE_THRESHOLD_MS = "cfg_orange_threshold_ms"
        private const val EXTRA_LOCK_POSITION = "cfg_lock_position"
        private const val EXTRA_BLOCK_APPS_ENABLED = "cfg_block_apps_enabled"
        private const val EXTRA_BLOCKED_PACKAGES = "cfg_blocked_packages"
        private const val EXTRA_PORTRAIT_X = "cfg_portrait_x"
        private const val EXTRA_PORTRAIT_Y = "cfg_portrait_y"
        private const val EXTRA_LANDSCAPE_X = "cfg_landscape_x"
        private const val EXTRA_LANDSCAPE_Y = "cfg_landscape_y"

        fun fromPreferences(prefs: AppPreferences): OverlayConfig {
            return OverlayConfig(
                activeHost = prefs.getActiveHost(),
                intervalMs = prefs.intervalMs,
                displayMode = prefs.displayMode,
                appFont = prefs.appFont,
                isBold = prefs.isBold,
                isItalic = prefs.isItalic,
                hasTextShadow = prefs.hasTextShadow,
                showMsUnit = prefs.showMsUnit,
                fontSizeSp = prefs.fontSizeSp,
                greenThresholdMs = prefs.greenThresholdMs,
                orangeThresholdMs = prefs.orangeThresholdMs,
                lockOverlayPosition = prefs.lockOverlayPosition,
                blockAppsEnabled = prefs.blockAppsEnabled,
                blockedPackages = prefs.blockedPackages,
                portraitX = prefs.overlayX,
                portraitY = prefs.overlayY,
                landscapeX = prefs.landscapeX,
                landscapeY = prefs.landscapeY
            )
        }

        fun fromBundle(bundle: Bundle?): OverlayConfig? {
            if (bundle == null || !bundle.containsKey(EXTRA_ACTIVE_HOST)) return null
            val modeName = bundle.getString(EXTRA_DISPLAY_MODE)
            val displayMode = try {
                if (modeName != null) DisplayMode.valueOf(modeName) else DisplayMode.BOTH
            } catch (_: Exception) {
                DisplayMode.BOTH
            }
            val fontName = bundle.getString(EXTRA_APP_FONT)
            val appFont = try {
                if (fontName != null) AppFont.valueOf(fontName) else AppFont.MONOSPACE
            } catch (_: Exception) {
                AppFont.MONOSPACE
            }
            return OverlayConfig(
                activeHost = AppPreferences.sanitizeHost(bundle.getString(EXTRA_ACTIVE_HOST, "8.8.8.8")),
                intervalMs = bundle.getLong(EXTRA_INTERVAL_MS, 1000L).coerceAtLeast(250L),
                displayMode = displayMode,
                appFont = appFont,
                isBold = bundle.getBoolean(EXTRA_IS_BOLD, true),
                isItalic = bundle.getBoolean(EXTRA_IS_ITALIC, false),
                hasTextShadow = bundle.getBoolean(EXTRA_HAS_SHADOW, false),
                showMsUnit = bundle.getBoolean(EXTRA_SHOW_MS_UNIT, true),
                fontSizeSp = bundle.getFloat(EXTRA_FONT_SIZE_SP, 11.5f),
                greenThresholdMs = bundle.getInt(EXTRA_GREEN_THRESHOLD_MS, 10).coerceIn(1, 500),
                orangeThresholdMs = bundle.getInt(EXTRA_ORANGE_THRESHOLD_MS, 100).coerceIn(2, 1000),
                lockOverlayPosition = bundle.getBoolean(EXTRA_LOCK_POSITION, false),
                blockAppsEnabled = bundle.getBoolean(EXTRA_BLOCK_APPS_ENABLED, false),
                blockedPackages = bundle.getStringArray(EXTRA_BLOCKED_PACKAGES)?.toSet() ?: emptySet(),
                portraitX = bundle.getInt(EXTRA_PORTRAIT_X, 700),
                portraitY = bundle.getInt(EXTRA_PORTRAIT_Y, 30),
                landscapeX = bundle.getInt(EXTRA_LANDSCAPE_X, 2150),
                landscapeY = bundle.getInt(EXTRA_LANDSCAPE_Y, 30)
            )
        }
    }
}
