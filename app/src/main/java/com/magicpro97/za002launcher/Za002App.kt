package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.readSettingsInt
import com.magicpro97.za002launcher.domain.gearText
import com.magicpro97.za002launcher.data.AppLog
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.Configuration
import com.magicpro97.za002launcher.detect.DetectionBus
import com.magicpro97.za002launcher.detect.LauncherWindow
import dagger.hilt.android.HiltAndroidApp
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject

/**
 * Pure decision for when [Za002App.onTrimMemory] should evict expendable caches.
 */
@Suppress("DEPRECATION")
internal fun shouldTrimExpendableCaches(level: Int): Boolean =
    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
        level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN

/**
 * Application entry point annotated with [@HiltAndroidApp] for compile-time Dagger/Hilt DI.
 *
 * - Ordered lightweight cold-start bootstrap (crash logger, HTTP cache path, async housekeeping
 *   schedule) runs via Jetpack App Startup ([com.magicpro97.za002launcher.startup.HousekeepingInitializer]).
 * - Implements [Configuration.Provider] for on-demand WorkManager initialization (zero SQLite
 *   open on the cold-start Main Thread).
 * - Implements [onTrimMemory] / [onLowMemory] to shed expendable caches under pressure so
 *   Android LMK keeps this non-system launcher process alive over 8–10 h/day driving.
 */
@HiltAndroidApp
class Za002App : Application(), Configuration.Provider {

    @Inject lateinit var appLog: AppLog
    @Inject internal lateinit var bootHomeGuard: BootHomeGuard
    @Inject internal lateinit var resourceManager: ResourceManager
    @Inject internal lateinit var diagnosticSsh: DiagnosticSsh
    @Inject lateinit var launcherWindow: LauncherWindow
    @Inject lateinit var detectionBus: DetectionBus
    @Inject internal lateinit var liveCanBus: LiveCanBus

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(if (BuildConfig.DEBUG) Log.INFO else Log.WARN)
            .build()

    override fun onCreate() {
        super.onCreate()
        diagnosticSsh.restore(this)
        liveCanBus.setMirroredGear(readSettingsInt(GEAR_KEY)?.let(::gearText))
        ContextCompat.registerReceiver(
            this,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action != ACTION_MCU_REVSTATUS) return
                    if (!intent.hasExtra("REVSTATUS")) return
                    val reverse = intent.getBooleanExtra("REVSTATUS", liveCanBus.mcuReversing)
                    liveCanBus.setMcuReverse(reverse)
                    appLog.writeProbe("mcu rev=$reverse")
                }
            },
            IntentFilter(ACTION_MCU_REVSTATUS),
            ContextCompat.RECEIVER_EXPORTED,
        )
        bootHomeGuard.install(this)
        resourceManager.start(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        resourceManager.trim(level)
        if (!shouldTrimExpendableCaches(level)) return
        evictExpendableCaches("trim-$level")
    }

    override fun onLowMemory() {
        super.onLowMemory()
        resourceManager.trim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        evictExpendableCaches("low-memory")
    }

    private fun evictExpendableCaches(reason: String) {
        if (!launcherWindow.visible) {
            detectionBus.latest = null
        }
        trimCallbacks.forEach { callback ->
            try {
                callback()
            } catch (_: Throwable) {
            }
        }
        appLog.writeProbe("mem evict reason=$reason visible=${launcherWindow.visible}")
    }

    companion object {
        private val trimCallbacks = CopyOnWriteArrayList<() -> Unit>()

        internal fun registerTrimCallback(callback: () -> Unit) {
            trimCallbacks.addIfAbsent(callback)
        }

        internal fun unregisterTrimCallback(callback: () -> Unit) {
            trimCallbacks.remove(callback)
        }
    }
}
