package com.magicpro97.za002launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.magicpro97.za002launcher.data.readPersistedReturnHomeAfterBootEnabled
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.LauncherWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Safely reads vendor `Settings.System.startup_navigator` (strictly read-only — NEVER calls
 * `putInt`, avoiding Android 10 non-PUBLIC_SETTINGS `IllegalArgumentException`).
 */
internal fun readStartupNavigatorEnabled(context: Context): Boolean = runCatching {
    Settings.System.getInt(context.contentResolver, "startup_navigator", 0) > 0
}.getOrDefault(false)

/**
 * Process-wide Android runtime host for [BootHomeGuardController]:
 * - Registers a dynamic BroadcastReceiver in [Za002App.onCreate] for vendor ACC ON/OFF
 *   (`android.mcu.device.action.ACC`) and `ACTION_SCREEN_OFF` / `ACTION_SCREEN_ON`.
 * - Attaches [CameraManager.AvailabilityCallback] strictly during the 35 s boot window and
 *   unregisters it immediately on disarm (0% polling, 0% steady-state battery impact).
 * - Pulls `CATEGORY_HOME` safely inside `try/catch (Throwable)` and logs every state transition
 *   as `boot-guard ...` into [AppLog].
 */
internal object BootHomeGuard {

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val controller = BootHomeGuardController()

    @Volatile private var appContext: Context? = null
    @Volatile private var installed = false
    @Volatile private var enabled = true
    private var cameraCallbackRegistered = false

