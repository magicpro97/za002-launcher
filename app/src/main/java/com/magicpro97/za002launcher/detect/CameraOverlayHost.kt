package com.magicpro97.za002launcher.detect

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.withClip
import androidx.core.graphics.withSave
import com.magicpro97.za002launcher.Home
import com.magicpro97.za002launcher.launcherPalette
import com.magicpro97.za002launcher.paneSlotBounds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Manages `TYPE_APPLICATION_OVERLAY` windows for:
 * 1. Turn-signal Side Camera Overlay (`SideCamOverlay.LEFT` / `SideCamOverlay.RIGHT`) floating
 *    cleanly above freeform pane apps (Google Maps / YouTube) without pausing or closing them.
 * 2. Built-in Full-Screen 360 Camera (`1600×720`) covering both Home and any active freeform app.
 *
 * Uses pure Canvas-drawn Views (zero per-frame allocations, zero ComposeView WindowManager
 * Recomposer crashes on Android 10) and cleans up synchronously on dismiss / Activity destroy.
 */
internal class CameraOverlayHost(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onDismissTurnSignal: () -> Unit,
    private val onExpandSideToFull360: (CameraViewAngle) -> Unit,
    private val onSelectFull360Angle: (CameraViewAngle) -> Unit,
    private val onDismissFull360: () -> Unit,
    private val onOpenStock360: () -> Unit,
) {
    private val wm: WindowManager? = context.getSystemService(WindowManager::class.java)
    private var isNight: Boolean = false

    private var sideView: SideCamOverlayView? = null
    private var sideWindowSide: SideCamOverlay = SideCamOverlay.NONE
    private var sideCollectorJob: Job? = null

    private var full360View: FullScreen360OverlayView? = null
    private var full360CollectorJob: Job? = null

    fun canDrawOverlays(): Boolean = runCatching {
        Settings.canDrawOverlays(context)
    }.getOrDefault(false)

    fun setNightMode(night: Boolean) {
        if (isNight == night) return
        isNight = night
        sideView?.applyTheme(night)
        full360View?.applyTheme(night)
    }

    /**
     * Shows or updates the `TYPE_APPLICATION_OVERLAY` turn-signal side camera.
     * Returns `true` when rendered in WindowManager overlay; returns `false` if overlay permission
     * is missing so [HomeScreen] renders its Compose fallback automatically.
     */
    fun showOrUpdateSideOverlay(side: SideCamOverlay): Boolean {
        if (side == SideCamOverlay.NONE) {
            hideSideOverlay()
            return true
        }
        val manager = wm ?: return false
        if (!canDrawOverlays()) {
            hideSideOverlay()
            return false
        }
        val slot = side.toPaneSlotOrNull() ?: return false
        val bounds = context.paneSlotBounds(slot)
        val params = WindowManager.LayoutParams(
            bounds.width(),
            bounds.height(),
            overlayWindowType(),
            TURN_CAM_OVERLAY_WINDOW_FLAGS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bounds.left
            y = bounds.top
        }

        val existing = sideView
        if (existing != null) {
            existing.setSide(side)
            if (sideWindowSide != side) {
                sideWindowSide = side
                try { manager.updateViewLayout(existing, params) } catch (_: Throwable) {}
            }
            return true
        }

        val view = SideCamOverlayView(
            context = context,
            initialSide = side,
            isNight = isNight,
            onDismiss = onDismissTurnSignal,
            onExpand360 = { angle -> onExpandSideToFull360(angle) },
        )
        val added = runCatching {
            manager.addView(view, params)
            true
        }.getOrDefault(false)
        if (!added) return false

        sideView = view
        sideWindowSide = side
        sideCollectorJob?.cancel()
        sideCollectorJob = scope.launch {
            launch {
                CameraPreviewBridge.sideCamPreviewFlow.collect { frame ->
                    sideView?.updatePreview(frame)
                }
            }
            launch {
                DetectionBus.frames.collect { frame ->
                    sideView?.updateDetection(frame)
                }
            }
        }
        return true
    }

    fun hideSideOverlay() {
        sideCollectorJob?.cancel()
        sideCollectorJob = null
        sideWindowSide = SideCamOverlay.NONE
        val view = sideView ?: return
        sideView = null
        view.clearBuffers()
        try {
            wm?.removeViewImmediate(view)
        } catch (_: Throwable) {
            try { wm?.removeView(view) } catch (_: Throwable) {}
        }
    }

    /**
     * Shows or updates the built-in Full-Screen 360 overlay (`TYPE_APPLICATION_OVERLAY`).
     * Returns `true` when shown via WindowManager; returns `false` if overlay permission is absent
     * so Compose renders its full-screen fallback automatically.
     */
    fun showOrUpdateFull360(open: Boolean, angle: CameraViewAngle): Boolean {
        if (!open) {
            hideFull360()
            return true
        }
        val manager = wm ?: return false
        if (!canDrawOverlays()) {
            hideFull360()
            return false
        }
        val existing = full360View
        if (existing != null) {
            existing.setActiveAngle(angle)
            return true
        }
        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            flags,
            PixelFormat.OPAQUE,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }
        val view = FullScreen360OverlayView(
            context = context,
            initialAngle = angle,
            isNight = isNight,
            onSelectAngle = onSelectFull360Angle,
            onClose = onDismissFull360,
            onOpenStock360 = onOpenStock360,
        )
        val added = runCatching {
            manager.addView(view, params)
            true
        }.getOrDefault(false)
        if (!added) return false

        full360View = view
        full360CollectorJob?.cancel()
        full360CollectorJob = scope.launch {
            launch {
                CameraPreviewBridge.surroundPreviewFlow.collect { quad ->
                    full360View?.updateQuadPreview(quad)
                }
            }
            launch {
                CameraPreviewBridge.fullScreen360PreviewFlow.collect { main ->
                    full360View?.updateMainPreview(main)
                }
            }
            launch {
                DetectionBus.frames.collect { frame ->
                    full360View?.updateDetection(frame)
                }
            }
        }
        return true
    }

    fun hideFull360() {
        full360CollectorJob?.cancel()
        full360CollectorJob = null
        val view = full360View ?: return
        full360View = null
        view.clearBuffers()
        try {
            wm?.removeViewImmediate(view)
        } catch (_: Throwable) {
            try { wm?.removeView(view) } catch (_: Throwable) {}
        }
    }

    fun destroy() {
        hideSideOverlay()
        hideFull360()
    }

    private fun overlayWindowType(): Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
}

