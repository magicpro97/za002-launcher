package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.readSettingsInt
import com.magicpro97.za002launcher.domain.gearText
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.engine.AndroidEngineCapabilityAudit
import com.magicpro97.za002launcher.data.network.AndroidNetworkCapabilityAudit
import com.magicpro97.za002launcher.logsync.DiagnosticSyncCoordinator
import com.magicpro97.za002launcher.logsync.toDiagnosticMarker
import com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker
import com.magicpro97.za002launcher.data.TrimCallbacks
import android.app.Application
import com.magicpro97.za002launcher.update.UpdaterOwner
import android.content.ComponentCallbacks2
import android.util.Log
import androidx.work.Configuration
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.DetectionBus
import com.magicpro97.za002launcher.detect.LauncherWindow
import dagger.hilt.android.HiltAndroidApp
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
    @Inject internal lateinit var engineCapabilityAudit: AndroidEngineCapabilityAudit
    @Inject internal lateinit var networkCapabilityAudit: AndroidNetworkCapabilityAudit
    @Inject internal lateinit var diagnosticSync: DiagnosticSyncCoordinator
    @Inject internal lateinit var bootHomeGuard: BootHomeGuard
    @Inject internal lateinit var resourceManager: ResourceManager
    @Inject internal lateinit var updaterOwner: UpdaterOwner
    @Inject internal lateinit var diagnosticSsh: DiagnosticSsh
    @Inject lateinit var launcherWindow: LauncherWindow
    @Inject lateinit var detectionBus: DetectionBus
    @Inject internal lateinit var gearSource: GearSource
    @Inject internal lateinit var trimCallbacks: TrimCallbacks
    @Inject internal lateinit var cameraPreviewBridge: CameraPreviewBridge

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(if (BuildConfig.DEBUG) Log.INFO else Log.WARN)
            .build()

    override fun onCreate() {
        super.onCreate()
        diagnosticSsh.restore(this)
        gearSource.setMirroredGear(readSettingsInt(GEAR_KEY)?.let(::gearText))
        gearSource.listenForReverse(this)
        OemSteeringReceiver(this, appLog, cameraPreviewBridge.verifiedReverseSteering, gearSource).start()
        bootHomeGuard.install(this)
        resourceManager.start(this)
        diagnosticSync.start()
        networkCapabilityAudit.start(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME) { observation, raw ->
            appLog.writeDiagnostic(observation.toDiagnosticMarker(), raw)
        }
        updaterOwner.start()
        engineCapabilityAudit.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        resourceManager.trim(level)
        if (!shouldTrimExpendableCaches(level)) return
        evictExpendableCaches(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        resourceManager.trim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        evictExpendableCaches(null)
    }

    private fun evictExpendableCaches(trimLevel: Int?) {
        if (!launcherWindow.visible) {
            detectionBus.latest = null
        }
        trimCallbacks.runAll()
        appLog.writeDiagnostic(DiagnosticMarker.MemoryEviction(trimLevel, launcherWindow.visible))
    }
}
