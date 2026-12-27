package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.Home
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal const val FULLSCREEN_HOME_WINDOW_FLAGS =
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL

internal const val LAUNCH_GRACE_MS = 3_000L
private const val POLL_MS = 350L

internal fun keepFullscreenHomeButton(
    target: String,
    lastResumedPackage: String?,
    inLaunchGrace: Boolean,
    homeHasFocus: Boolean,
): Boolean = (lastResumedPackage == target || (lastResumedPackage == null && inLaunchGrace)) &&
    (!homeHasFocus || inLaunchGrace)

internal fun shouldOfferFullscreenHome(
    paneUp: Boolean,
    panePackage: String?,
    homePackage: String,
    reversing: Boolean,
    fullScreen360Open: Boolean,
    handover: Boolean,
): Boolean = paneUp && !panePackage.isNullOrBlank() && panePackage != homePackage &&
    !reversing && !fullScreen360Open && !handover

// A pane app may have resumed long before it covered Home.
internal fun initialResumedPackage(target: String, assumeForeground: Boolean): String? =
    if (assumeForeground) target else null

/** Owns one button-sized window for a fullscreen pane app. */
internal class FullscreenHomeOverlay(
    private val context: Context,
    private val scope: CoroutineScope,
    private val homeHasFocus: () -> Boolean,
    private val onHome: () -> Boolean,
    private val log: (String) -> Unit,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val appOps = context.getSystemService(AppOpsManager::class.java)
    private val usageStats = context.getSystemService(UsageStatsManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    var targetPackage: String? = null
        private set
    private var button: Button? = null
    private var monitor: Job? = null
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) dismiss("screen-off")
        }
    }

    fun unavailableMessage(): Int? = when {
        !Settings.canDrawOverlays(context) -> R.string.fullscreen_home_needs_overlay
        !hasUsageAccess() -> R.string.fullscreen_home_needs_usage_access
        else -> null
    }

    // Android 10–15 recommends unsafeCheckOpNoThrow; Android 16 renamed it back.
    @Suppress("DEPRECATION")
    private fun hasUsageAccess(): Boolean = appOps?.unsafeCheckOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
    ) == AppOpsManager.MODE_ALLOWED

    /** The app resumed last in the past ten minutes, or why that is not known. Call off the main thread. */
    fun lastResumedPackage(): String {
        if (!hasUsageAccess()) return "no-usage-access"
        val until = System.currentTimeMillis()
        val events = runCatching { usageStats?.queryEvents(until - 600_000L, until) }.getOrNull() ?: return "unknown"
        val event = UsageEvents.Event()
        var last = "none"
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) last = "${event.packageName}/${event.className?.substringAfterLast('.')}"
        }
        return last
    }

    fun show(target: String, launchTimeMs: Long, assumeForeground: Boolean = false) {
        dismiss("new-expand")
        val manager = windowManager ?: return
        if (power?.isInteractive != true || unavailableMessage() != null) return
        val view = object : androidx.appcompat.widget.AppCompatButton(context) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> log("touch DOWN")
                    MotionEvent.ACTION_UP -> log("touch UP")
                    MotionEvent.ACTION_CANCEL -> log("touch CANCEL")
                }
                return super.dispatchTouchEvent(event)
            }
        }.apply {
            setText(R.string.fullscreen_home_button)
            isAllCaps = false
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(0xFF222222.toInt())
            minHeight = dp(48)
            setOnClickListener {
                log("click current=${button === this} enabled=$isEnabled")
                if (button === this && isEnabled && onHome()) {
                    // Only Home's lifecycle proves the request worked. Allow a retry if the ROM ignores it.
                    isEnabled = false
                    postDelayed({ isEnabled = true }, 1_000L)
                }
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            FULLSCREEN_HOME_WINDOW_FLAGS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            title = "ZA002 Fullscreen Home"
            // Center stays between the two side-camera slots. Leave the top swipe band free,
            // including while transient bars are hidden on API 29.
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(56)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.systemGestures() or
                    WindowInsets.Type.displayCutout())
                setFitInsetsIgnoringVisibility(true)
            }
        }
        try {
            ContextCompat.registerReceiver(
                context, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } catch (e: RuntimeException) {
            log("unavailable screen receiver ${e.javaClass.simpleName}")
            return
        }
        try {
            manager.addView(view, params)
        } catch (e: RuntimeException) {
            context.unregisterReceiver(screenOff)
            log("unavailable window ${e.javaClass.simpleName}")
            return
        }
        targetPackage = target
        button = view
        log("shown")

        val deadline = SystemClock.elapsedRealtime() + LAUNCH_GRACE_MS
        monitor = scope.launch {
            var lastResumed = initialResumedPackage(target, assumeForeground)
            var from = launchTimeMs
            while (true) {
                delay(POLL_MS)
                val until = System.currentTimeMillis()
                val events = withContext(Dispatchers.IO) {
                    runCatching { if (hasUsageAccess() && until > from) usageStats?.queryEvents(from, until) else null }
                        .getOrNull()
                }
                if (events == null || !power.isInteractive || !Settings.canDrawOverlays(context)) {
                    dismiss("visibility-unavailable")
                    break
                }
                val event = UsageEvents.Event()
                while (events.hasNextEvent()) {
                    events.getNextEvent(event)
                    if (event.eventType != UsageEvents.Event.ACTIVITY_RESUMED) continue
                    lastResumed = event.packageName
                    if (lastResumed != target) break
                }
                // Re-read a bounded overlap for usage events reported just after the last query.
                from = maxOf(launchTimeMs, until - LAUNCH_GRACE_MS)
                if (!keepFullscreenHomeButton(target, lastResumed, SystemClock.elapsedRealtime() < deadline, homeHasFocus())) {
                    dismiss("left-expanded-app")
                    break
                }
            }
        }
    }

    fun dismiss(reason: String) {
        val view = button ?: return
        targetPackage = null
        button = null
        monitor?.cancel()
        monitor = null
        context.unregisterReceiver(screenOff)
        // WMS can already have detached the overlay if the user revoked its permission.
        try {
            windowManager?.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
        }
        log("hidden reason=$reason")
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()
}