/**
 * Zero-allocation Canvas overlay for the Left / Right Turn-Signal Side Camera (`464×660` scaled),
 * featuring a `>= 48dp` header (`⤢ 360`, `×`), live BSD blind-spot flashing red border & badge,
 * and AR track boxes scaled directly over the upright side-camera feed.
 */
@SuppressLint("ViewConstructor")
private class SideCamOverlayView(
    context: Context,
    initialSide: SideCamOverlay,
    isNight: Boolean,
    private val onDismiss: () -> Unit,
    private val onExpand360: (CameraViewAngle) -> Unit,
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private var side: SideCamOverlay = initialSide
    private var previewFrame: SideCamPreviewFrame? = null
    private var latestDetect: Frame? = null
    private var blinkOn = true
    private val mainHandler = Handler(Looper.getMainLooper())
    private val blinkRunnable = object : Runnable {
        override fun run() {
            blinkOn = !blinkOn
            invalidate()
            mainHandler.postDelayed(this, 360L)
        }
    }

    private var bgArgb = 0xFF0A1120.toInt()
    private var headerBgArgb = 0xE60B1221.toInt()
    private var inkArgb = Color.WHITE
    private var accentArgb = 0xFF3378FF.toInt()
    private var orangeArgb = 0xFFFF9800.toInt()
    private var dangerArgb = 0xFFE53935.toInt()
    private var btnBgArgb = 0xFF1B2842.toInt()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.LEFT
    }
    private val centerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val clipPath = Path()
    private val outerRect = RectF()
    private val srcRect = Rect()
    private val dstRect = RectF()
    private val expandBtnRect = RectF()
    private val closeBtnRect = RectF()
    private val badgeRect = RectF()
    private val boxRect = RectF()

    init {
        applyTheme(isNight)
    }

    fun applyTheme(night: Boolean) {
        val p = launcherPalette(night)
        bgArgb = if (night) 0xFF0A1120.toInt() else 0xFF10192A.toInt()
        headerBgArgb = if (night) 0xEB0B1221.toInt() else 0xEB152238.toInt()
        inkArgb = Color.WHITE
        accentArgb = Home.blue.toArgb()
        orangeArgb = p.amber.toArgb()
        dangerArgb = p.danger.toArgb()
        btnBgArgb = if (night) 0xFF1C2942.toInt() else 0xFF223352.toInt()
        invalidate()
    }

    fun setSide(newSide: SideCamOverlay) {
        if (side == newSide) return
        side = newSide
        invalidate()
    }

    fun updatePreview(frame: SideCamPreviewFrame?) {
        previewFrame = frame
        invalidate()
    }

    fun updateDetection(frame: Frame?) {
        latestDetect = frame
        val risk = activeRiskSummary()
        if (risk != null && risk.level == WarnLevel.RED) {
            mainHandler.removeCallbacks(blinkRunnable)
            mainHandler.postDelayed(blinkRunnable, 360L)
        } else {
            mainHandler.removeCallbacks(blinkRunnable)
            blinkOn = true
        }
        invalidate()
    }

    fun clearBuffers() {
        mainHandler.removeCallbacks(blinkRunnable)
        previewFrame = null
        latestDetect = null
    }

    override fun onDetachedFromWindow() {
        mainHandler.removeCallbacks(blinkRunnable)
        super.onDetachedFromWindow()
    }

    private fun activeRiskSummary(): SideRiskSummary? {
        val target = side.toSurroundSideOrNull() ?: return null
        return latestDetect?.surround?.summaryFor(target)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        val corner = 18f * density
        val headerH = 56f * density
        val btnH = 48f * density
        val pad = 8f * density
        outerRect.set(0f, 0f, w, h)

        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(outerRect, corner, corner, Path.Direction.CW)
        canvas.clipPath(clipPath)

        // Background
        fillPaint.color = bgArgb
        canvas.drawRect(outerRect, fillPaint)

        // Video region (y = headerH..h)
        val vidTop = headerH
        val vidH = (h - vidTop).coerceAtLeast(1f)
        val bmp = previewFrame?.bitmapFor(side)
        if (bmp != null) {
            val tx = centerCropTransform(bmp.width.toFloat(), bmp.height.toFloat(), w, vidH)
            srcRect.set(0, 0, bmp.width, bmp.height)
            dstRect.set(
                tx.offsetX,
                vidTop + tx.offsetY,
                tx.offsetX + bmp.width * tx.scale,
                vidTop + tx.offsetY + bmp.height * tx.scale,
            )
            canvas.withClip(0f, vidTop, w, h) {
                drawBitmap(bmp, srcRect, dstRect, bitmapPaint)

                // Draw live ADAS tracks for this side if present.
                val det = latestDetect
                val risk = activeRiskSummary()
                if (det != null && risk != null && risk.topTracks.isNotEmpty() && det.frameWidth > 0 && det.frameHeight > 0) {
                    val scaleX = (bmp.width * tx.scale) / det.frameWidth.toFloat()
                    val scaleY = (bmp.height * tx.scale) / det.frameHeight.toFloat()
                    strokePaint.strokeWidth = 2.5f * density
                    textPaint.textSize = 13f * density
                    for (track in risk.topTracks) {
                        val tr = track.warning
                        val col = when (tr.level) {
                            WarnLevel.RED -> dangerArgb
                            WarnLevel.ORANGE -> orangeArgb
                            else -> 0xFF4ADE80.toInt()
                        }
                        boxRect.set(
                            tx.offsetX + tr.left * scaleX,
                            vidTop + tx.offsetY + tr.top * scaleY,
                            tx.offsetX + tr.right * scaleX,
                            vidTop + tx.offsetY + tr.bottom * scaleY,
                        )
                        strokePaint.color = col
                        drawRoundRect(boxRect, 6f * density, 6f * density, strokePaint)
                        val distLabel = "${tr.distanceM.roundToInt()}m"
                        val tw = textPaint.measureText(distLabel) + 12f * density
                        val th = 22f * density
                        badgeRect.set(boxRect.left, (boxRect.top - th).coerceAtLeast(vidTop + 4f), boxRect.left + tw, (boxRect.top).coerceAtLeast(vidTop + 4f + th))
                        fillPaint.color = col
                        drawRoundRect(badgeRect, 5f * density, 5f * density, fillPaint)
                        textPaint.color = Color.WHITE
                        drawText(distLabel, badgeRect.left + 6f * density, badgeRect.bottom - 5f * density, textPaint)
                    }
                }
            }
        } else {
            centerTextPaint.color = 0xCCCBD5E1.toInt()
            centerTextPaint.textSize = 16f * density
            canvas.drawText("Đang mở camera…", w * 0.5f, vidTop + vidH * 0.5f, centerTextPaint)
        }

        // Top header bar (56dp with >= 48dp touch buttons)
        fillPaint.color = headerBgArgb
        canvas.drawRect(0f, 0f, w, headerH, fillPaint)

        val closeW = 48f * density
        val expandW = 78f * density
        val btnTop = (headerH - btnH) * 0.5f
        closeBtnRect.set(w - pad - closeW, btnTop, w - pad, btnTop + btnH)
        expandBtnRect.set(closeBtnRect.left - pad - expandW, btnTop, closeBtnRect.left - pad, btnTop + btnH)

        // Header title
        textPaint.color = inkArgb
        textPaint.textSize = 16f * density
        val title = if (side == SideCamOverlay.LEFT) "◀ CAM TRÁI" else "CAM PHẢI ▶"
        canvas.drawText(title, 14f * density, headerH * 0.5f + 6f * density, textPaint)

        // ⤢ 360 button
        fillPaint.color = accentArgb
        canvas.drawRoundRect(expandBtnRect, 12f * density, 12f * density, fillPaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 14f * density
        canvas.drawText("⤢ 360", expandBtnRect.centerX(), expandBtnRect.centerY() + 5f * density, centerTextPaint)

        // × button
        fillPaint.color = btnBgArgb
        canvas.drawRoundRect(closeBtnRect, 12f * density, 12f * density, fillPaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 20f * density
        canvas.drawText("×", closeBtnRect.centerX(), closeBtnRect.centerY() + 7f * density, centerTextPaint)

        // BSD Blind-spot alert badge & flashing border
        val risk = activeRiskSummary()
        val riskLevel = risk?.level ?: WarnLevel.NONE
        if (risk != null && riskLevel >= WarnLevel.ORANGE) {
            val isRed = riskLevel == WarnLevel.RED
            val dist = risk.closestRoundedM
            val badgeText = buildString {
                append(if (side == SideCamOverlay.LEFT) "ĐIỂM MÙ TRÁI" else "ĐIỂM MÙ PHẢI")
                if (dist != null) append(" · ${dist}m")
            }
            val badgeH = 38f * density
            val badgeW = (centerTextPaint.measureText(badgeText) + 32f * density).coerceAtMost(w - 24f * density)
            badgeRect.set((w - badgeW) * 0.5f, h - badgeH - 12f * density, (w + badgeW) * 0.5f, h - 12f * density)
            fillPaint.color = if (isRed) dangerArgb else orangeArgb
            canvas.drawRoundRect(badgeRect, 19f * density, 19f * density, fillPaint)
            centerTextPaint.color = Color.WHITE
            centerTextPaint.textSize = 15f * density
            canvas.drawText(badgeText, badgeRect.centerX(), badgeRect.centerY() + 5f * density, centerTextPaint)
        }

        canvas.restore()

        // Outer border (3dp flashing RED on critical BSD, 2.5dp ORANGE on warning, subtle accent otherwise)
        val borderColor = when {
            riskLevel == WarnLevel.RED && blinkOn -> dangerArgb
            riskLevel == WarnLevel.RED -> 0x44E53935
            riskLevel == WarnLevel.ORANGE -> orangeArgb
            else -> accentArgb
        }
        val borderW = if (riskLevel == WarnLevel.RED) 3.5f * density else 2f * density
        strokePaint.color = borderColor
        strokePaint.strokeWidth = borderW
        val inset = borderW * 0.5f
        outerRect.set(inset, inset, w - inset, h - inset)
        canvas.drawRoundRect(outerRect, corner, corner, strokePaint)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            performClick()
            val x = event.x
            val y = event.y
            if (closeBtnRect.contains(x, y)) {
                onDismiss()
                return true
            }
            if (expandBtnRect.contains(x, y)) {
                val targetAngle = side.toCameraViewAngleOrNull() ?: CameraViewAngle.FRONT
                onExpand360(targetAngle)
                return true
            }
        }
        return true
    }
}

