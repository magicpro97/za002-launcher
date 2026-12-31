package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.domain.ACTION_MCU_ACC
import com.magicpro97.za002launcher.domain.BootGuardAction
import com.magicpro97.za002launcher.domain.BootHomeGuardController
import com.magicpro97.za002launcher.domain.EXTRA_ACC_STATUS
import com.magicpro97.za002launcher.domain.accStatus
import com.magicpro97.za002launcher.domain.bootDecisionDelayMs
import javax.inject.Inject
import javax.inject.Singleton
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * - Attaches [CameraManager.AvailabilityCallback] strictly during the 75 s boot window and
 *   unregisters it immediately on disarm (0% polling, 0% steady-state battery impact).
 * - Pulls `CATEGORY_HOME` safely inside `try/catch (Throwable)` and logs every state transition
 *   as `boot-guard ...` into [AppLog].
 */
@Singleton
internal class BootHomeGuard @Inject constructor(
    private val ioScope: CoroutineScope,
    private val appLog: AppLog,
    private val launcherWindow: LauncherWindow,
    private val detectGate: DetectGate,
    private val gearSource: GearSource,
    private val tailscale: com.magicpro97.za002launcher.tailscale.TailscaleOwner,
) {

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val controller = BootHomeGuardController()

    @Volatile private var appContext: Context? = null
    @Volatile private var installed = false
    @Volatile private var enabled = true
    private var cameraCallbackRegistered = false

    private val _observing = MutableStateFlow(false)
    val observing = _observing.asStateFlow()
    private var focused = false
    private var resumedAt = 0L
    private var cameraOwner = "unknown"
    @Volatile private var bootCount = -1

    @androidx.annotation.VisibleForTesting
    internal val cameraAvailabilityCallback: CameraManager.AvailabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            if (cameraId != "0") return
            val ownsCam = detectGate.launcherHoldingCamera0
            val now = SystemClock.elapsedRealtime()
            val action = synchronized(lock) {
                controller.onCameraUnavailable(cameraId, launcherOwnsCamera = ownsCam, nowMs = now)
            }
            cameraOwner = if (ownsCam) "launcher" else "external-or-unavailable"
            if (!ownsCam && synchronized(lock) { controller.externalCameraActive }) {
                mainHandler.removeCallbacks(fallbackRunnable)
                mainHandler.removeCallbacks(cameraSettleRunnable)
                mainHandler.removeCallbacks(retryRunnable)
                log("boot-guard ext-cam0-busy")
            } else if (ownsCam) {
                log("boot-guard cam0-busy")
            }
            dispatch(action)
        }

        override fun onCameraAvailable(cameraId: String) {
            if (cameraId != "0") return
            val now = SystemClock.elapsedRealtime()
            val action = synchronized(lock) {
                cameraOwner = "available"
                controller.onCameraAvailable(cameraId, nowMs = now)
            }
            dispatch(action)
        }
    }

    private val cameraSettleRunnable = whenNotReversing {
        val ctx = appContext ?: return@whenNotReversing
        val action = synchronized(lock) {
            controller.onCameraSettleTimer(
                isLauncherForeground = launcherWindow.visible,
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
                isLauncherForeground = launcherWindow.visible,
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
                isLauncherForeground = launcherWindow.visible,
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
            val delay = bootDecisionDelayMs(
                reversing = gearSource.reversing,
                visible = launcherWindow.visible,
                resumedForMs = SystemClock.elapsedRealtime() - resumedAt,
            )
            if (delay > 0) mainHandler.postDelayed(this, delay) else action()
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
                    val accOn = try {
                        accStatus(intent.extras?.get(EXTRA_ACC_STATUS))
                    } catch (_: RuntimeException) {
                        null // Malformed parcel. Neither arm nor disarm the guard.
                    } ?: return
                    if (accOn) tailscale.onWake() else tailscale.onSleep()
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
                    tailscale.onSleep()
                    dispatch(controller.onScreenOff(now))
                }
                Intent.ACTION_SCREEN_ON -> {
                    val action = synchronized(lock) {
                        controller.onScreenOn(
                            isDefaultHome = isDefaultHome(ctx),
                            enabled = enabled,
                            nowMs = now,
                        )
                    }
                    log("boot-guard screen-on decision=$action")
                    if (action is BootGuardAction.Arm) tailscale.onWake()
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
                bootCount = runCatching {
                    Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1)
                }.getOrDefault(-1)
                setEnabled(app.readPersistedReturnHomeAfterBootEnabled())
            }
        }
    }

    /** Called by [BootRestoreReceiver] on `BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED`. */
    fun onBootBroadcast(context: Context, actionName: String) {
        tailscale.onWake()
        install(context)
        val ctx = context.applicationContext
        ioScope.launch {
            val preference = ctx.readPersistedReturnHomeAfterBootEnabled()
            mainHandler.post {
                enabled = preference
                val action = controller.onBootTrigger(
                    trigger = actionName,
                    isDefaultHome = isDefaultHome(ctx),
                    enabled = enabled,
                    nowMs = SystemClock.elapsedRealtime(),
                )
                log("boot-guard trigger=$actionName decision=$action")
                dispatch(action)
            }
        }
    }

    fun setEnabled(newEnabled: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { setEnabled(newEnabled) }
            return
        }
        enabled = newEnabled
        dispatch(controller.onEnabledChanged(newEnabled))
    }

    fun onLauncherResumed() {
        resumedAt = SystemClock.elapsedRealtime()
        if (observing.value) log("boot-guard resume awaiting-stable-home")
    }

    fun onFocusChanged(hasFocus: Boolean) {
        focused = hasFocus
        if (observing.value) log("boot-guard focus-changed")
    }

    /** Called whenever the user intentionally opens an app from Launcher: disarms immediately. */
    fun onUserOpenedApp() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { onUserOpenedApp() }
            return
        }
        dispatch(controller.onUserOpenedApp())
    }

    private fun dispatch(action: BootGuardAction) {
        when (action) {
            BootGuardAction.None -> Unit
            is BootGuardAction.Arm -> {
                cancelTimers()
                _observing.value = true
                cameraOwner = "unknown"
                registerCameraCallback()
                if (!cameraCallbackRegistered) {
                    controller.onWindowExpired()
                    teardownGuard("camera-observation-unavailable")
                    return
                }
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
        // CAN input can change off the main thread while PackageManager resolves HOME.
        if (gearSource.reversing || controller.externalCameraActive || !cameraCallbackRegistered) {
            log("boot-guard skipped reason=unsafe-at-dispatch")
            return
        }
        val homeIntent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            ctx.startActivity(homeIntent)
            log("boot-guard pull-home reason=$reason requested=true")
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
        _observing.value = false
        log("boot-guard disarmed reason=$reason")
    }

    private fun log(line: String) {
        if (appContext == null) return
        try {
            appLog.writeProbe(
                "$line elapsedRealtime=${SystemClock.elapsedRealtime()} boot_count=$bootCount " +
                    "focus=$focused foreground=${launcherWindow.visible} owner=$cameraOwner R=${gearSource.reversing}",
            )
        } catch (_: Throwable) {
        }
    }
}
