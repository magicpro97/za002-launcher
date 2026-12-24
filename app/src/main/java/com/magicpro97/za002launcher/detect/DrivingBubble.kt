package com.magicpro97.za002launcher.detect

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.ui.LauncherPalette
import com.magicpro97.za002launcher.ui.LocalLauncherPalette
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.ui.DrivingStatusBar
import com.magicpro97.za002launcher.ui.DrivingStatusSnapshot
import com.magicpro97.za002launcher.ui.STATUS_BAR_H_DP
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private const val BUBBLE_ESTIMATED_W_DP = 352
private const val BUBBLE_EDGE_MARGIN_DP = 24

internal data class DrivingBubbleDecision(val visible: Boolean, val dismissed: Boolean)

/**
 * Visibility rule for the background driving bubble. Dismissal resets as soon as the launcher is
 * foreground again, so the next external app gets a bubble back. Pure for JVM tests.
 */
internal fun decideDrivingBubble(
    dismissed: Boolean,
    launcherForeground: Boolean,
    reversing: Boolean,
    canDrawOverlays: Boolean,
): DrivingBubbleDecision {
    val nextDismissed = if (launcherForeground) false else dismissed
    val visible = !launcherForeground && !reversing && canDrawOverlays && !nextDismissed
    return DrivingBubbleDecision(visible, nextDismissed)
}

/**
 * Floating driving strip shown over another app while the launcher is paused. Reuses the existing
 * `TYPE_APPLICATION_OVERLAY` + `SYSTEM_ALERT_WINDOW` permission (same as the camera overlays).
 * Visible state is driven by the Activity foreground lifecycle ([LauncherWindow] `foreground`) and
 * reverse gear ([GearSource] `reverseChanges`); no polling.
 */
internal class DrivingBubbleHost(
    private val context: Context,
    private val launcherWindow: LauncherWindow,
    private val gearSource: GearSource,
    private val scope: CoroutineScope,
    private val sample: StateFlow<DrivingStatusSnapshot>,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val dismissed = MutableStateFlow(false)
    private val collapsed = MutableStateFlow(false)
    private var params: WindowManager.LayoutParams? = null
    private var view: DrivingBubbleLayout? = null
    private var shown = false

    private val job = scope.launch {
        combine(
            launcherWindow.foreground,
            gearSource.reverseChanges,
            dismissed,
        ) { foreground, reversing, isDismissed ->
            decideDrivingBubble(
                dismissed = isDismissed,
                launcherForeground = foreground,
                reversing = reversing,
                canDrawOverlays = Settings.canDrawOverlays(context),
            )
        }.collect { decision ->
            if (decision.dismissed != dismissed.value) dismissed.value = decision.dismissed
            if (decision.visible) show() else hide()
        }
    }

    private fun show() {
        if (shown) return
        val bubble = DrivingBubbleLayout(
            context = context,
            sampleFlow = sample,
            collapsedFlow = collapsed,
            onToggleCollapsed = { collapsed.value = !collapsed.value },
            onDismiss = { dismissed.value = true },
            onDrag = ::moveBy,
        )
        val density = context.resources.displayMetrics.density
        val screenW = context.resources.displayMetrics.widthPixels
        val windowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenW - (BUBBLE_ESTIMATED_W_DP * density).toInt() - (BUBBLE_EDGE_MARGIN_DP * density).toInt())
                .coerceAtLeast(0)
            y = (BUBBLE_EDGE_MARGIN_DP * density).toInt()
        }
        // ponytail: silently skip when the OEM rejects the overlay; next state change retries.
        try {
            windowManager.addView(bubble, windowParams)
            view = bubble
            params = windowParams
            shown = true
        } catch (_: Throwable) {
            // Overlay window rejected; the next foreground/reverse change re-evaluates.
        }
    }

    private fun hide() {
        val bubble = view ?: return
        view = null
        params = null
        shown = false
        try {
            windowManager.removeViewImmediate(bubble)
        } catch (_: Throwable) {
            // Already detached by the window manager.
        }
    }

    private fun moveBy(dx: Float, dy: Float) {
        val bubble = view ?: return
        val windowParams = params ?: return
        val metrics = context.resources.displayMetrics
        windowParams.x = (windowParams.x + dx.roundToInt())
            .coerceIn(0, (metrics.widthPixels - bubble.width).coerceAtLeast(0))
        windowParams.y = (windowParams.y + dy.roundToInt())
            .coerceIn(0, (metrics.heightPixels - bubble.height).coerceAtLeast(0))
        try {
            windowManager.updateViewLayout(bubble, windowParams)
        } catch (_: Throwable) {
            // Overlay gone between frames; hide() will clean up on the next state change.
        }
    }

    fun destroy() {
        job.cancel()
        hide()
    }
}

