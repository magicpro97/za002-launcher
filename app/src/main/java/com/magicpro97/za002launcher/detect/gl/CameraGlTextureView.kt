package com.magicpro97.za002launcher.detect.gl

import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.di.applicationLog
import android.content.Context
import android.graphics.SurfaceTexture
import android.util.Log
import android.view.TextureView
import android.view.View
import android.view.ViewTreeObserver
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.camera.CameraDrawStats
import com.magicpro97.za002launcher.camera.StageWindow
import com.magicpro97.za002launcher.camera.CameraFreshness
import com.magicpro97.za002launcher.camera.CameraFreshnessWatchdog
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView

internal class CameraTargetTextureView(
    context: Context,
    private val id: GlTargetId,
    val engine: CameraGlEngine = context.appEntryPoints().cameraGlEngine(),
    private val onSoftwareRendering: (() -> Unit)? = null,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var spec: GlRenderSpec? = null
    private var connected: SurfaceTexture? = null
    private val drawStats = CameraDrawStats()
    private val stages = StageWindow()
    private var screen = id.name
    private var measuring = false

    /** Every draw of this window, until its buffer is on its way to the display. */
    private val drawTimer = ViewTreeObserver.OnPreDrawListener {
        val start = SystemClock.elapsedRealtimeNanos()
        viewTreeObserver.registerFrameCommitCallback { drawStats.drawn(SystemClock.elapsedRealtimeNanos() - start) }
        true
    }
    private val detectGate = context.appEntryPoints().detectGate()

    /** What the driver sees, for the draw log. */
    private fun screenName(): String {
        val spec = spec ?: return "$id"
        val view = when {
            spec.reverseZoom -> "R"
            spec.layoutMode == GlLayoutMode.QUAD_TWO_PIECE_VIEW || spec.layoutMode == GlLayoutMode.QUAD_TWO_PIECE_CALIB ->
                CameraViewAngle.ALL_4.name
            else -> spec.primaryAngle.name
        }
        return if (spec.trial != null) "$id/$view/trial" else "$id/$view"
    }

    /** AppLog writes the line on its own thread. */
    private fun logDraw(end: String) {
        if (!measuring) return
        val line = drawStats.take(
            SystemClock.elapsedRealtimeNanos(), engine.presentedFrames(id), engine.takeMaxSwapNs(id), end,
        )
        if (line != null) {
            val detail = stages.take(android.os.Process.getElapsedCpuTime())
            context.applicationLog().writeProbe("$line tier=${detectGate.thermalTier.value} $detail")
        }
        if (end != "tick") {
            stages.close()
            measuring = false
        }
    }

    @Composable
    fun WatchFreshness(onFreshness: (CameraFreshness) -> Unit) {
        LaunchedEffect(this) {
            var watchdog = CameraFreshnessWatchdog()
            var previous: CameraFreshness? = null
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val active = isShown && isAttachedToWindow
                if (!active || engine.isOccluded(id) || stages.source !== engine.cameraStages) logDraw("close")
                else if (drawStats.due(SystemClock.elapsedRealtimeNanos())) logDraw("tick")
                if (active && engine.isDemanded && engine.isOccluded(id)) {
                    watchdog.hold(now)
                    delay(100)
                    continue
                }
                val demanded = active && engine.isDemanded
                val presentation = engine.presentation(connected)
                val state = watchdog.update(
                    now = now,
                    generation = connected ?: this@CameraTargetTextureView,
                    cameraEpoch = engine.previewEpoch,
                    frame = presentation,
                    demanded = demanded,
                )
                if (previous != state) {
                    Log.i(
                        "CameraFreshness",
                        "target=$id mode=${spec?.layoutMode} epoch=${engine.previewEpoch} " +
                            "ageMs=${watchdog.ageMs(now)} branch=${presentation?.branch} state=$state",
                    )
                    onFreshness(state)
                    previous = state
                }
                if (!active && previous != CameraFreshness.IDLE) {
                    watchdog = CameraFreshnessWatchdog()
                    previous = CameraFreshness.IDLE
                    onFreshness(CameraFreshness.IDLE)
                }
                delay(100)
            }
        }
    }

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun setRenderSpec(value: GlRenderSpec) {
        val old = spec
        spec = value
        if (old == null || old.primaryAngle != value.primaryAngle || old.reverseZoom != value.reverseZoom ||
            old.layoutMode != value.layoutMode || old.trial !== value.trial) {
            val next = screenName()
            if (screen != next) logDraw("switch")
            screen = next
        }
        surfaceTexture?.takeIf { isAvailable }?.let { connect(it, width, height) }
    }

    override fun onDetachedFromWindow() {
        logDraw("close")
        viewTreeObserver.removeOnPreDrawListener(drawTimer)
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(drawTimer)
        if (!isHardwareAccelerated) {
            val line = "ovl-gl target=$id hwAccel=false at attach"
            Log.w("CameraGlEngine", "carprobe $line")
            context.applicationLog().writeProbe(line)
            // Wait for the first traversal before rejecting a new WindowManager root.
            postOnAnimation {
                if (isAttachedToWindow && !isHardwareAccelerated && !isAvailable) {
                    onSoftwareRendering?.invoke()
                }
            }
        } else {
            Log.i("CameraGlEngine", "carprobe ovl-gl target=$id hwAccel=true")
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        surfaceTexture?.takeIf { it === connected }?.let { connect(it, width, height) }
    }

    private fun connect(texture: SurfaceTexture, width: Int, height: Int) {
        val value = spec ?: return
        if (connected === texture) {
            engine.updateTarget(id, texture, width, height, value, isShown)
        } else {
            connected = texture
            engine.attachTarget(id, texture, width, height, value, isShown)
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) =
        connect(surface, width, height)

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) =
        connect(surface, width, height)

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        if (connected !== surface) return true
        logDraw("close")
        connected = null
        return engine.detachTargetSync(id, surface)
    }

    /** Runs in the draw that puts a new picture on the screen. */
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        if (connected !== surface) return
        val current = engine.cameraStages
        if (screen != drawStats.screen || current !== stages.source) {
            logDraw("switch")
            drawStats.screen = screen
        }
        val now = SystemClock.elapsedRealtimeNanos()
        if (!measuring) {
            measuring = true
            engine.takeMaxSwapNs(id)
            if (current != null) stages.start(current, id.ordinal, android.os.Process.getElapsedCpuTime(), now)
        } else if (current != null) stages.texture(now)
        drawStats.frame(now, engine.presentedFrames(id))
    }
}

