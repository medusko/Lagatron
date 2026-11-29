package com.medusko.lagatron.service

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Immutable
data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val icon: ImageBitmap?
)

object ForegroundAppDetector {

    fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    suspend fun loadLaunchableApps(context: Context): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val selfBasePkg = selfPkg.removeSuffix(".debug")

        val intents = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        )

        val resolveInfos = intents.flatMap { intent ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        }

        val seenPackages = HashSet<String>()
        val apps = ArrayList<InstalledAppInfo>(resolveInfos.size)

        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == selfPkg || pkg == selfBasePkg || !seenPackages.add(pkg)) continue

            val label = try {
                info.loadLabel(pm).toString().trim().ifEmpty { pkg }
            } catch (_: Exception) {
                pkg
            }

            val iconBitmap = try {
                drawableToImageBitmap(info.loadIcon(pm), targetSizePx = 72)
            } catch (_: Exception) {
                null
            }

            apps.add(
                InstalledAppInfo(
                    packageName = pkg,
                    appName = label,
                    icon = iconBitmap
                )
            )
        }

        apps.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.appName })
        apps
    }

    fun resolveAppLabel(context: Context, packageName: String): String {
        return try {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString().ifBlank { packageName }
        } catch (_: Exception) {
            packageName
        }
    }

    private fun drawableToImageBitmap(drawable: Drawable, targetSizePx: Int): ImageBitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val bmp = drawable.bitmap
            if (bmp.width <= targetSizePx && bmp.height <= targetSizePx) {
                return bmp.asImageBitmap()
            }
        }
        val bitmap = Bitmap.createBitmap(targetSizePx, targetSizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap.asImageBitmap()
    }
}

class ForegroundAppTracker(private val context: Context) {
    private val usageStatsManager =
        context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

    private var lastQueryTimeMs: Long = 0L
    private var currentPackage: String? = null

    fun reset() {
        lastQueryTimeMs = 0L
        currentPackage = null
    }

    fun getForegroundPackage(assumePermissionGranted: Boolean = false): String? {
        val usm = usageStatsManager ?: return null
        if (!assumePermissionGranted && !ForegroundAppDetector.hasUsageStatsPermission(context)) {
            reset()
            return null
        }

        val now = System.currentTimeMillis()
        val isInitialSeed = lastQueryTimeMs == 0L || (now - lastQueryTimeMs) > 60_000L
        val startTime = if (isInitialSeed) now - 300_000L else (lastQueryTimeMs - 250L)

        try {
            val events = usm.queryEvents(startTime, now)
            val event = UsageEvents.Event()
            val resumedEventType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                @Suppress("DEPRECATION")
                UsageEvents.Event.MOVE_TO_FOREGROUND
            }

            var latestPkg: String? = null
            var latestTime = 0L

            while (events != null && events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == resumedEventType && event.timeStamp >= latestTime) {
                    val pkg = event.packageName
                    if (!pkg.isNullOrEmpty() && pkg != "com.android.systemui") {
                        latestPkg = pkg
                        latestTime = event.timeStamp
                    }
                }
            }

            if (latestPkg != null) {
                currentPackage = latestPkg
            } else if (isInitialSeed && currentPackage == null) {
                val stats = usm.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY,
                    now - 86_400_000L,
                    now
                )
                currentPackage = stats
                    ?.asSequence()
                    ?.filter { it.packageName != "com.android.systemui" && it.lastTimeUsed > 0L }
                    ?.maxByOrNull { it.lastTimeUsed }
                    ?.packageName
            }

            lastQueryTimeMs = now
        } catch (_: Exception) {
            // Gracefully preserve previous foreground state on transient Binder errors
        }

        return currentPackage
    }
}
