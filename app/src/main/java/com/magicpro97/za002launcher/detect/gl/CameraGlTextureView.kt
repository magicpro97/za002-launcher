package com.magicpro97.za002launcher.detect.gl

import android.content.Context
import android.graphics.SurfaceTexture
import android.util.Log
import android.view.TextureView
import android.view.View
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
import com.magicpro97.za002launcher.camera.CameraFreshness
import com.magicpro97.za002launcher.camera.CameraFreshnessWatchdog
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

internal class CameraTargetTextureView(
    context: Context,
    private val id: GlTargetId,
    private val engine: CameraGlEngine = CameraGlEngine.shared,
    private val onSoftwareRendering: (() -> Unit)? = null,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var spec: GlRenderSpec? = null
    private var connected: SurfaceTexture? = null

    @Composable
    fun WatchFreshness(onFreshness: (CameraFreshness) -> Unit) {
        LaunchedEffect(this) {
            var watchdog = CameraFreshnessWatchdog()
            var previous: CameraFreshness? = null
            while (true) {
                if (isShown && isAttachedToWindow) {
                    val state = watchdog.update(
                        SystemClock.elapsedRealtime(), connected ?: this@CameraTargetTextureView,
                        engine.previewEpoch, engine.presentation(connected),
                    )
                    if (previous != state) {
                        Log.i("CameraFreshness", "target=$id epoch=${engine.previewEpoch} state=$state")
                        onFreshness(state)
                        previous = state
                    }
                } else if (previous != null) {
                    watchdog = CameraFreshnessWatchdog()
                    previous = null
                    onFreshness(CameraFreshness.WAITING)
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
        spec = value
        surfaceTexture?.takeIf { isAvailable }?.let { connect(it, width, height) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isHardwareAccelerated) {
            Log.w("CameraGlEngine", "carprobe ovl-gl target=$id hwAccel=false")
            onSoftwareRendering?.let { callback -> post { if (isAttachedToWindow) callback() } }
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
        connected = null
        return engine.detachTargetSync(id, surface)
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
}

@Composable
internal fun CameraGlTextureView(
    id: GlTargetId,
    spec: GlRenderSpec,
    modifier: Modifier = Modifier,
    engine: CameraGlEngine = CameraGlEngine.shared,
) {
    var view by remember { mutableStateOf<CameraTargetTextureView?>(null) }
    var freshness by remember { mutableStateOf(CameraFreshness.WAITING) }
    Box(modifier) {
        AndroidView(
            factory = { CameraTargetTextureView(it, id, engine).also { target -> view = target } },
            modifier = Modifier.matchParentSize(),
            update = { it.setRenderSpec(spec) },
        )
        view?.WatchFreshness { freshness = it }
        CameraSignalMask(freshness)
    }
}

@Composable
internal fun CameraSignalMask(freshness: CameraFreshness) {
    if (freshness == CameraFreshness.LIVE) return
    Box(Modifier.fillMaxSize().background(Color(0xff101317)), contentAlignment = Alignment.Center) {
        if (freshness == CameraFreshness.LOST) {
            Text(stringResource(R.string.camera_signal_lost), color = Color.White)
        }
    }
}
