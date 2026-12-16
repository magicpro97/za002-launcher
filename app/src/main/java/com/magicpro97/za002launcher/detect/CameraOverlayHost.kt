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
import com.magicpro97.za002launcher.CarColor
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
    private val onRotateCamera: (CameraViewAngle, Int) -> Unit = { _, _ -> },
    private val onToggleFlipX: (CameraViewAngle) -> Unit = {},
    private val onToggleFlipY: (CameraViewAngle) -> Unit = {},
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
            onRotateCamera = onRotateCamera,
            onToggleFlipX = onToggleFlipX,
            onToggleFlipY = onToggleFlipY,
            onOpenStock360 = onOpenStock360,
        )
        val added = runCatching {
            manager.addView(view, params)
            true
        }.getOrDefault(false)
        if (!added) return false

        view.updateCalibration(uiState.value.quadTileCalibrations, uiState.value.quadTileInsets)
        view.updateCameraMap(CameraPreviewBridge.quadConfig.cameraMap)
        view.updateCarColor(uiState.value.carColor)
        full360View = view
        full360CollectorJob?.cancel()
        full360CollectorJob = scope.launch {
            launch {
                uiState.collect {
                    view.updateCalibration(it.quadTileCalibrations, it.quadTileInsets)
                    view.updateCameraMap(it.cameraMap)
                    view.updateCarColor(it.carColor)
                }
            }
            launch {
                CameraPreviewBridge.quadConfigFlow.collect { cfg ->
                    full360View?.updateCameraMap(cfg.cameraMap)
                }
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
            val sideAngle = side.toCameraViewAngleOrNull() ?: CameraViewAngle.LEFT
            val (focusU, focusV) = defaultQuadSourceFocus(sideAngle, bmp.width.toFloat(), bmp.height.toFloat())
            val tx = focusedCropTransform(bmp.width.toFloat(), bmp.height.toFloat(), w, vidH, focusU, focusV)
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
    private val onRotateCamera: (CameraViewAngle, Int) -> Unit = { _, _ -> },
    private val onToggleFlipX: (CameraViewAngle) -> Unit = {},
    private val onToggleFlipY: (CameraViewAngle) -> Unit = {},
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
    private val regionPath = Path()
    private val quadRenderer = QuadTwoPieceRenderer()
    private val vf3Paints = Vf3CarPaintSet()
    private var carColor: CarColor = CarColor.YELLOW
    private var quadOriginX = 0f
    private var quadOriginY = 0f
    private var quadWidth = 0f
    private var quadHeight = 0f
    private var quadLayout: QuadTwoPieceLayout? = null

    // Cached touch hit-rects updated on each layout/draw
    private val closeRect = RectF()
    private val stock360Rect = RectF()
    private val calibrateRect = RectF()
    private val railRect = RectF()
    private val rotCcwRect = RectF()
    private val rotCwRect = RectF()
    private val flipXRect = RectF()
    private val flipYRect = RectF()
    private val resetRect = RectF()
    private val doneRect = RectF()
    private val tabRects = Array(5) { RectF() }
    private var cameraMap: CameraMap = CameraPreviewBridge.quadConfig.cameraMap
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
    private val tabAngles = arrayOf(
        CameraViewAngle.FRONT,
        CameraViewAngle.REAR,
        CameraViewAngle.LEFT,
        CameraViewAngle.RIGHT,
        CameraViewAngle.ALL_4,
    )
    private val tabLabels = arrayOf("Trước", "Sau", "Trái", "Phải", "4 Cam")
    private val railAngleLabels = arrayOf("TRƯỚC", "SAU", "TRÁI", "PHẢI")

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

    fun updateCameraMap(map: CameraMap) {
        if (cameraMap == map) return
        cameraMap = map
        invalidate()
    }

    fun updateCarColor(color: CarColor) {
        if (carColor == color) return
        carColor = color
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
        quadRenderer.release()
        quadPreview = null
        mainPreview = null
        latestDetect = null
    }

    override fun onDetachedFromWindow() {
        quadRenderer.release()
        super.onDetachedFromWindow()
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
        val railH = if (calibrating) 64f * density else 0f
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
        calibrateRect.set(stock360Rect.left - gap - calibrateW, ctrlTop, stock360Rect.left - gap, ctrlTop + ctrlH)
        drawControl(canvas, calibrateRect, "Căn chỉnh", if (calibrating) accentArgb else panelArgb)
        val tabsEnd = calibrateRect.left - gap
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
        if (!all) {
            val qp = quadPreview

            // Right column: Large active camera view (canonical upright, never fine-tuned with 4-cam warp)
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
            }

            // Corner angle badge drawn outside clipPath so HWUI never culls text/pill over clipPath.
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
            canvas.drawRoundRect(
                tmpRect.left + 14f * density,
                tmpRect.top + 14f * density,
                tmpRect.left + 14f * density + badgeW,
                tmpRect.top + 14f * density + badgeH,
                10f * density,
                10f * density,
                fillPaint,
            )
            textPaint.color = Color.WHITE
            canvas.drawText(angleLabel, tmpRect.left + 28f * density, tmpRect.top + 36f * density, textPaint)

            strokePaint.color = if (activeAngle == CameraViewAngle.REAR) amberArgb else accentArgb
            strokePaint.strokeWidth = 2f * density
            canvas.drawRoundRect(tmpRect, 18f * density, 18f * density, strokePaint)
        }

        // Calibration rail ALWAYS drawn LAST on top of z-order, outside tileRects & right column.
        if (calibrating) {
            drawCalibrationRail(canvas, pad, h - railH, w, railH)
        } else {
            railRect.setEmpty()
            rotCcwRect.setEmpty()
            rotCwRect.setEmpty()
            flipXRect.setEmpty()
            flipYRect.setEmpty()
            resetRect.setEmpty()
            doneRect.setEmpty()
        }
    }

    private fun drawControl(canvas: Canvas, rect: RectF, label: String, color: Int) {
        fillPaint.color = color
        canvas.drawRoundRect(rect, 12f * density, 12f * density, fillPaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 15f * density
        canvas.drawText(label, rect.centerX(), rect.centerY() + 5f * density, centerTextPaint)
    }

    private fun drawQuad(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) {
        quadOriginX = x
        quadOriginY = y
        quadWidth = w
        quadHeight = h

        val edited = if (pending.isEmpty()) calibrations else calibrations + pending
        val selected = effectiveCalibrationAngle()
        val swap = swapTarget
        val current = draft
        val activeCalibrations = if (current != null && selectedTile != null) {
            edited + (selectedTile!! to current)
        } else {
            edited
        }
        val qp = quadPreview
        val activeMap = qp?.sourceConfig?.cameraMap ?: cameraMap
        val showFullReadout = activeAngle == CameraViewAngle.ALL_4

        val layout = quadRenderer.drawComposite(
            canvas = canvas,
            originX = x,
            originY = y,
            width = w,
            height = h,
            bitmaps = { angle ->
                when (angle) {
                    CameraViewAngle.FRONT -> qp?.front
                    CameraViewAngle.REAR -> qp?.rear
                    CameraViewAngle.LEFT -> qp?.left
                    CameraViewAngle.RIGHT -> qp?.right
                    CameraViewAngle.ALL_4 -> null
                }
            },
            insets = { angle ->
                insets[CameraQuadrant.fromIndex(activeMap.quadrantOf(angle))] ?: QuadTileInset.NONE
            },
            calibrations = { angle ->
                activeCalibrations[angle] ?: QuadTileCalibration.IDENTITY
            },
            placeholderArgb = panelArgb,
            calibrating = calibrating,
        )
        quadLayout = layout

        // Calibration dim / active border / swap highlights strictly along each 2-piece polygon.
        if (calibrating) {
            for (region in layout.regionsInPaintOrder) {
                val angle = region.angle
                val isSwapSrc = swap != null && angle == selectedTile
                val isSwapDst = swap != null && angle == swap
                if (angle != selected && !isSwapDst) {
                    setPolygonPath(regionPath, x, y, region.polygon)
                    fillPaint.color = 0x66000000
                    canvas.drawPath(regionPath, fillPaint)
                }
                if (isSwapSrc) {
                    setPolygonPath(regionPath, x, y, region.polygon)
                    fillPaint.color = 0x333378FF
                    canvas.drawPath(regionPath, fillPaint)
                    strokePaint.color = accentArgb
                    strokePaint.strokeWidth = 3f * density
                    canvas.drawPath(regionPath, strokePaint)
                }
                if (isSwapDst) {
                    setPolygonPath(regionPath, x, y, region.polygon)
                    fillPaint.color = 0x3322C55E
                    canvas.drawPath(regionPath, fillPaint)
                    strokePaint.color = greenArgb
                    strokePaint.strokeWidth = 3f * density
                    canvas.drawPath(regionPath, strokePaint)
                }
            }
            if (swap == null) {
                val selRegion = layout.region(selected)
                setPolygonPath(regionPath, x, y, selRegion.polygon)
                strokePaint.color = accentArgb
                strokePaint.strokeWidth = 2.5f * density
                canvas.drawPath(regionPath, strokePaint)
            }
        }

        // Transparent-background top-down VF3 car centered over the 2-piece composite.
        val car = layout.centerCar
        val carRectAbs = RegionRect(
            left = x + car.left,
            top = y + car.top,
            right = x + car.right,
            bottom = y + car.bottom,
        )
        drawTopDownVf3Car(
            canvas = canvas,
            rect = carRectAbs,
            bodyArgb = carColor.swatch.toArgb(),
            leftSignal = false,
            rightSignal = false,
            blinkAlpha = 0f,
            density = density,
            paints = vf3Paints,
        )

        // Calibration readout pills drawn last at visibleAnchor so they are never obscured by the VF3 car.
        if (calibrating) {
            if (swap == null) {
                val selRegion = layout.region(selected)
                val slot = cameraMap.slot(selected)
                val info = buildString {
                    append("Cam ${slot.quadrant} · ${slot.rotationDeg}°")
                    if (slot.flipX) append(" · Lật H")
                    if (slot.flipY) append(" · Lật V")
                }
                val anchorX = x + selRegion.visibleAnchor.x
                val anchorY = y + selRegion.visibleAnchor.y

                textPaint.textSize = 12f * density
                val infoW = textPaint.measureText(info) + 14f * density
                val infoH = 22f * density
                val infoL = (x + selRegion.bounds.right - infoW - 8f * density)
                    .coerceIn(x + 6f * density, (x + w - infoW - 6f * density).coerceAtLeast(x + 6f * density))
                val infoT = (y + selRegion.bounds.top + 8f * density)
                    .coerceIn(y + 6f * density, (y + h - infoH - 6f * density).coerceAtLeast(y + 6f * density))
                fillPaint.color = 0xCC09101E.toInt()
                canvas.drawRoundRect(infoL, infoT, infoL + infoW, infoT + infoH, 6f * density, 6f * density, fillPaint)
                textPaint.color = Color.WHITE
                canvas.drawText(info, infoL + 7f * density, infoT + 15f * density, textPaint)

                if (showFullReadout && values.isNotEmpty()) {
                    centerTextPaint.color = Color.WHITE
                    centerTextPaint.textSize = 14f * density
                    fillPaint.color = 0xCC09101E.toInt()
                    val half = centerTextPaint.measureText(values) * 0.5f + 10f * density
                    val pillCx = anchorX.coerceIn(x + half + 6f * density, (x + w - half - 6f * density).coerceAtLeast(x + half + 6f * density))
                    val pillCy = anchorY.coerceIn(y + 18f * density, (y + h - 18f * density).coerceAtLeast(y + 18f * density))
                    canvas.drawRoundRect(
                        pillCx - half,
                        pillCy - 14f * density,
                        pillCx + half,
                        pillCy + 14f * density,
                        8f * density,
                        8f * density,
                        fillPaint,
                    )
                    canvas.drawText(values, pillCx, pillCy + 5f * density, centerTextPaint)
                }
            } else {
                val dstRegion = layout.region(swap)
                val ax = x + dstRegion.visibleAnchor.x
                val ay = y + dstRegion.visibleAnchor.y
                centerTextPaint.color = Color.WHITE
                centerTextPaint.textSize = 14f * density
                fillPaint.color = 0xDD15803D.toInt()
                val tag = "Đổi chỗ"
                val half = centerTextPaint.measureText(tag) * 0.5f + 12f * density
                canvas.drawRoundRect(
                    ax - half,
                    ay - 14f * density,
                    ax + half,
                    ay + 14f * density,
                    8f * density,
                    8f * density,
                    fillPaint,
                )
                canvas.drawText(tag, ax, ay + 5f * density, centerTextPaint)
            }
        }
    }

    private fun hitQuadAngle(px: Float, py: Float): CameraViewAngle? =
        hitTestQuadRegion(px - quadOriginX, py - quadOriginY, quadWidth, quadHeight)

    private fun hitCenterCar(px: Float, py: Float): Boolean =
        quadLayout?.centerCar?.containsPoint(px - quadOriginX, py - quadOriginY) == true

    private fun effectiveCalibrationAngle(): CameraViewAngle =
        selectedTile ?: if (activeAngle == CameraViewAngle.ALL_4) CameraViewAngle.FRONT else activeAngle

    private fun drawCalibrationRail(canvas: Canvas, pad: Float, y: Float, w: Float, h: Float) {
        railRect.set(0f, y, w, y + h)
        fillPaint.color = 0xF50A1222.toInt()
        canvas.drawRect(railRect, fillPaint)
        strokePaint.color = 0x6694A3B8
        strokePaint.strokeWidth = 1.5f * density
        canvas.drawLine(0f, y, w, y, strokePaint)

        val target = effectiveCalibrationAngle()
        val slot = cameraMap.slot(target)
        val btnH = (h - 14f * density).coerceAtLeast(48f * density)
        val btnTop = y + (h - btnH) * 0.5f
        val btnBot = btnTop + btnH
        val gap = 8f * density

        val baseWidths = floatArrayOf(114f, 114f, 118f, 104f, 94f, 88f)
        val totalBasePx = (baseWidths.sum() + gap / density * 5f) * density
        val maxButtonsPx = (w - pad * 2f - 220f * density).coerceAtLeast(360f * density)
        val widthScale = minOf(1f, maxButtonsPx / totalBasePx)

        val wRotCcw = baseWidths[0] * density * widthScale
        val wRotCw = baseWidths[1] * density * widthScale
        val wFlipX = baseWidths[2] * density * widthScale
        val wFlipY = baseWidths[3] * density * widthScale
        val wReset = baseWidths[4] * density * widthScale
        val wDone = baseWidths[5] * density * widthScale

        var right = w - pad
        doneRect.set(right - wDone, btnTop, right, btnBot)
        right = doneRect.left - gap
        resetRect.set(right - wReset, btnTop, right, btnBot)
        right = resetRect.left - gap
        flipYRect.set(right - wFlipY, btnTop, right, btnBot)
        right = flipYRect.left - gap
        flipXRect.set(right - wFlipX, btnTop, right, btnBot)
        right = flipXRect.left - gap
        rotCwRect.set(right - wRotCw, btnTop, right, btnBot)
        right = rotCwRect.left - gap
        rotCcwRect.set(right - wRotCcw, btnTop, right, btnBot)

        drawRailButton(canvas, rotCcwRect, "Xoay -90°", panelArgb, 0x99CBD5E1.toInt())
        drawRailButton(canvas, rotCwRect, "Xoay +90°", panelArgb, 0x99CBD5E1.toInt())
        drawRailButton(
            canvas,
            flipXRect,
            "Lật ngang",
            if (slot.flipX) accentArgb else panelArgb,
            if (slot.flipX) Color.WHITE else 0x99CBD5E1.toInt(),
        )
        drawRailButton(
            canvas,
            flipYRect,
            "Lật dọc",
            if (slot.flipY) accentArgb else panelArgb,
            if (slot.flipY) Color.WHITE else 0x99CBD5E1.toInt(),
        )
        drawRailButton(canvas, resetRect, "Đặt lại", panelArgb, 0x99CBD5E1.toInt())
        drawRailButton(canvas, doneRect, "Xong", accentArgb, Color.WHITE)

        val angleIdx = tabAngles.indexOf(target).coerceIn(0, 3)
        val labelMaxW = (rotCcwRect.left - pad - 12f * density).coerceAtLeast(80f * density)
        val summary = buildString {
            append("${railAngleLabels[angleIdx]} · Cam ${slot.quadrant} · ${slot.rotationDeg}°")
            if (slot.flipX) append(" · Lật ngang")
            if (slot.flipY) append(" · Lật dọc")
        }
        val subHint = if (activeAngle == CameraViewAngle.ALL_4 && values.isNotEmpty()) {
            values
        } else {
            "Xoay 90° hoặc lật gương áp dụng đồng bộ mọi màn hình"
        }
        textPaint.color = inkArgb
        textPaint.textSize = 15f * density
        canvas.drawText(fitText(summary, labelMaxW, textPaint), pad, y + h * 0.42f + 2f * density, textPaint)
        textPaint.color = inkDimArgb
        textPaint.textSize = 12f * density
        canvas.drawText(fitText(subHint, labelMaxW, textPaint), pad, y + h * 0.78f + 2f * density, textPaint)
    }

    private fun fitText(text: String, maxWidth: Float, paint: Paint): String {
        val count = paint.breakText(text, true, maxWidth, null)
        return if (count >= text.length) text else text.substring(0, (count - 1).coerceAtLeast(0)) + "…"
    }

    private fun drawRailButton(canvas: Canvas, rect: RectF, label: String, fillColor: Int, borderColor: Int) {
        fillPaint.color = fillColor
        canvas.drawRoundRect(rect, 12f * density, 12f * density, fillPaint)
        strokePaint.color = borderColor
        strokePaint.strokeWidth = 1.5f * density
        canvas.drawRoundRect(rect, 12f * density, 12f * density, strokePaint)
        centerTextPaint.color = Color.WHITE
        centerTextPaint.textSize = 14f * density
        canvas.drawText(label, rect.centerX(), rect.centerY() + 5f * density, centerTextPaint)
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
        val bounds = quadLayout?.region(angle)?.bounds ?: return
        // Do not jump if a finger was added or removed; rebase to the new pointer pair.
        if (event.pointerCount == prev.pointerCount && bounds.width > 0f && bounds.height > 0f) {
            val dx = event.x - prev.x
            val dy = event.y - prev.y
            if (event.pointerCount == 1) {
                draft = old.adjust(dx / bounds.width, dy / bounds.height, 1f, 0f)
            } else {
                val ax = prev.getX(1) - prev.x
                val ay = prev.getY(1) - prev.y
                val bx = event.getX(1) - event.x
                val by = event.getY(1) - event.y
                val span = hypot(ax, ay)
                val zoom = if (span > 1f) hypot(bx, by) / span else 1f
                val deg = Math.toDegrees(atan2(ax * by - ay * bx, ax * bx + ay * by).toDouble()).toFloat()
                draft = old.adjust(
                    (dx + event.getX(1) - prev.getX(1)) * 0.5f / bounds.width,
                    (dy + event.getY(1) - prev.getY(1)) * 0.5f / bounds.height, zoom, deg,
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
            MotionEvent.ACTION_DOWN -> if (calibrating && !railRect.contains(x, y)) {
                val angle = hitQuadAngle(x, y)
                if (angle != null) {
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
                // Single-finger drag crossing into another 2-piece region triggers swap preview.
                if (src != null && event.pointerCount == 1) {
                    val overAngle = hitQuadAngle(x, y)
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
                if (angle != null && warp != null) {
                    commitWarp(angle, warp)
                    return true
                }
                performClick()
                val target = effectiveCalibrationAngle()
                when {
                    closeRect.contains(x, y) -> onClose()
                    stock360Rect.contains(x, y) -> onOpenStock360()
                    calibrating && doneRect.contains(x, y) -> {
                        calibrating = false
                        selectedTile = null
                        invalidate()
                    }
                    calibrating && rotCcwRect.contains(x, y) -> onRotateCamera(target, -90)
                    calibrating && rotCwRect.contains(x, y) -> onRotateCamera(target, +90)
                    calibrating && flipXRect.contains(x, y) -> onToggleFlipX(target)
                    calibrating && flipYRect.contains(x, y) -> onToggleFlipY(target)
                    calibrating && resetRect.contains(x, y) -> commitWarp(target, QuadTileCalibration.IDENTITY)
                    calibrateRect.contains(x, y) -> {
                        calibrating = !calibrating
                        selectedTile = if (calibrating) {
                            if (activeAngle == CameraViewAngle.ALL_4) CameraViewAngle.FRONT else activeAngle
                        } else null
                        if (calibrating) refreshValues()
                        invalidate()
                    }
                    else -> {
                        val tab = tabRects.indexOfFirst { it.contains(x, y) }
                        when {
                            tab >= 0 -> onSelectAngle(tabAngles[tab])
                            !calibrating && hitCenterCar(x, y) -> onSelectAngle(CameraViewAngle.ALL_4)
                            !calibrating -> hitQuadAngle(x, y)?.let(onSelectAngle)
                        }
                    }
                }
            }
        }
        return true
    }
}