/**
 * Full-Screen 360 Camera View (`1600×720`, `TYPE_APPLICATION_OVERLAY` or Compose fallback host):
 * - Left column (`38%`): Car-centered 4-cam grid (tap any tile to switch the large view).
 * - Right column (`62%`): Large sharp view of the selected camera + AR boxes + Rear parking guides.
 * - Top/Bottom automotive controls (`>= 48dp`): `Trước | Sau | Trái | Phải`, `App 360 gốc`, `× Đóng` (`>= 56dp`).
 */
@SuppressLint("ViewConstructor")
internal class FullScreen360OverlayView(
    context: Context,
    initialAngle: CameraViewAngle,
    isNight: Boolean,
    private val onSelectAngle: (CameraViewAngle) -> Unit,
    private val onClose: () -> Unit,
    private val onOpenStock360: () -> Unit,
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private var activeAngle: CameraViewAngle = if (initialAngle == CameraViewAngle.ALL_4) CameraViewAngle.FRONT else initialAngle
    private var quadPreview: QuadSurroundPreview? = null
    private var mainPreview: SideCamPreviewFrame? = null
    private var latestDetect: Frame? = null

    private var bgArgb = 0xFF080E1A.toInt()
    private var panelArgb = 0xFF121C30.toInt()
    private var inkArgb = Color.WHITE
    private var inkDimArgb = 0xFFAAB8CC.toInt()
    private var accentArgb = Home.blue.toArgb()
    private var dangerArgb = 0xFFE53935.toInt()
    private var amberArgb = 0xFFFFB300.toInt()
    private var greenArgb = 0xFF22C55E.toInt()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.LEFT
    }
    private val centerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val srcRect = Rect()
    private val dstRect = RectF()
    private val tmpRect = RectF()
    private val guidePath = Path()

    // Cached touch hit-rects updated on each layout/draw
    private val closeRect = RectF()
    private val stock360Rect = RectF()
    private val tabRects = Array(4) { RectF() }
    private val tileRects = Array(4) { RectF() } // [FRONT, REAR, LEFT, RIGHT]
    private val tabAngles = arrayOf(
        CameraViewAngle.FRONT,
        CameraViewAngle.REAR,
        CameraViewAngle.LEFT,
        CameraViewAngle.RIGHT,
    )
    private val tabLabels = arrayOf("Trước", "Sau", "Trái", "Phải")

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        applyTheme(isNight)
    }

    fun applyTheme(night: Boolean) {
        val p = launcherPalette(night)
        bgArgb = if (night) 0xFF070C17.toInt() else 0xFF0F1829.toInt()
        panelArgb = if (night) 0xFF131F36.toInt() else 0xFF1B2B48.toInt()
        inkArgb = Color.WHITE
        inkDimArgb = 0xFFCBD5E1.toInt()
        accentArgb = Home.blue.toArgb()
        dangerArgb = p.danger.toArgb()
        amberArgb = p.amber.toArgb()
        greenArgb = p.green.toArgb()
        invalidate()
    }

    fun setActiveAngle(angle: CameraViewAngle) {
        val norm = if (angle == CameraViewAngle.ALL_4) CameraViewAngle.FRONT else angle
        if (activeAngle == norm) return
        activeAngle = norm
        invalidate()
    }

    fun updateQuadPreview(quad: QuadSurroundPreview?) {
        quadPreview = quad
        invalidate()
    }

    fun updateMainPreview(frame: SideCamPreviewFrame?) {
        mainPreview = frame
        invalidate()
    }

    fun updateDetection(frame: Frame?) {
        latestDetect = frame
        invalidate()
    }

    fun clearBuffers() {
        quadPreview = null
        mainPreview = null
        latestDetect = null
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            onClose()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        val pad = 12f * density
        val topBarH = 68f * density
        val leftColW = (w - pad * 3f) * 0.38f
        val rightColLeft = pad * 2f + leftColW
        val rightColW = w - rightColLeft - pad
        val contentTop = topBarH
        val contentH = (h - contentTop - pad).coerceAtLeast(1f)

        // Full background
        fillPaint.color = bgArgb
        canvas.drawRect(0f, 0f, w, h, fillPaint)

        // Top control bar: title + 4 angle tabs (>= 48dp) + App 360 gốc (>= 48dp) + × Đóng (>= 56dp)
        val closeSize = 56f * density
        val closeTop = (topBarH - closeSize) * 0.5f
        closeRect.set(w - pad - 118f * density, closeTop, w - pad, closeTop + closeSize)

        val stockW = 148f * density
        val ctrlH = 50f * density
        val ctrlTop = (topBarH - ctrlH) * 0.5f
        stock360Rect.set(closeRect.left - pad - stockW, ctrlTop, closeRect.left - pad, ctrlTop + ctrlH)

        textPaint.color = inkArgb
        textPaint.textSize = 20f * density
        canvas.drawText("CAMERA 360 · VF3", pad + 4f * density, topBarH * 0.5f + 7f * density, textPaint)

        // 4 angle tabs centered/left of stock button
        val tabsStart = pad + 215f * density
        val tabsAvail = (stock360Rect.left - pad - tabsStart).coerceAtLeast(240f * density)
        val tabGap = 8f * density
        val tabW = ((tabsAvail - tabGap * 3f) / 4f).coerceAtMost(140f * density)
        for (i in 0 until 4) {
            val tl = tabsStart + i * (tabW + tabGap)
            tabRects[i].set(tl, ctrlTop, tl + tabW, ctrlTop + ctrlH)
            val sel = tabAngles[i] == activeAngle
            fillPaint.color = if (sel) accentArgb else panelArgb
            canvas.drawRoundRect(tabRects[i], 14f * density, 14f * density, fillPaint)
            if (!sel) {
                strokePaint.color = 0x33FFFFFF
                strokePaint.strokeWidth = 1f * density
                canvas.drawRoundRect(tabRects[i], 14f * density, 14f * density, strokePaint)
            }
            centerTextPaint.color = Color.WHITE
            centerTextPaint.textSize = 15f * density
            canvas.drawText(tabLabels[i], tabRects[i].centerX(), tabRects[i].centerY() + 5f * density, centerTextPaint)
        }

        // App 360 gốc secondary button
        fillPaint.color = panelArgb
        canvas.drawRoundRect(stock360Rect, 14f * density, 14f * density, fillPaint)
        strokePaint.color = 0x55FFFFFF
        strokePaint.strokeWidth = 1.2f * density
        canvas.drawRoundRect(stock360Rect, 14f * density, 14f * density, strokePaint)
        centerTextPaint.color = inkDimArgb
        centerTextPaint.textSize = 14f * density
        canvas.drawText("App 360 gốc", stock360Rect.centerX(), stock360Rect.centerY() + 5f * density, centerTextPaint)

        // × Đóng button (>= 56dp height)
        fillPaint.color = dangerArgb
        canvas.drawRoundRect(closeRect, 16f * density, 16f * density, fillPaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 17f * density
        canvas.drawText("× Đóng", closeRect.centerX(), closeRect.centerY() + 6f * density, centerTextPaint)

        // Left column: Car-centered 4-cam layout (5 non-overlapping regions)
        val regions = computeCarCenteredQuadRegions(leftColW, contentH, gap = 6f * density)
        val qp = quadPreview
        val regionList = arrayOf(regions.front, regions.rear, regions.left, regions.right)
        val bitmaps = arrayOf(qp?.front, qp?.rear, qp?.left, qp?.right)
        for (i in 0 until 4) {
            val r = regionList[i]
            tileRects[i].set(pad + r.left, contentTop + r.top, pad + r.right, contentTop + r.bottom)
            drawCameraTile(
                canvas = canvas,
                rect = tileRects[i],
                bitmap = bitmaps[i],
                label = tabLabels[i],
                selected = tabAngles[i] == activeAngle,
            )
        }
        // Center VF3 icon box in the car-centered grid
        val cc = regions.centerCar
        tmpRect.set(pad + cc.left, contentTop + cc.top, pad + cc.right, contentTop + cc.bottom)
        fillPaint.color = panelArgb
        canvas.drawRoundRect(tmpRect, 14f * density, 14f * density, fillPaint)
        strokePaint.color = accentArgb
        strokePaint.strokeWidth = 1.5f * density
        canvas.drawRoundRect(tmpRect, 14f * density, 14f * density, strokePaint)
        centerTextPaint.color = inkArgb
        centerTextPaint.textSize = 16f * density
        canvas.drawText("VF3", tmpRect.centerX(), tmpRect.centerY() - 2f * density, centerTextPaint)
        centerTextPaint.color = inkDimArgb
        centerTextPaint.textSize = 11f * density
        canvas.drawText("360° LIVE", tmpRect.centerX(), tmpRect.centerY() + 16f * density, centerTextPaint)

        // Right column: Large active camera view
        tmpRect.set(rightColLeft, contentTop, rightColLeft + rightColW, contentTop + contentH)
        fillPaint.color = panelArgb
        canvas.drawRoundRect(tmpRect, 18f * density, 18f * density, fillPaint)

        val mp = mainPreview
        val mainBmp = mp?.bitmap?.takeIf { !it.isRecycled }
            ?: when (activeAngle) {
                CameraViewAngle.REAR -> qp?.rear
                CameraViewAngle.LEFT -> qp?.left
                CameraViewAngle.RIGHT -> qp?.right
                else -> qp?.front
            }?.takeIf { !it.isRecycled }

        guidePath.reset()
        guidePath.addRoundRect(tmpRect, 18f * density, 18f * density, Path.Direction.CW)
        canvas.withSave {
            clipPath(guidePath)

            if (mainBmp != null) {
                val tx = centerCropTransform(mainBmp.width.toFloat(), mainBmp.height.toFloat(), tmpRect.width(), tmpRect.height())
                srcRect.set(0, 0, mainBmp.width, mainBmp.height)
                dstRect.set(
                    tmpRect.left + tx.offsetX,
                    tmpRect.top + tx.offsetY,
                    tmpRect.left + tx.offsetX + mainBmp.width * tx.scale,
                    tmpRect.top + tx.offsetY + mainBmp.height * tx.scale,
                )
                drawBitmap(mainBmp, srcRect, dstRect, bitmapPaint)

                // Draw AR boxes for the active camera angle when ADAS detections exist
                val det = latestDetect
                val activeSide = when (activeAngle) {
                    CameraViewAngle.REAR -> SurroundSide.REAR
                    CameraViewAngle.LEFT -> SurroundSide.LEFT
                    CameraViewAngle.RIGHT -> SurroundSide.RIGHT
                    else -> SurroundSide.FRONT
                }
                val sideTracks = det?.surround?.summaryFor(activeSide)?.topTracks.orEmpty()
                if (det != null && sideTracks.isNotEmpty() && det.frameWidth > 0 && det.frameHeight > 0) {
                    val sx = (mainBmp.width * tx.scale) / det.frameWidth.toFloat()
                    val sy = (mainBmp.height * tx.scale) / det.frameHeight.toFloat()
                    strokePaint.strokeWidth = 3f * density
                    textPaint.textSize = 14f * density
                    for (track in sideTracks) {
                        val tr = track.warning
                        val col = when (tr.level) {
                            WarnLevel.RED -> dangerArgb
                            WarnLevel.ORANGE -> amberArgb
                            else -> greenArgb
                        }
                        val bl = tmpRect.left + tx.offsetX + tr.left * sx
                        val bt = tmpRect.top + tx.offsetY + tr.top * sy
                        val br = tmpRect.left + tx.offsetX + tr.right * sx
                        val bb = tmpRect.top + tx.offsetY + tr.bottom * sy
                        strokePaint.color = col
                        drawRoundRect(bl, bt, br, bb, 8f * density, 8f * density, strokePaint)
                        val tag = "${tr.objectClass.displayName} ${tr.distanceM.roundToInt()}m"
                        val tw = textPaint.measureText(tag) + 14f * density
                        val th = 24f * density
                        fillPaint.color = col
                        drawRoundRect(bl, (bt - th).coerceAtLeast(tmpRect.top + 8f), bl + tw, bt.coerceAtLeast(tmpRect.top + 8f + th), 6f * density, 6f * density, fillPaint)
                        textPaint.color = Color.WHITE
                        drawText(tag, bl + 7f * density, bt.coerceAtLeast(tmpRect.top + 8f + th) - 6f * density, textPaint)
                    }
                }
            } else {
                centerTextPaint.color = inkDimArgb
                centerTextPaint.textSize = 18f * density
                drawText("Đang kết nối luồng Camera 360…", tmpRect.centerX(), tmpRect.centerY(), centerTextPaint)
            }

            // Static parking guide lines whenever REAR camera is active
            if (activeAngle == CameraViewAngle.REAR) {
                drawRearParkingGuides(this, tmpRect)
            }

            // Corner angle badge on the main view
            val angleLabel = when (activeAngle) {
                CameraViewAngle.FRONT -> "CAMERA TRƯỚC"
                CameraViewAngle.REAR -> "CAMERA SAU · LÙI XE"
                CameraViewAngle.LEFT -> "CAMERA TRÁI"
                CameraViewAngle.RIGHT -> "CAMERA PHẢI"
                CameraViewAngle.ALL_4 -> "4 CAMERA"
            }
            textPaint.textSize = 15f * density
            val badgeW = textPaint.measureText(angleLabel) + 28f * density
            val badgeH = 34f * density
            fillPaint.color = 0xCC09101E.toInt()
            drawRoundRect(
                tmpRect.left + 14f * density,
                tmpRect.top + 14f * density,
                tmpRect.left + 14f * density + badgeW,
                tmpRect.top + 14f * density + badgeH,
                10f * density,
                10f * density,
                fillPaint,
            )
            textPaint.color = Color.WHITE
            drawText(angleLabel, tmpRect.left + 28f * density, tmpRect.top + 36f * density, textPaint)
        }

        strokePaint.color = if (activeAngle == CameraViewAngle.REAR) amberArgb else accentArgb
        strokePaint.strokeWidth = 2f * density
        canvas.drawRoundRect(tmpRect, 18f * density, 18f * density, strokePaint)
    }

    private fun drawCameraTile(
        canvas: Canvas,
        rect: RectF,
        bitmap: Bitmap?,
        label: String,
        selected: Boolean,
    ) {
        val radius = 12f * density
        fillPaint.color = panelArgb
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        guidePath.reset()
        guidePath.addRoundRect(rect, radius, radius, Path.Direction.CW)
        canvas.withSave {
            clipPath(guidePath)

            if (bitmap != null && !bitmap.isRecycled) {
                val tx = centerCropTransform(bitmap.width.toFloat(), bitmap.height.toFloat(), rect.width(), rect.height())
                srcRect.set(0, 0, bitmap.width, bitmap.height)
                dstRect.set(
                    rect.left + tx.offsetX,
                    rect.top + tx.offsetY,
                    rect.left + tx.offsetX + bitmap.width * tx.scale,
                    rect.top + tx.offsetY + bitmap.height * tx.scale,
                )
                drawBitmap(bitmap, srcRect, dstRect, bitmapPaint)
            }
            // Small high-contrast label chip
            textPaint.textSize = 12f * density
            val lw = textPaint.measureText(label) + 16f * density
            val lh = 22f * density
            fillPaint.color = if (selected) accentArgb else 0xB809101E.toInt()
            drawRoundRect(rect.left + 6f * density, rect.top + 6f * density, rect.left + 6f * density + lw, rect.top + 6f * density + lh, 6f * density, 6f * density, fillPaint)
            textPaint.color = Color.WHITE
            drawText(label, rect.left + 14f * density, rect.top + 21f * density, textPaint)
        }

        strokePaint.color = if (selected) accentArgb else 0x33FFFFFF
        strokePaint.strokeWidth = if (selected) 3f * density else 1f * density
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
    }

    /** Crisp 3-zone static reverse parking guide lines (Red 0.5m, Amber 1.5m, Green 3m). */
    private fun drawRearParkingGuides(canvas: Canvas, rect: RectF) {
        val w = rect.width()
        val h = rect.height()
        val xBotL = rect.left + w * 0.16f
        val xBotR = rect.left + w * 0.84f
        val xTopL = rect.left + w * 0.34f
        val xTopR = rect.left + w * 0.66f
        val yBot = rect.top + h * 0.88f
        val yRed = rect.top + h * 0.74f
        val yAmber = rect.top + h * 0.58f
        val yTop = rect.top + h * 0.44f

        fun lerpX(x0: Float, x1: Float, y: Float): Float {
            val t = ((yBot - y) / (yBot - yTop)).coerceIn(0f, 1f)
            return x0 + (x1 - x0) * t
        }

        strokePaint.strokeWidth = 4f * density
        strokePaint.strokeCap = Paint.Cap.ROUND

        // Red zone (closest ~0.5m)
        val xRedL = lerpX(xBotL, xTopL, yRed)
        val xRedR = lerpX(xBotR, xTopR, yRed)
        strokePaint.color = dangerArgb
        canvas.drawLine(xBotL, yBot, xRedL, yRed, strokePaint)
        canvas.drawLine(xBotR, yBot, xRedR, yRed, strokePaint)
        canvas.drawLine(xRedL, yRed, xRedL + 36f * density, yRed, strokePaint)
        canvas.drawLine(xRedR - 36f * density, yRed, xRedR, yRed, strokePaint)

        // Amber zone (~1.5m)
        val xAmbL = lerpX(xBotL, xTopL, yAmber)
        val xAmbR = lerpX(xBotR, xTopR, yAmber)
        strokePaint.color = amberArgb
        canvas.drawLine(xRedL, yRed, xAmbL, yAmber, strokePaint)
        canvas.drawLine(xRedR, yRed, xAmbR, yAmber, strokePaint)
        canvas.drawLine(xAmbL, yAmber, xAmbL + 30f * density, yAmber, strokePaint)
        canvas.drawLine(xAmbR - 30f * density, yAmber, xAmbR, yAmber, strokePaint)

        // Green zone (~3.0m)
        strokePaint.color = greenArgb
        canvas.drawLine(xAmbL, yAmber, xTopL, yTop, strokePaint)
        canvas.drawLine(xAmbR, yAmber, xTopR, yTop, strokePaint)
        canvas.drawLine(xTopL, yTop, xTopL + 26f * density, yTop, strokePaint)
        canvas.drawLine(xTopR - 26f * density, yTop, xTopR, yTop, strokePaint)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            performClick()
            val x = event.x
            val y = event.y
            if (closeRect.contains(x, y)) {
                onClose()
                return true
            }
            if (stock360Rect.contains(x, y)) {
                onOpenStock360()
                return true
            }
            for (i in 0 until 4) {
                if (tabRects[i].contains(x, y) || tileRects[i].contains(x, y)) {
                    onSelectAngle(tabAngles[i])
                    return true
                }
            }
        }
        return true
    }
}