@Composable
internal fun CameraGlTextureView(
    id: GlTargetId,
    spec: GlRenderSpec,
    modifier: Modifier = Modifier,
    engine: CameraGlEngine = LocalContext.current.appEntryPoints().cameraGlEngine(),
    onFreshnessChanged: (CameraFreshness) -> Unit = {},
) {
    var view by remember { mutableStateOf<CameraTargetTextureView?>(null) }
    var freshness by remember { mutableStateOf(CameraFreshness.WAITING) }
    Box(modifier) {
        AndroidView(
            factory = { CameraTargetTextureView(it, id, engine).also { target -> view = target } },
            modifier = Modifier.matchParentSize(),
            update = { it.setRenderSpec(spec) },
        )
        view?.WatchFreshness {
            freshness = it
            onFreshnessChanged(it)
        }
        CameraSignalMask(freshness)
    }
}

@Composable
internal fun CameraSignalMask(freshness: CameraFreshness) {
    if (freshness == CameraFreshness.LIVE || freshness == CameraFreshness.IDLE) return
    Box(Modifier.fillMaxSize().background(Color(0xff101317)), contentAlignment = Alignment.Center) {
        if (freshness == CameraFreshness.LOST) {
            Text(stringResource(R.string.camera_signal_lost), color = Color.White)
        }
    }
}
