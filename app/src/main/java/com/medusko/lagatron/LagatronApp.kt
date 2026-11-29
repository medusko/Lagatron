package com.medusko.lagatron

import android.app.Application
import android.content.Context
import android.util.Log
import com.google.android.gms.ads.MobileAds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class LagatronApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // Intentionally avoid initializing MobileAds in Application.onCreate() so headless
        // BOOT_COMPLETED overlay starts do not load WebView / Play Services Ads into memory.
    }

    companion object {
        private val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val initStarted = AtomicBoolean(false)
        @Volatile
        private var isInitialized = false
        private val pendingCallbacks = CopyOnWriteArrayList<() -> Unit>()

        fun ensureMobileAdsInitialized(context: Context, onReady: () -> Unit) {
            if (!BuildConfig.SHOW_ADS) return
            if (isInitialized) {
                onReady()
                return
            }
            pendingCallbacks.add(onReady)
            if (initStarted.compareAndSet(false, true)) {
                val appContext = context.applicationContext
                initScope.launch {
                    try {
                        MobileAds.initialize(appContext) {}
                    } catch (e: Exception) {
                        Log.e("LagatronApp", "Failed to initialize MobileAds", e)
                    }
                    isInitialized = true
                    withContext(Dispatchers.Main) {
                        val callbacks = pendingCallbacks.toList()
                        pendingCallbacks.clear()
                        callbacks.forEach { it.invoke() }
                    }
                }
            }
        }
    }
}
