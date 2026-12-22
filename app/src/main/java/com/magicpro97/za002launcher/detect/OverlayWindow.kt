package com.magicpro97.za002launcher.detect

import android.content.Context
import android.graphics.Canvas
import com.magicpro97.za002launcher.di.appEntryPoints
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.provider.Settings
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One line for the window itself: who asked for it, whether the launcher is on screen and which
 * pane rect (when any) was last known. The rect is what decides whether detection is allowed to
 * run, so it is written next to every add/remove instead of being inferred later.
 */
internal fun windowStateLine(action: String, trigger: String, launcherVisible: Boolean, pane: Rect?): String =
    "win overlay=$action trigger=$trigger launcher=${if (launcherVisible) "foreground" else "hidden"} " +
        "pane=${pane?.let { paneText(it.left, it.top, it.right, it.bottom) } ?: "none"}"

/** The launcher's own foreground/hidden transitions, so a gap in the overlay log has a cause. */
internal fun launcherWindowLine(event: String, pane: Rect?): String =
    "win launcher=$event pane=${pane?.let { paneText(it.left, it.top, it.right, it.bottom) } ?: "none"}"

/** The pane rect as the log prints it; split out so a JVM test can pin the format without Rect. */
internal fun paneText(left: Int, top: Int, right: Int, bottom: Int): String = "$left,$top,$right,$bottom"

/**
 * Non-focusable, non-touch-modal, pass-through overlay flags for the ADAS warning canvas.
 * Explicitly includes `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL` and NEVER `FLAG_ALT_FOCUSABLE_IM`
 * so the overlay can never intercept soft-keyboard (IME) focus from floating or full-screen apps.
 */
internal const val ADAS_OVERLAY_WINDOW_FLAGS: Int =
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

/**
 * The one place warnings are drawn: a `TYPE_APPLICATION_OVERLAY` view over every app. It is not in
 * the launcher's Compose tree because that tree is not on screen while the stock 360 view is - the
 * owner saw the camera image and no lane line at all.
 */
@Singleton
class OverlayWindow @Inject constructor() {

    /**
     * Adds the overlay when the owner granted it. [log] gets `win overlay=add`, `ovl perm=` and
     * `ovl add ok|fail=`. [trigger] names the lifecycle event that asked for it.
     * [showSource] paints the analysed frame underneath the boxes: the emulator evidence harness has
     * no 360 app behind it, so without it the screen would be black.
     */
    fun add(
        context: Context,
        log: (String) -> Unit,
        showSource: Boolean = false,
        trigger: String = "unknown",
    ): View? {
        val launcherWindow = context.appEntryPoints().launcherWindow()
        log(windowStateLine("add", trigger, launcherWindow.visible, launcherWindow.appPane))
        val appContext = context.applicationContext
        val canDraw = Settings.canDrawOverlays(appContext)
        log("ovl perm=$canDraw")
        if (!canDraw) return null
        val view = SceneView(appContext, showSource)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            ADAS_OVERLAY_WINDOW_FLAGS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        return try {
            appContext.getSystemService(WindowManager::class.java).addView(view, params)
            log("ovl add ok")
            view
        } catch (e: Throwable) {
            log("ovl add fail=${e.javaClass.name}: ${e.message}")
            null
        }
    }

    fun remove(context: Context, view: View, log: (String) -> Unit, trigger: String = "unknown") {
        val launcherWindow = context.appEntryPoints().launcherWindow()
        log(windowStateLine("remove", trigger, launcherWindow.visible, launcherWindow.appPane))
        try { context.applicationContext.getSystemService(WindowManager::class.java).removeView(view) } catch (_: Throwable) {}
    }

    /** Draws the last [DetectionBus] frame in its own coordinates, scaled to the screen. */
    class SceneView(context: Context, private val showSource: Boolean = false) : View(context) {
        private val sourcePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val launcherWindow = context.appEntryPoints().launcherWindow()
        private val detectionBus = context.appEntryPoints().detectionBus()
        private val liveCanBus = context.appEntryPoints().liveCanBus()

        override fun onDraw(canvas: Canvas) {
            if (liveCanBus.reversing) return
            // Never draw full-screen overlay boxes over the launcher UI: on the launcher,
            // DetectMapCanvas renders ADAS strictly clipped inside the center car pane.
            if (launcherWindow.visible && !showSource) return
            val f = detectionBus.latest ?: return
            val fw = f.frameWidth.coerceAtLeast(1)
            val fh = f.frameHeight.coerceAtLeast(1)
            val save = canvas.save()
            val src = f.sourceRect
            if (src != null && src.width() > 0 && src.height() > 0) {
                canvas.translate(src.left.toFloat(), src.top.toFloat())
                canvas.scale(src.width().toFloat() / fw, src.height().toFloat() / fh)
            } else {
                canvas.scale(width.toFloat() / fw, height.toFloat() / fh)
            }
            val bmp = f.bitmap
            if (showSource && bmp != null && !bmp.isRecycled) {
                canvas.drawBitmap(bmp, 0f, 0f, sourcePaint)
            }
            OverlayRenderer.draw(canvas, f.scene, f.lane, fw, fh)
            canvas.restoreToCount(save)
        }
    }
}