private val BUBBLE_BACKDROP = Color(0xF20B111B)
private val BUBBLE_PANEL = Color(0xF2141B26)
private val BUBBLE_BORDER = Color(0x66FFFFFF)

/** Always-dark, high-contrast tokens so the bubble reads over any fullscreen app. */
private val BUBBLE_PALETTE = LauncherPalette(
    isNight = true,
    background = Color(0xFF0B111B),
    appCard = BUBBLE_PANEL,
    ink = Color.White,
    inkDim = Color(0xFF9AA7B8),
    green = Color(0xFF4ADE80),
    panel = BUBBLE_PANEL,
    glyph = Color.White,
    seam = Color(0xFF0B111B),
    accent = Color(0xFF60A5FA),
    info = Color(0xFF7DD3FC),
    amber = Color(0xFFFBBF24),
    danger = Color(0xFFFF6B6B),
    actionFill = Color(0xFF1E293B),
    onAccent = Color.White,
    track = Color(0xFF1E293B),
    calendarHighlight = Color(0x332E7BD6),
    thumbnailBackdrop = Color(0xCC0B1221),
)

/** WindowManager root for the bubble; owns a lifecycle so Compose can collect the 3 Hz snapshot. */
internal class DrivingBubbleLayout(
    context: Context,
    sampleFlow: StateFlow<DrivingStatusSnapshot>,
    collapsedFlow: StateFlow<Boolean>,
    onToggleCollapsed: () -> Unit,
    onDismiss: () -> Unit,
    onDrag: (Float, Float) -> Unit,
) : FrameLayout(context) {
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private val content = ComposeView(context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent {
            DrivingBubble(
                sampleFlow = sampleFlow,
                collapsedFlow = collapsedFlow,
                onToggleCollapsed = onToggleCollapsed,
                onDismiss = onDismiss,
                onDrag = onDrag,
            )
        }
    }

    init {
        addView(content, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    override fun onAttachedToWindow() {
        val owner = OverlayLifecycleOwner().also {
            setViewTreeLifecycleOwner(it)
            setViewTreeSavedStateRegistryOwner(it)
            it.attach()
        }
        lifecycleOwner = owner
        super.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        content.disposeComposition()
        super.onDetachedFromWindow()
        lifecycleOwner?.detach()
        lifecycleOwner = null
    }
}

@Composable
private fun DrivingBubble(
    sampleFlow: StateFlow<DrivingStatusSnapshot>,
    collapsedFlow: StateFlow<Boolean>,
    onToggleCollapsed: () -> Unit,
    onDismiss: () -> Unit,
    onDrag: (Float, Float) -> Unit,
) {
    val snapshot by sampleFlow.collectAsStateWithLifecycle()
    val collapsed by collapsedFlow.collectAsStateWithLifecycle()
    val dragModifier = Modifier.pointerInput(Unit) {
        detectDragGestures { change, dragAmount ->
            change.consume()
            onDrag(dragAmount.x, dragAmount.y)
        }
    }
    CompositionLocalProvider(LocalLauncherPalette provides BUBBLE_PALETTE) {
        val shape = RoundedCornerShape(18.dp)
        Row(
            Modifier
                .clip(shape)
                .background(BUBBLE_BACKDROP, shape)
                .border(1.dp, BUBBLE_BORDER, shape)
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (collapsed) {
                val ink = when {
                    snapshot.status.stale -> BUBBLE_PALETTE.inkDim
                    snapshot.overspeed -> BUBBLE_PALETTE.danger
                    else -> Color.White
                }
                Row(
                    Modifier
                        .height(STATUS_BAR_H_DP.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(BUBBLE_PANEL, RoundedCornerShape(14.dp))
                        .then(dragModifier)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = snapshot.status.speedText,
                        color = ink,
                        fontSize = 36.sp,
                        lineHeight = 40.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    Text(
                        text = stringResource(R.string.unit_kmh),
                        color = ink,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
                    )
                }
            } else {
                DrivingStatusBar(snapshot = snapshot, modifier = dragModifier)
            }
            BubbleAction(
                label = if (collapsed) "▸" else "▾",
                description = stringResource(
                    if (collapsed) R.string.cd_driving_bubble_expand else R.string.cd_driving_bubble_collapse,
                ),
                onClick = onToggleCollapsed,
            )
            BubbleAction(
                label = "×",
                description = stringResource(R.string.cd_driving_bubble_dismiss),
                tint = BUBBLE_PALETTE.danger,
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun BubbleAction(
    label: String,
    description: String,
    onClick: () -> Unit,
    tint: Color = Color.White,
) {
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 22.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}
