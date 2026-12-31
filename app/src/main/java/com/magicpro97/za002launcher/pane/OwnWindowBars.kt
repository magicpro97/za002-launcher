package com.magicpro97.za002launcher.pane

import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.view.View
import android.view.Window
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.magicpro97.za002launcher.domain.pane.OwnBarsObservation
import com.magicpro97.za002launcher.domain.pane.OwnBarsPolicy
import com.magicpro97.za002launcher.domain.pane.OwnBarsRequest
import com.magicpro97.za002launcher.domain.pane.OwnBarsTicket

/**
 * One Activity/window, one main Handler ticket. Window insets are own-window observations, not
 * evidence of an application's foreign pane geometry or system-bar control on another window.
 */
internal class OwnWindowBars(
    private val window: Window,
    private val handler: Handler,
    private val launcherVisible: () -> Boolean,
    private val paneActive: () -> Boolean,
    private val cameraPriority: () -> Boolean,
    private val reverseGeneration: () -> Long,
    private val night: () -> Boolean,
) {
    private val decor = window.decorView
    private val controller = WindowInsetsControllerCompat(window, decor)
    private val policy = OwnBarsPolicy()
    private val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.R
    private var resumed = false
    private var closed = false
    private var controlMask = 0
    private var posted: Pair<OwnBarsTicket, Runnable>? = null
    private var controlGeneration = 0L
    private var controlListener: WindowInsetsControllerCompat.OnControllableInsetsChangedListener? = null

    fun install() {
        ViewCompat.setOnApplyWindowInsetsListener(decor) { view, insets ->
            observe(insets, 1200L)
            ViewCompat.onApplyWindowInsets(view, insets)
        }
        if (legacy) {
            @Suppress("DEPRECATION")
            decor.setOnSystemUiVisibilityChangeListener { request() }
        }
    }

    private fun startControlObservation() {
        if (legacy || closed || !resumed || !decor.hasWindowFocus() || controlListener != null) return
        controlMask = 0 // a new focus/resume epoch needs fresh public observation
        val generation = ++controlGeneration
        val listener = WindowInsetsControllerCompat.OnControllableInsetsChangedListener { _, types ->
            if (generation == controlGeneration && !closed && resumed && decor.hasWindowFocus()) {
                controlMask = types
                request()
            }
        }
        controlListener = listener
        controller.addOnControllableInsetsChangedListener(listener)
    }

    private fun stopControlObservation() {
        controlMask = 0
        controlGeneration++
        controlListener?.let(controller::removeOnControllableInsetsChangedListener)
        controlListener = null
    }

    fun resume() {
        if (closed) return
        resumed = true
        startControlObservation()
        request(0L)
    }

    fun pause() {
        resumed = false
        stopControlObservation()
        cancel()
    }

    fun focusChanged(focused: Boolean) {
        if (focused) {
            startControlObservation()
            request(0L)
        } else {
            stopControlObservation()
            cancel()
        }
    }

    fun request(delay: Long = 1200L) {
        if (!resumed || closed) return
        observe(ViewCompat.getRootWindowInsets(decor), delay)
    }

    fun cancel() {
        policy.cancel()
        publish(null)
    }

    fun close() {
        if (closed) return
        closed = true
        pause()
        ViewCompat.setOnApplyWindowInsetsListener(decor, null)
        if (legacy) {
            @Suppress("DEPRECATION")
            decor.setOnSystemUiVisibilityChangeListener(null)
        }
    }

    private fun observe(insets: WindowInsetsCompat?, delay: Long) {
        if (!resumed || closed) return
        publish(policy.observe(snapshot(insets), SystemClock.uptimeMillis(), delay))
    }

    private fun publish(ticket: OwnBarsTicket?) {
        if (posted?.first === ticket) return
        posted?.second?.let(handler::removeCallbacks)
        posted = null
        if (ticket == null) return
        val callback = Runnable {
            if (posted?.first !== ticket || !resumed || closed) return@Runnable
            posted = null
            val latest = snapshot(ViewCompat.getRootWindowInsets(decor))
            val request = policy.take(ticket, latest, SystemClock.uptimeMillis()) ?: return@Runnable
            apply(request, latest.paneActive)
        }
        posted = ticket to callback
        if (!handler.postAtTime(callback, ticket.deadline)) {
            posted = null
            policy.cancel()
        }
    }

    @Suppress("DEPRECATION")
    private fun snapshot(insets: WindowInsetsCompat?): OwnBarsObservation {
        val flags = if (legacy) decor.systemUiVisibility else 0
        val status = WindowInsetsCompat.Type.statusBars()
        val nav = WindowInsetsCompat.Type.navigationBars()
        return OwnBarsObservation(
            resumed = resumed,
            focused = decor.hasWindowFocus(),
            launcherVisible = launcherVisible(),
            cameraPriority = cameraPriority(),
            reverseGeneration = reverseGeneration(),
            paneActive = paneActive(),
            imeVisible = insets?.isVisible(WindowInsetsCompat.Type.ime()),
            // API29's legacy flags are request hints; only sample while root insets are available.
            statusVisible = insets?.let { it.isVisible(status) || (legacy && (flags and View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) },
            navigationVisible = insets?.let { it.isVisible(nav) || (legacy && (flags and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) == 0) },
            statusControl = legacy || (controlMask and status) != 0,
            navigationControl = legacy || (controlMask and nav) != 0,
        )
    }

    private fun apply(request: OwnBarsRequest, pane: Boolean) {
        var types = 0
        if (request.status) types = types or WindowInsetsCompat.Type.statusBars()
        if (!pane && request.navigation) types = types or WindowInsetsCompat.Type.navigationBars()
        if (types == 0) return
        // Only the normal no-pane immersive HOME mode owns navigation appearance/behavior.
        // For a pane, do not assign legacy systemUiVisibility (which clears navigation bits).
        if (!pane) {
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = !night()
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            window.isStatusBarContrastEnforced = false
        }
        controller.hide(types)
    }
}