    private val cameraAvailabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            if (cameraId != "0") return
            val ownsCam = DetectGate.launcherHoldingCamera0
            val now = SystemClock.elapsedRealtime()
            val action = synchronized(lock) {
                controller.onCameraUnavailable(cameraId, launcherOwnsCamera = ownsCam, nowMs = now)
            }
            if (!ownsCam && synchronized(lock) { controller.externalCameraActive }) {
                mainHandler.removeCallbacks(fallbackRunnable)
                log("boot-guard ext-cam0-busy (ivicar 360 active)")
            }
            dispatch(action)
        }

        override fun onCameraAvailable(cameraId: String) {
            if (cameraId != "0") return
            val now = SystemClock.elapsedRealtime()
            val action = synchronized(lock) {
                controller.onCameraAvailable(cameraId, nowMs = now)
            }
            dispatch(action)
        }
    }

    private val cameraSettleRunnable = whenNotReversing {
        val ctx = appContext ?: return@whenNotReversing
        val action = synchronized(lock) {
            controller.onCameraSettleTimer(
                isLauncherForeground = LauncherWindow.visible,
                isDefaultHome = isDefaultHome(ctx),
                enabled = enabled,
                nowMs = SystemClock.elapsedRealtime(),
            )
        }
        dispatch(action)
    }

    private val fallbackRunnable = whenNotReversing {
        val ctx = appContext ?: return@whenNotReversing
        val action = synchronized(lock) {
            controller.onFallbackTimer(
                isLauncherForeground = LauncherWindow.visible,
                isDefaultHome = isDefaultHome(ctx),
                enabled = enabled,
                nowMs = SystemClock.elapsedRealtime(),
            )
        }
        dispatch(action)
    }

    private val retryRunnable = whenNotReversing {
        val ctx = appContext ?: return@whenNotReversing
        val action = synchronized(lock) {
            controller.onRetryTimer(
                isLauncherForeground = LauncherWindow.visible,
                isDefaultHome = isDefaultHome(ctx),
                enabled = enabled,
                nowMs = SystemClock.elapsedRealtime(),
            )
        }
        dispatch(action)
    }

    // The existing boot window still expires and cancels these timers even if R never clears.
    private fun whenNotReversing(action: () -> Unit): Runnable = object : Runnable {
        override fun run() {
            if (LiveCanBus.reversing) mainHandler.postDelayed(this, 250L) else action()
        }
    }

    private val windowExpireRunnable = Runnable {
        val action = synchronized(lock) { controller.onWindowExpired() }
        dispatch(action)
    }

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val ctx = appContext ?: context?.applicationContext ?: return
            val now = SystemClock.elapsedRealtime()
            when (intent?.action) {
                ACTION_MCU_ACC -> {
                    val accOn = intent.getBooleanExtra(EXTRA_ACC_STATUS, true)
                    log("boot-guard rx action=$ACTION_MCU_ACC accOn=$accOn")
                    val action = synchronized(lock) {
                        controller.onAccBroadcast(
                            accOn = accOn,
                            isDefaultHome = isDefaultHome(ctx),
                            enabled = enabled,
                            nowMs = now,
                        )
                    }
                    dispatch(action)
                }
                Intent.ACTION_SCREEN_OFF -> {
                    synchronized(lock) { controller.onScreenOff(now) }
                }
                Intent.ACTION_SCREEN_ON -> {
                    val action = synchronized(lock) {
                        controller.onScreenOn(
                            isDefaultHome = isDefaultHome(ctx),
                            enabled = enabled,
                            nowMs = now,
                        )
                    }
                    dispatch(action)
                }
            }
        }
    }

    /** Installs dynamic ACC / screen receivers once at process start ([Za002App.onCreate]). */
    fun install(context: Context) {
        if (installed) return
        synchronized(lock) {
            if (installed) return
            val app = context.applicationContext
            appContext = app
            installed = true
            val filter = IntentFilter().apply {
                addAction(ACTION_MCU_ACC)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            try {
                ContextCompat.registerReceiver(app, broadcastReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            } catch (t: Throwable) {
                log("boot-guard register-err ${t.javaClass.simpleName}: ${t.message}")
            }
            ioScope.launch {
                enabled = app.readPersistedReturnHomeAfterBootEnabled()
            }
        }
    }

    /** Called by [BootRestoreReceiver] on `BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED`. */
    fun onBootBroadcast(context: Context, actionName: String) {
        install(context)
        val ctx = context.applicationContext
        ioScope.launch {
            enabled = ctx.readPersistedReturnHomeAfterBootEnabled()
            val action = synchronized(lock) {
                controller.onBootTrigger(
                    trigger = actionName,
                    isDefaultHome = isDefaultHome(ctx),
                    enabled = enabled,
                    nowMs = SystemClock.elapsedRealtime(),
                )
            }
            mainHandler.post { dispatch(action) }
        }
    }

    /** Updates persisted setting live from [com.magicpro97.za002launcher.ui.HomeViewModel]. */
    fun setEnabled(newEnabled: Boolean) {
        enabled = newEnabled
        val action = synchronized(lock) { controller.onEnabledChanged(newEnabled) }
        mainHandler.post { dispatch(action) }
    }

    /** Called from [MainActivity.onResume] so the guard disarms as soon as Home is back on top. */
    fun onLauncherResumed() {
        val action = synchronized(lock) { controller.onLauncherResumed() }
        if (action !is BootGuardAction.None) {
            mainHandler.post { dispatch(action) }
        }
    }

    /** Called whenever the user intentionally opens an app from Launcher: disarms immediately. */
    fun onUserOpenedApp() {
        val action = synchronized(lock) { controller.onUserOpenedApp() }
        if (action !is BootGuardAction.None) {
            mainHandler.post { dispatch(action) }
        }
    }

    private fun dispatch(action: BootGuardAction) {
        when (action) {
            BootGuardAction.None -> Unit
            is BootGuardAction.Arm -> {
                cancelTimers()
                registerCameraCallback()
                mainHandler.postDelayed(windowExpireRunnable, action.windowTimeoutMs)
                mainHandler.postDelayed(fallbackRunnable, action.fallbackDelayMs)
                log("boot-guard armed windowMs=${action.windowTimeoutMs} fallbackMs=${action.fallbackDelayMs}")
            }
            is BootGuardAction.ScheduleCameraReturn -> {
                mainHandler.removeCallbacks(fallbackRunnable)
                mainHandler.removeCallbacks(cameraSettleRunnable)
                mainHandler.postDelayed(cameraSettleRunnable, action.delayMs)
                log("boot-guard ext-cam0-avail settleMs=${action.delayMs}")
            }
            is BootGuardAction.PullHomeNow -> {
                pullHome(action.reason)
                mainHandler.removeCallbacks(retryRunnable)
                val retryMs = action.scheduleRetryMs
                if (retryMs != null) {
                    mainHandler.postDelayed(retryRunnable, retryMs)
                } else {
                    teardownGuard("final-retry-sent")
                }
            }
            is BootGuardAction.Disarm -> {
                teardownGuard(action.reason)
            }
        }
    }

    private fun pullHome(reason: String) {
        val ctx = appContext ?: return
        val homeIntent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            ctx.startActivity(homeIntent)
            log("boot-guard pull-home reason=$reason ok=true")
        } catch (t: Throwable) {
            log("boot-guard pull-home reason=$reason err=${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun registerCameraCallback() {
        if (cameraCallbackRegistered) return
        val ctx = appContext ?: return
        val manager = ctx.getSystemService(CameraManager::class.java) ?: return
        try {
            manager.registerAvailabilityCallback(cameraAvailabilityCallback, mainHandler)
            cameraCallbackRegistered = true
        } catch (t: Throwable) {
            log("boot-guard cam-cb-err ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun unregisterCameraCallback() {
        if (!cameraCallbackRegistered) return
        cameraCallbackRegistered = false
        val ctx = appContext ?: return
        val manager = ctx.getSystemService(CameraManager::class.java) ?: return
        try {
            manager.unregisterAvailabilityCallback(cameraAvailabilityCallback)
        } catch (_: Throwable) {
        }
    }

    private fun cancelTimers() {
        mainHandler.removeCallbacks(cameraSettleRunnable)
        mainHandler.removeCallbacks(fallbackRunnable)
        mainHandler.removeCallbacks(retryRunnable)
        mainHandler.removeCallbacks(windowExpireRunnable)
    }

    private fun teardownGuard(reason: String) {
        cancelTimers()
        unregisterCameraCallback()
        log("boot-guard disarmed reason=$reason")
    }

    private fun log(line: String) {
        val ctx = appContext ?: return
        try {
            AppLog.shared(ctx).writeProbe(line)
        } catch (_: Throwable) {
        }
    }
}
