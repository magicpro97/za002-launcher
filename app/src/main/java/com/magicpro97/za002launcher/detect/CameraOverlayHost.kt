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
import com.magicpro97.za002launcher.ui.HomeUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot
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
    private val uiState: StateFlow<HomeUiState>,
    private val onCalibrateTile: (CameraViewAngle, QuadTileCalibration) -> Unit,
    private val onSwapTiles: (CameraViewAngle, CameraViewAngle) -> Unit = { _, _ -> },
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
            onCalibrateTile = onCalibrateTile,
            onSwapTiles = onSwapTiles,
            onOpenStock360 = onOpenStock360,
        )
        val added = runCatching {
            manager.addView(view, params)
            true
        }.getOrDefault(false)
        if (!added) return false

        view.updateCalibration(uiState.value.quadTileCalibrations, uiState.value.quadTileInsets)
        full360View = view
        full360CollectorJob?.cancel()
        full360CollectorJob = scope.launch {
            launch {
                uiState.collect { view.updateCalibration(it.quadTileCalibrations, it.quadTileInsets) }
            }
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
            launch {
                DetectGate.sourceFlow.collect { source ->
                    full360View?.updateCameraSource(source)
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

/** Canvas fullscreen 360 shared by the overlay window and permission fallback. */
@SuppressLint("ViewConstructor")
internal class FullScreen360OverlayView(
    context: Context,
    initialAngle: CameraViewAngle,
    isNight: Boolean,
    private val onSelectAngle: (CameraViewAngle) -> Unit,
    private val onCalibrateTile: (CameraViewAngle, QuadTileCalibration) -> Unit,
    private val onSwapTiles: (CameraViewAngle, CameraViewAngle) -> Unit = { _, _ -> },
    private val onClose: () -> Unit,
    private val onOpenStock360: () -> Unit,
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private var activeAngle = initialAngle
    private var quadPreview: QuadSurroundPreview? = null
    private var mainPreview: SideCamPreviewFrame? = null
    private var latestDetect: Frame? = null
    private var cameraSource: AdasSource = AdasSource.NONE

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
    private val calibrateRect = RectF()
    private val resetRect = RectF()
    private val doneRect = RectF()
    private val tabRects = Array(5) { RectF() }
    private var calibrations = QuadTileCalibration.defaults
    private var insets = emptyMap<CameraQuadrant, QuadTileInset>()
    private val pending = mutableMapOf<CameraViewAngle, QuadTileCalibration>()
    private var calibrating = false
    private var selectedTile: CameraViewAngle? = null
    private var gesture: MotionEvent? = null
    private var draft: QuadTileCalibration? = null
    private var values = ""
    // ponytail: null = no active cross-tile drag; non-null = tile under finger during drag-to-swap
    private var swapTarget: CameraViewAngle? = null
    private val tileRects = Array(4) { RectF() } // [FRONT, REAR, LEFT, RIGHT]
    // Calibration action buttons: [tileIdx][btnIdx] 0=⟲CCW 1=⟳CW 2=↔flipX 3=↕flipY
    private val tileButtonRects = Array(4) { Array(4) { RectF() } }
    private val tabAngles = arrayOf(
        CameraViewAngle.FRONT,
        CameraViewAngle.REAR,
        CameraViewAngle.LEFT,
        CameraViewAngle.RIGHT,
        CameraViewAngle.ALL_4,
    )
    private val tabLabels = arrayOf("Trước", "Sau", "Trái", "Phải", "4 Cam")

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
        if (activeAngle == angle) return
        activeAngle = angle
        calibrating = false
        selectedTile = null
        clearGesture()
        invalidate()
    }

    fun updateCalibration(calibrations: Map<CameraViewAngle, QuadTileCalibration>, insets: Map<CameraQuadrant, QuadTileInset>) {
        if (this.calibrations == calibrations && this.insets == insets) return
        // Keep a just-released value visible until the matching preference update arrives.
        pending.entries.removeAll { (angle, warp) -> calibrations[angle] == warp }
        this.calibrations = calibrations
        this.insets = insets
        if (draft == null) refreshValues()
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

    /** Updates the camera pipeline state for the busy-camera message shown when no frame arrives. */
    fun updateCameraSource(source: AdasSource) {
        if (cameraSource == source) return
        cameraSource = source
        invalidate()
    }

    fun updateDetection(frame: Frame?) {
        latestDetect = frame
        invalidate()
    }

    fun clearBuffers() {
        clearGesture()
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
        val all = activeAngle == CameraViewAngle.ALL_4
        val leftColW = if (all) w - pad * 2f else (w - pad * 3f) * 0.38f
        val rightColLeft = pad * 2f + leftColW
        val rightColW = w - rightColLeft - pad
        val contentTop = topBarH
        val railH = if (calibrating) 56f * density else 0f
        val contentH = (h - contentTop - pad - railH).coerceAtLeast(1f)

        // Full background
        fillPaint.color = bgArgb
        canvas.drawRect(0f, 0f, w, h, fillPaint)

        val ctrlH = 50f * density
        val ctrlTop = (topBarH - ctrlH) * 0.5f
        val gap = 6f * density
        val closeW = minOf(118f * density, w * 0.12f)
        val stockW = minOf(148f * density, w * 0.16f)
        val calibrateW = minOf(132f * density, w * 0.15f)
        closeRect.set(w - pad - closeW, ctrlTop, w - pad, ctrlTop + ctrlH)
        stock360Rect.set(closeRect.left - gap - stockW, ctrlTop, closeRect.left - gap, ctrlTop + ctrlH)
        calibrateRect.setEmpty()
        if (all) {
            calibrateRect.set(stock360Rect.left - gap - calibrateW, ctrlTop, stock360Rect.left - gap, ctrlTop + ctrlH)
            drawControl(canvas, calibrateRect, "Căn chỉnh", if (calibrating) accentArgb else panelArgb)
        }
        val tabsEnd = (if (all) calibrateRect.left else stock360Rect.left) - gap
        val tabsStart = if (tabsEnd > 670f * density) {
            textPaint.color = inkArgb
            textPaint.textSize = 20f * density
            canvas.drawText("CAMERA 360 · VF3", pad, topBarH * 0.5f + 7f * density, textPaint)
            pad + 200f * density
        } else pad
        val tabW = ((tabsEnd - tabsStart - gap * 4f) / 5f).coerceAtMost(140f * density)
        for (i in tabRects.indices) {
            val tl = tabsStart + i * (tabW + gap)
            tabRects[i].set(tl, ctrlTop, tl + tabW, ctrlTop + ctrlH)
            drawControl(canvas, tabRects[i], tabLabels[i], if (tabAngles[i] == activeAngle) accentArgb else panelArgb)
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

        drawQuad(canvas, pad, contentTop, leftColW, contentH)
        if (all) {
            if (calibrating) drawCalibrationRail(canvas, pad, contentTop + contentH, w, railH)
            return
        }
        val qp = quadPreview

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
                centerTextPaint.textSize = 18f * density
                when (cameraSource) {
                    AdasSource.CAMERA_YIELDED -> {
                        // Camera is held by another app — explicit message, not a black screen.
                        // ponytail: steeringAngle placeholder — when steering angle is available,
                        // pass it to drawRearParkingGuides; blocked on CAN frame decoding (docs/vehicle-signals.md:92).
                        centerTextPaint.color = amberArgb
                        drawText(
                            "Camera đang được ứng dụng khác sử dụng",
                            tmpRect.centerX(), tmpRect.centerY() - 12f * density, centerTextPaint,
                        )
                        centerTextPaint.textSize = 14f * density
                        centerTextPaint.color = inkDimArgb
                        drawText(
                            "Đang chờ camera được giải phóng…",
                            tmpRect.centerX(), tmpRect.centerY() + 12f * density, centerTextPaint,
                        )
                    }
                    else -> {
                        centerTextPaint.color = inkDimArgb
                        drawText("Đang kết nối luồng Camera 360…", tmpRect.centerX(), tmpRect.centerY(), centerTextPaint)
                    }
                }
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

    private fun drawControl(canvas: Canvas, rect: RectF, label: String, color: Int) {
        fillPaint.color = color
        canvas.drawRoundRect(rect, 12f * density, 12f * density, fillPaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 15f * density
        canvas.drawText(label, rect.centerX(), rect.centerY() + 5f * density, centerTextPaint)
    }

    private fun drawQuad(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) {
        val edited = if (pending.isEmpty()) calibrations else calibrations + pending
        val selected = selectedTile
        val swap = swapTarget
        val current = draft
        val layout = calibratedQuadLayout(w, h, if (current != null && selected != null) edited + (selected to current) else edited)
        val qp = quadPreview
        val config = qp?.sourceConfig
        canvas.withClip(x, y, x + w, y + h) {
            for (index in quadPaintOrder) {
                val (angle, r, warp) = layout[index]
                if (angle == null) {
                    tmpRect.set(x + r.left, y + r.top, x + r.right, y + r.bottom)
                    fillPaint.color = panelArgb
                    drawRect(tmpRect, fillPaint)
                    centerTextPaint.color = inkArgb
                    centerTextPaint.textSize = 20f * density
                    drawText("VF3", tmpRect.centerX(), tmpRect.centerY() + 7f * density, centerTextPaint)
                    continue
                }
                val cell = tileRects[tabAngles.indexOf(angle)]
                cell.set(x + r.left, y + r.top, x + r.right, y + r.bottom)
                val bitmap = when (angle) {
                    CameraViewAngle.FRONT -> qp?.front
                    CameraViewAngle.REAR -> qp?.rear
                    CameraViewAngle.LEFT -> qp?.left
                    CameraViewAngle.RIGHT -> qp?.right
                    CameraViewAngle.ALL_4 -> null
                }
                val inset = config?.let { insets[CameraQuadrant.fromIndex(it.cameraMap.quadrantOf(angle))] } ?: QuadTileInset.NONE
                // During drag-to-swap, lift the source tile (scale 1.04) to show it's being dragged.
                val isSwapSrc = swap != null && angle == selected
                val isSwapDst = swap != null && angle == swap
                val tileIdx = tabAngles.indexOf(angle)
                withSave {
                    if (isSwapSrc) scale(1.04f, 1.04f, cell.centerX(), cell.centerY())
                    translate(warp.dx * cell.width(), warp.dy * cell.height())
                    rotate(warp.rotDeg, cell.centerX(), cell.centerY())
                    scale(warp.scale, warp.scale, cell.centerX(), cell.centerY())
                    // Apply flip and base 90° rotation on top of fine-tune transforms.
                    if (warp.flipX) scale(-1f, 1f, cell.centerX(), cell.centerY())
                    if (warp.flipY) scale(1f, -1f, cell.centerX(), cell.centerY())
                    if (warp.baseRotDeg != 0) rotate(warp.baseRotDeg.toFloat(), cell.centerX(), cell.centerY())
                    if (bitmap != null && !bitmap.isRecycled) {
                        cropQuadSource(bitmap, cell, angle, inset)
                        drawBitmap(bitmap, srcRect, cell, bitmapPaint)
                    } else {
                        fillPaint.color = panelArgb
                        drawRect(cell, fillPaint)
                    }
                    if (calibrating && selected != null && angle != selected && !isSwapDst) {
                        fillPaint.color = 0x66000000
                        drawRect(cell, fillPaint)
                    }
                    if (calibrating && angle == selected && swap == null) {
                        strokePaint.color = accentArgb
                        strokePaint.strokeWidth = 2f * density
                        drawRect(cell, strokePaint)
                        centerTextPaint.color = Color.WHITE
                        centerTextPaint.textSize = 14f * density
                        fillPaint.color = 0xCC09101E.toInt()
                        val half = centerTextPaint.measureText(values) * 0.5f + 8f * density
                        drawRect(cell.centerX() - half, cell.centerY() - 14f * density,
                            cell.centerX() + half, cell.centerY() + 14f * density, fillPaint)
                        drawText(values, cell.centerX(), cell.centerY() + 5f * density, centerTextPaint)
                    }
                    // Drag-to-swap: bright accent border on source, green dashed border on target.
                    if (isSwapSrc) {
                        strokePaint.color = accentArgb
                        strokePaint.strokeWidth = 3f * density
                        drawRect(cell, strokePaint)
                    }
                    if (isSwapDst) {
                        strokePaint.color = greenArgb
                        strokePaint.strokeWidth = 3f * density
                        drawRect(cell, strokePaint)
                        centerTextPaint.color = greenArgb
                        centerTextPaint.textSize = 14f * density
                        drawText("⇄ Đổi chỗ", cell.centerX(), cell.centerY() + 5f * density, centerTextPaint)
                    }
                }
                // Draw calibration buttons outside the transformed withSave block so
                // they stay at fixed screen positions regardless of the tile warp.
                if (calibrating && swap == null && tileIdx in 0..3) {
                    val btnSz = 24f * density
                    val btnPad = 4f * density
                    val btnY = cell.bottom - btnPad - btnSz
                    val btnLabels = arrayOf("⟲", "⟳", "↔", "↕")
                    for (bi in 0..3) {
                        val bx = cell.left + btnPad + (btnSz + btnPad) * bi
                        tileButtonRects[tileIdx][bi].set(bx, btnY, bx + btnSz, btnY + btnSz)
                        fillPaint.color = if (
                            (bi == 2 && warp.flipX) || (bi == 3 && warp.flipY)
                        ) accentArgb else 0xCC1A2640.toInt()
                        drawRoundRect(tileButtonRects[tileIdx][bi], 4f * density, 4f * density, fillPaint)
                        centerTextPaint.color = Color.WHITE
                        centerTextPaint.textSize = 12f * density
                        drawText(btnLabels[bi], bx + btnSz * 0.5f, btnY + btnSz * 0.5f + 5f * density, centerTextPaint)
                    }
                }
            }
        }
    }

    // Crop the source before applying the affine. The drawn tile is never clipped to its old cell.
    private fun cropQuadSource(bitmap: Bitmap, cell: RectF, angle: CameraViewAngle, inset: QuadTileInset) {
        val roi = inset.crop(NormalizedRoi.FULL)
        val left = (roi.left * bitmap.width).roundToInt().coerceIn(0, bitmap.width - 1)
        val top = (roi.top * bitmap.height).roundToInt().coerceIn(0, bitmap.height - 1)
        val w = ((roi.right * bitmap.width).roundToInt() - left).coerceIn(1, bitmap.width - left)
        val h = ((roi.bottom * bitmap.height).roundToInt() - top).coerceIn(1, bitmap.height - top)
        val tx = centerCropTransform(w.toFloat(), h.toFloat(), cell.width(), cell.height())
        val sw = (cell.width() / tx.scale).roundToInt().coerceIn(1, w)
        val sh = (cell.height() / tx.scale).roundToInt().coerceIn(1, h)
        val sx = left + when (angle) {
            CameraViewAngle.LEFT -> w - sw
            CameraViewAngle.RIGHT -> 0
            else -> (w - sw) / 2
        }
        val sy = top + when (angle) {
            CameraViewAngle.FRONT -> h - sh
            CameraViewAngle.REAR -> 0
            else -> (h - sh) / 2
        }
        srcRect.set(sx, sy, sx + sw, sy + sh)
    }

    private fun drawCalibrationRail(canvas: Canvas, pad: Float, y: Float, w: Float, h: Float) {
        val top = y + 4f * density
        doneRect.set(w - pad - 88f * density, top, w - pad, y + h)
        drawControl(canvas, doneRect, "Xong", accentArgb)
        resetRect.setEmpty()
        val selected = selectedTile
        if (selected != null) {
            resetRect.set(doneRect.left - 164f * density, top, doneRect.left - 6f * density, y + h)
            drawControl(canvas, resetRect, "Đặt lại cam này", panelArgb)
        }
        textPaint.color = inkArgb
        textPaint.textSize = 15f * density
        val label = if (selected == null) "Chạm một cam · kéo, chụm hoặc xoay bằng hai ngón"
            else "${tabLabels[tabAngles.indexOf(selected)]}   $values"
        canvas.drawText(label, pad, y + h * 0.5f + 6f * density, textPaint)
    }

    private fun currentWarp(angle: CameraViewAngle) = pending[angle] ?: calibrations[angle] ?: QuadTileCalibration.IDENTITY

    private fun refreshValues() {
        val angle = selectedTile ?: return
        val v = draft ?: currentWarp(angle)
        values = String.format(Locale.US, "%.2f× · %.1f° · X %+.1f%% · Y %+.1f%%", v.scale, v.rotDeg, v.dx * 100f, v.dy * 100f)
    }

    private fun clearGesture() {
        gesture?.recycle()
        gesture = null
        draft = null
        swapTarget = null
    }

    private fun rememberPointers(event: MotionEvent) {
        gesture?.recycle()
        gesture = MotionEvent.obtainNoHistory(event)
    }

    private fun moveTile(event: MotionEvent) {
        val prev = gesture ?: return
        val angle = selectedTile ?: return
        val old = draft ?: return
        val cell = tileRects[tabAngles.indexOf(angle)]
        // Do not jump if a finger was added or removed; rebase to the new pointer pair.
        if (event.pointerCount == prev.pointerCount && cell.width() > 0f && cell.height() > 0f) {
            val dx = event.x - prev.x
            val dy = event.y - prev.y
            if (event.pointerCount == 1) {
                draft = old.adjust(dx / cell.width(), dy / cell.height(), 1f, 0f)
            } else {
                val ax = prev.getX(1) - prev.x
                val ay = prev.getY(1) - prev.y
                val bx = event.getX(1) - event.x
                val by = event.getY(1) - event.y
                val span = hypot(ax, ay)
                val zoom = if (span > 1f) hypot(bx, by) / span else 1f
                val deg = Math.toDegrees(atan2(ax * by - ay * bx, ax * bx + ay * by).toDouble()).toFloat()
                draft = old.adjust(
                    (dx + event.getX(1) - prev.getX(1)) * 0.5f / cell.width(),
                    (dy + event.getY(1) - prev.getY(1)) * 0.5f / cell.height(), zoom, deg,
                )
            }
            refreshValues()
            invalidate()
        }
        rememberPointers(event)
    }

    private fun commitWarp(angle: CameraViewAngle, warp: QuadTileCalibration) {
        if (warp == currentWarp(angle)) return
        pending[angle] = warp
        onCalibrateTile(angle, warp)
        refreshValues()
        invalidate()
    }

    /** Crisp 3-zone static reverse parking guide lines (Red 0.5m, Amber 1.5m, Green 3m). */
    private fun drawRearParkingGuides(canvas: Canvas, rect: RectF) {
        val w = rect.width()
        val h = rect.height()
        // ponytail: steeringAngleDeg: Float = 0f — named place for future steering-angle-driven
        // guide lines. Defaults to straight (0°) until CAN frame decoding for the VF3 steering
        // angle signal is available (blocked: docs/vehicle-signals.md:92, different CAN frame type).
        // When the angle is known: pass it here and skew xTopL/xTopR proportionally.
        @Suppress("UNUSED_VARIABLE") val steeringAngleDeg = 0f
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
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (calibrating) {
                val tile = tileRects.indexOfFirst { it.contains(x, y) }
                if (tile >= 0) {
                    val angle = tabAngles[tile]
                    selectedTile = angle
                    swapTarget = null
                    draft = currentWarp(angle)
                    rememberPointers(event)
                    refreshValues()
                    invalidate()
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                // Multi-touch means calibration (pinch/rotate), not drag-to-swap.
                swapTarget = null
                if (draft != null) rememberPointers(event)
            }
            MotionEvent.ACTION_MOVE -> if (draft != null) {
                val src = selectedTile
                // Single-finger drag crossing into another non-null tile triggers swap preview.
                if (src != null && event.pointerCount == 1) {
                    val overTile = tileRects.indexOfFirst { it.contains(x, y) }
                    val overAngle = if (overTile >= 0) tabAngles[overTile] else null
                    val newSwapTarget = if (overAngle != null && overAngle != src) overAngle else null
                    if (newSwapTarget != swapTarget) {
                        swapTarget = newSwapTarget
                        invalidate()
                    }
                }
                if (swapTarget == null) moveTile(event)
            }
            MotionEvent.ACTION_CANCEL -> {
                swapTarget = null
                clearGesture()
                refreshValues()
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val angle = selectedTile
                val warp = draft
                val swap = swapTarget
                swapTarget = null
                clearGesture()
                if (angle != null && swap != null) {
                    // Cross-tile drag: swap cameras, discard the in-progress warp.
                    onSwapTiles(angle, swap)
                    return true
                }
                // Check calibration action buttons before committing a warp.
                if (calibrating && swap == null) {
                    for (tileIdx in 0..3) {
                        for (bi in 0..3) {
                            if (tileButtonRects[tileIdx][bi].contains(x, y)) {
                                val tileAngle = tabAngles[tileIdx]
                                val cur = currentWarp(tileAngle)
                                val updated = when (bi) {
                                    0 -> cur.withBaseRotStep(-90)
                                    1 -> cur.withBaseRotStep(+90)
                                    2 -> cur.withFlipXToggled()
                                    3 -> cur.withFlipYToggled()
                                    else -> cur
                                }
                                commitWarp(tileAngle, updated)
                                return true
                            }
                        }
                    }
                }
                if (angle != null && warp != null) {
                    commitWarp(angle, warp)
                    return true
                }
                performClick()
                when {
                    closeRect.contains(x, y) -> onClose()
                    stock360Rect.contains(x, y) -> onOpenStock360()
                    calibrating && doneRect.contains(x, y) -> {
                        calibrating = false
                        selectedTile = null
                        invalidate()
                    }
                    calibrating && angle != null && resetRect.contains(x, y) -> commitWarp(angle, QuadTileCalibration.IDENTITY)
                    calibrateRect.contains(x, y) -> {
                        calibrating = !calibrating
                        selectedTile = null
                        invalidate()
                    }
                    else -> {
                        val tab = tabRects.indexOfFirst { it.contains(x, y) }
                        val tile = if (!calibrating) tileRects.indexOfFirst { it.contains(x, y) } else -1
                        (if (tab >= 0) tab else tile).takeIf { it >= 0 }?.let { onSelectAngle(tabAngles[it]) }
                    }
                }
            }
        }
        return true
    }
}
