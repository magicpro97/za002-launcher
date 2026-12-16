package com.magicpro97.za002launcher.detect.gl

import android.content.Context
import android.graphics.SurfaceTexture
import android.util.Log
import android.view.TextureView
import android.view.View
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
internal fun CameraGlTextureView(id: GlTargetId, spec: GlRenderSpec, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { CameraTargetTextureView(it, id) },
        modifier = modifier,
        update = { it.setRenderSpec(spec) },
    )
}
