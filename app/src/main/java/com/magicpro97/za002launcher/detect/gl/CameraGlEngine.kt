package com.magicpro97.za002launcher.detect.gl

import com.magicpro97.za002launcher.camera.CameraPresentation
import com.magicpro97.za002launcher.camera.CameraSourceBranch
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.EGLSurface
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20.*
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Surface
import com.magicpro97.za002launcher.detect.*
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.QuadTileInset
import com.magicpro97.za002launcher.domain.camera.RearCameraTrim
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class GlLayoutMode { SINGLE, QUAD_TWO_PIECE_VIEW, QUAD_TWO_PIECE_CALIB, FULL360_SPLIT, ORBIT_3D }

internal data class GlRenderSpec(
    val layoutMode: GlLayoutMode,
    val feedMode: CameraFeedMode,
    val cameraMap: CameraMap,
    val primaryAngle: CameraViewAngle = CameraViewAngle.FRONT,
    val useRearBiasForSingle: Boolean = true,
    val insets: Map<CameraQuadrant, QuadTileInset> = emptyMap(),
    val calibrations: Map<CameraViewAngle, QuadTileCalibration> = QuadTileCalibration.defaults,
    val calibrateMiniQuad: Boolean = false,
    val selectedCalibAngle: CameraViewAngle? = null,
    val swapSrcAngle: CameraViewAngle? = null,
    val swapDstAngle: CameraViewAngle? = null,
    val placeholderArgb: Int = 0xFF0A1120.toInt(),
    val bgArgb: Int = 0xFF070C17.toInt(),
    val primaryRectPx: RegionRect? = null,
    val secondaryRectPx: RegionRect? = null,
    val rearTrim: RearCameraTrim = RearCameraTrim.ZERO,
    /** Reverse gear: the rear picture is mirrored and fills its tile. */
    val reverseZoom: Boolean = false,
    /** Fill the tile without mirroring. Off while the driver trims the picture and must see all of it. */
    val rearFill: Boolean = false,
    /** Single cameras next to the primary one. */
    val extraPanes: List<CameraPane> = emptyList(),
    val trial: TrialImage? = null,
    val ultraCloseAlert: Boolean = false,
)

// Both the GL pass and the HUD use the current tile, even while a surface is being replaced.
internal fun GlRenderSpec.rearFit(sourceW: Float, sourceH: Float): RearFit? {
    if (layoutMode != GlLayoutMode.FULL360_SPLIT || primaryAngle != CameraViewAngle.REAR) return null
    val rect = primaryRectPx ?: return null
    val mapping = cameraMap.mappingFor(feedMode, CameraViewAngle.REAR)
    val roi = mapping.roi
    val qw = sourceW * (roi.right - roi.left)
    val qh = sourceH * (roi.bottom - roi.top)
    val rotated = mapping.rotation == 90 || mapping.rotation == 270
    val pixels = RegionRect(
        rect.left.toInt().toFloat(), rect.top.toInt().toFloat(),
        maxOf(rect.left.toInt() + 2, rect.right.toInt()).toFloat(),
        maxOf(rect.top.toInt() + 2, rect.bottom.toInt()).toFloat(),
    )
    return CameraGlMath.rearFit(pixels, if (rotated) qh else qw, if (rotated) qw else qh, rearTrim, reverseZoom || rearFill)
}

@Singleton
internal class CameraGlEngine @Inject constructor() {
    private val _fullSourceSize = MutableStateFlow(1280f to 720f)
    val fullSourceSize = _fullSourceSize.asStateFlow()

    private class Target(
        val window: SurfaceTexture,
        val egl: EGLSurface,
        var width: Int,
        var height: Int,
        var spec: GlRenderSpec,
        var visible: Boolean,
        val generation: Long,
        var route: Long = 1L,
        var passes: List<Pass>? = null,
        var lastPresentedSource: Long = 0,
        var presentedSequence: Long = 0,
    )

    private class Pass(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val mode: Int,
        val matrices: FloatArray,
        val rois: FloatArray,
        val layout: FloatArray,
        val diagonal: FloatArray,
        val halfU: Float,
        val halfV: Float,
    )

    private class Program(oes: Boolean, fragmentBody: String = CameraGlShaders.fragment) {
        val id: Int
        val position: Int
        private val uniforms: Map<String, Int>

        init {
            fun compile(type: Int, source: String): Int {
                val shader = glCreateShader(type)
                glShaderSource(shader, source)
                glCompileShader(shader)
                val ok = IntArray(1)
                glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0)
                if (ok[0] == 0) {
                    val detail = glGetShaderInfoLog(shader)
                    glDeleteShader(shader)
                    error(detail)
                }
                return shader
            }
            val vertex = compile(GL_VERTEX_SHADER, CameraGlShaders.vertex)
            val fragment = try {
                val header = if (oes) CameraGlShaders.oesHeader else CameraGlShaders.texture2dHeader
                compile(GL_FRAGMENT_SHADER, header + "\n" + fragmentBody)
            } catch (failure: RuntimeException) {
                glDeleteShader(vertex)
                throw failure
            }
            id = glCreateProgram()
            glAttachShader(id, vertex)
            glAttachShader(id, fragment)
            glLinkProgram(id)
            glDeleteShader(vertex)
            glDeleteShader(fragment)
            val ok = IntArray(1)
            glGetProgramiv(id, GL_LINK_STATUS, ok, 0)
            if (ok[0] == 0) {
                val detail = glGetProgramInfoLog(id)
                glDeleteProgram(id)
                error(detail)
            }
            position = glGetAttribLocation(id, "aPos")
            uniforms = listOf(
                "uTex", "uViewSize", "uMode", "uHasFrame", "uPlaceholderColor", "uGround", "uRawSize",
                "uPxToQuad[0]", "uQuadRoi[0]", "uHalfTexelQuad",
                "uRawToTex", "uLayout", "uDiag",
                "uDewarpEnabled", "uDewarpIntrinsic", "uDewarpRect",
                "uSelectedSlot", "uSwapSrcSlot", "uSwapDstSlot",
            ).associateWith { glGetUniformLocation(id, it) }
        }

        operator fun get(name: String): Int = uniforms.getValue(name)
    }

    private val queueLock = Any()
    @Volatile private var closed = false
    private var released = false
    private val detachAfterQuit = mutableListOf<TextureDetach>()
    private var display = EGL_NO_DISPLAY
    private var config: EGLConfig? = null
    private var context = EGL_NO_CONTEXT
    private var pbuffer = EGL_NO_SURFACE
    private var inputTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private var oes = 0
    private var texture2d = 0
    private var oesProgram: Program? = null
    private var program2d: Program? = null
    private var groundProgram: Program? = null
    private var orbitContext: android.content.Context? = null
    private var bowlRenderer: Camera3dBowlRenderer? = null
    private var hasDepthBuffer = false
    private var lastOrbitStepMs = 0L
    // Accessed strictly on the GL thread to prevent UI/GL thread races.
    private val orbitController = TouchOrbitController()

    fun attachOrbitContext(context: android.content.Context) {
        orbitContext = context.applicationContext
    }

    fun orbitDrag(dx: Float, dy: Float) {
        post {
            orbitController.onDrag(dx, dy)
            requestOrbitRedraw()
        }
    }

    fun orbitSnapTo3dIso() {
        post {
            orbitController.snapTo3dIso()
            requestOrbitRedraw()
        }
    }

    fun orbitSnapToTopDown() {
        post {
            orbitController.snapToTopDown()
            requestOrbitRedraw()
        }
    }

    fun requestOrbitRedraw() {
        if (!handler.hasMessages(REDRAW)) handler.sendEmptyMessage(REDRAW)
    }
    private var groundTexture = 0
    private var trialTexture = 0
    private var uploaded: TrialImage? = null
    private var realtimeInput = false
    private val trialClock = TrialFrameClock()
    val trialFrameMs get() = trialClock.frameMs
    val trialGeneration get() = trialClock.generation
    private var groundBinding: GroundBinding? = null
    private var groundSession: GroundSession? = null
    private var preparedSession: GroundSession? = null
    private val targets = mutableMapOf<GlTargetId, Target>()
    private val identity = CameraGlMath.identity()
    private var rawToOes = identity
    private val stMatrix = FloatArray(16)
    private val previousSt = FloatArray(16)
    private val vertices = ByteBuffer.allocateDirect(8 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); rewind() }
    private var inputWidth = 1280
    private var inputHeight = 720
    private var fallbackWidth = 1280
    private var fallbackHeight = 720
    private var hasOesFrame = false
    private var hasFallbackFrame = false
    @Volatile var previewEpoch = 0L
        private set
    private var targetGeneration = 0L
    private var frameSerial = 0L
    private var oesSerial = 0L
    private var fallbackSerial = 0L
    private var lastFallbackEpoch = -1L
    private var lastFallbackSourceSeq = -1L
    private val presentations = ConcurrentHashMap<SurfaceTexture, CameraPresentation>()

    fun presentation(window: SurfaceTexture?): CameraPresentation? = window?.let(presentations::get)

    private var cameraStreaming = false
    private var screenOff = false
    private var yielded = false
    private var launcherVisible = true
    private var simulation = false
    @Volatile var isDemanded = true
        private set
    @Volatile private var occluded = emptySet<GlTargetId>()
    /** Another camera screen covers this one, so it gets no pictures. */
    fun isOccluded(id: GlTargetId): Boolean = id in occluded
    @Volatile var hasVisibleTargets = false
        private set
    @Volatile var stMatrixOverrideForTest: FloatArray? = null
    @Volatile var badSurfaceErrors = 0
        private set
    private val thread = object : HandlerThread("camera-gl", Process.THREAD_PRIORITY_DISPLAY) {
        override fun run() {
            try {
                super.run()
            } finally {
                try {
                    releaseGl()
                } finally {
                    val pending = synchronized(queueLock) {
                        closed = true
                        released = true
                        detachAfterQuit.toList().also { detachAfterQuit.clear() }
                    }
                    pending.forEach { guarded(it::finish) }
                }
            }
        }
    }.apply { start() }
    private val handler = Handler(thread.looper) { message ->
        if (!closed) {
            when (message.what) {
                FRAME -> latchFrame()
                REDRAW -> redraw()
            }
        }
        true
    }

    private class TextureDetach(private val window: SurfaceTexture) {
        private val completed = java.util.concurrent.CountDownLatch(1)
        private var finished = false
        private var engineOwnsTexture = false

        fun finish() {
            val release = synchronized(this) {
                finished = true
                completed.countDown()
                engineOwnsTexture
            }
            if (release) window.release()
        }

        fun await(timeoutMs: Long): Boolean {
            try {
                completed.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            return synchronized(this) {
                if (!finished) engineOwnsTexture = true
                finished
            }
        }
    }

    private fun initialize() {
        if (inputSurface != null) return
        try {
            display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
            check(display != EGL_NO_DISPLAY && eglInitialize(display, null, 0, null, 0))
            val choices = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val attrsWithDepth = intArrayOf(
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
                EGL_DEPTH_SIZE, 16, EGL_STENCIL_SIZE, 0,
                EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT or EGL_PBUFFER_BIT,
                EGL_NONE,
            )
            if (eglChooseConfig(display, attrsWithDepth, 0, choices, 0, 1, count, 0) && count[0] > 0) {
                hasDepthBuffer = true
            } else {
                hasDepthBuffer = false
                val attrsNoDepth = intArrayOf(
                    EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
                    EGL_DEPTH_SIZE, 0, EGL_STENCIL_SIZE, 0,
                    EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT or EGL_PBUFFER_BIT,
                    EGL_NONE,
                )
                check(eglChooseConfig(display, attrsNoDepth, 0, choices, 0, 1, count, 0) && count[0] > 0)
            }
            config = choices[0]
            context = eglCreateContext(display, config, EGL_NO_CONTEXT, intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE), 0)
            pbuffer = eglCreatePbufferSurface(display, config, intArrayOf(EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE), 0)
            check(context != EGL_NO_CONTEXT && pbuffer != EGL_NO_SURFACE && makeCurrent(pbuffer))
            oesProgram = Program(true)
            program2d = Program(false)
            oes = createTexture(GL_TEXTURE_EXTERNAL_OES)
            texture2d = createTexture(GL_TEXTURE_2D)
            inputTexture = SurfaceTexture(oes).apply {
                setOnFrameAvailableListener({
                    if (!closed && !handler.hasMessages(FRAME)) handler.sendEmptyMessage(FRAME)
                }, handler)
            }
            inputSurface = Surface(inputTexture)
        } catch (failure: RuntimeException) {
            releaseGl()
            throw failure
        }
    }

    private fun createTexture(target: Int): Int {
        val name = IntArray(1)
        glGenTextures(1, name, 0)
        glBindTexture(target, name[0])
        glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        return name[0]
    }

    fun prepareCameraInput(width: Int, height: Int, session: GroundSession? = null): Surface? =
        sync { configureInput(width, height, session) }

    fun prepareCameraInput(width: Int, height: Int, session: GroundSession? = null, ready: (Surface?) -> Unit) {
        post {
            ready(runCatching { configureInput(width, height, session) }.getOrNull())
        }
    }

    /** Recreates the OES producer Surface/SurfaceTexture so a prior CPU Canvas test cannot block Camera2. */
    fun resetCameraInput() = sync {
        if (display == EGL_NO_DISPLAY || context == EGL_NO_CONTEXT || pbuffer == EGL_NO_SURFACE) return@sync
        if (!makeCurrent(pbuffer)) return@sync
        preparedSession = null
        clearGround()
        inputSurface?.release()
        inputTexture?.release()
        inputSurface = null
        inputTexture = null
        hasOesFrame = false
        oesSerial = 0L
        lastSensorNs = 0L
        inputTexture = SurfaceTexture(oes).apply {
            setDefaultBufferSize(inputWidth, inputHeight)
            setOnFrameAvailableListener({
                if (!closed && !handler.hasMessages(FRAME)) handler.sendEmptyMessage(FRAME)
            }, handler)
        }
        inputSurface = Surface(inputTexture)
    }

    private fun configureInput(width: Int, height: Int, session: GroundSession?): Surface? {
        preparedSession = null
        initialize()
        clearGround()
        if (inputWidth != width || inputHeight != height) invalidatePasses()
        inputWidth = width
        inputHeight = height
        inputTexture?.setDefaultBufferSize(width, height)
        preparedSession = session
        return inputSurface
    }

    fun attachTarget(id: GlTargetId, window: SurfaceTexture, width: Int, height: Int, spec: GlRenderSpec, visible: Boolean = true) {
        post {
            initialize()
            targets.remove(id)?.let { presentations.remove(it.window); destroyTarget(it) }
            val surface = eglCreateWindowSurface(display, config, window, intArrayOf(EGL_NONE), 0)
            if (surface == EGL_NO_SURFACE) {
                surfaceError(id, "attach")
            } else {
                targets[id] = Target(window, surface, width, height, spec, visible, ++targetGeneration)
            }
            recomputeOcclusion()
            requestRedraw()
        }
    }

    fun updateTarget(
        id: GlTargetId, window: SurfaceTexture, width: Int, height: Int, spec: GlRenderSpec, visible: Boolean,
    ) {
        post {
            val target = targets[id]?.takeIf { it.window === window } ?: return@post
            if (target.width != width || target.height != height || target.spec != spec) {
                if (target.spec.trial !== spec.trial) target.spec.trial?.trial?.stop("route")
                target.route++
                target.width = width
                target.height = height
                target.spec = spec
                target.passes = null
            }
            if (!visible) target.spec.trial?.trial?.stop("hidden")
            target.visible = visible
            recomputeOcclusion()
            requestRedraw()
        }
    }

    fun detachTargetSync(id: GlTargetId, window: SurfaceTexture, timeoutMs: Long = 250): Boolean {
        presentations.remove(window)
        val detach = TextureDetach(window)
        // Keep this in FIFO order with attach so immediate teardown cannot leave a stale attach queued.
        val work = Runnable {
            try {
                val target = targets[id]
                if (target?.window === window) {
                    targets.remove(id)
                    presentations.remove(window)
                    destroyTarget(target)
                    recomputeOcclusion()
                    requestRedraw()
                }
            } finally {
                detach.finish()
            }
        }
        synchronized(queueLock) {
            if (released) return true
            if (closed || !handler.post(work)) detachAfterQuit.add(detach)
        }
        return detach.await(timeoutMs)
    }

    fun setCameraStreaming(streaming: Boolean, binding: GroundBinding? = null, realtime: Boolean = false) = post {
        val session = preparedSession
        if (streaming) preparedSession = null
        clearGround()
        realtimeInput = streaming && realtime
        if (streaming && session != null && binding != null &&
            binding.matches(session, inputWidth, inputHeight) && makeCurrent(pbuffer)) {
            hasOesFrame = false
            installGround(session, binding)
        }
        if (cameraStreaming != streaming || !streaming) {
            previewEpoch++
            oesSerial = 0
            fallbackSerial = 0
            lastFallbackEpoch = -1L
            lastFallbackSourceSeq = -1L
            lastSensorNs = 0
        }
        cameraStreaming = streaming
        invalidatePasses()
        if (!streaming) {
            hasOesFrame = false
            hasFallbackFrame = false
        }
        requestRedraw()
    }

    fun setScreenOff(off: Boolean) = post { screenOff = off; isDemanded = !screenOff && !yielded; visibilityChanged() }
    fun setCameraYielded(value: Boolean) = post { yielded = value; isDemanded = !screenOff && !yielded; visibilityChanged() }
    fun setLauncherVisible(visible: Boolean) = post { launcherVisible = visible; visibilityChanged() }
    fun setSimulation(value: Boolean) = post { simulation = value; visibilityChanged() }

    /**
     * Uploads a software-decoded fallback frame. The caller can reuse its bitmap as soon as the upload completes.
     * When [sourceEpoch] and [sourceSequence] are supplied, re-uploading the same frame does not advance freshness.
     */
    fun uploadFallbackMosaic(
        bitmap: Bitmap,
        sourceEpoch: Long = -1L,
        sourceSequence: Long = -1L,
    ): Boolean = sync {
        initialize()
        check(makeCurrent(pbuffer))
        glBindTexture(GL_TEXTURE_2D, texture2d)
        if (hasFallbackFrame && fallbackWidth == bitmap.width && fallbackHeight == bitmap.height) {
            GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, bitmap)
        } else {
            GLUtils.texImage2D(GL_TEXTURE_2D, 0, bitmap, 0)
            fallbackWidth = bitmap.width
            fallbackHeight = bitmap.height
            invalidatePasses()
        }
        val isNewSourceFrame = sourceEpoch < 0L || sourceSequence < 0L ||
            sourceEpoch != lastFallbackEpoch || sourceSequence != lastFallbackSourceSeq
        if (isNewSourceFrame) {
            if (sourceEpoch >= 0L && sourceSequence >= 0L) {
                lastFallbackEpoch = sourceEpoch
                lastFallbackSourceSeq = sourceSequence
            }
            fallbackSerial = ++frameSerial
        }
        hasFallbackFrame = true
        requestRedraw()
        true
    } ?: false

    @Volatile var latchedFrames = 0L
        private set
    @Volatile var presentedFrames = 0L
        private set
    private val targetPresents = java.util.concurrent.atomic.AtomicLongArray(GlTargetId.entries.size)
    fun presentedFrames(id: GlTargetId): Long = targetPresents.get(id.ordinal)
    private val targetMaxSwapNs = java.util.concurrent.atomic.AtomicLongArray(GlTargetId.entries.size)
    /** The longest swap of this target since the last call. */
    fun takeMaxSwapNs(id: GlTargetId): Long = targetMaxSwapNs.getAndSet(id.ordinal, 0L)

    private var lastLatchNs = 0L
    private var maxLatchGapNs = 0L
    private var lastSensorNs = 0L
    private var maxSwapNs = 0L

    private fun latchFrame() {
        guarded {
            val texture = inputTexture ?: return@guarded
            if (!makeCurrent(pbuffer)) return@guarded
            val sensorNs = try {
                texture.updateTexImage()
                texture.getTransformMatrix(stMatrix)
                texture.timestamp
            } catch (failure: RuntimeException) {
                revokeTrialFrame()
                throw failure
            }
            val st = stMatrixOverrideForTest ?: stMatrix
            if (!st.contentEquals(previousSt)) {
                st.copyInto(previousSt)
                rawToOes = CameraGlMath.computeRawToOesMatrix(st)
                val flipped = st[4] * st[1] - st[0] * st[5] < 0f
                Log.i(TAG, "cam-gl stRot=${CameraGlMath.extractStRot(st)} stFlip=$flipped")
            }
            if (!cameraStreaming) return@guarded
            if (!hasOesFrame) invalidatePasses()
            hasOesFrame = true
            val now = android.os.SystemClock.elapsedRealtimeNanos()
            // The texture may have changed even when its timestamp did not advance.
            trialClock.latch(sensorNs, lastSensorNs, now, realtimeInput && inputWidth == 1280 &&
                inputHeight == 720 && !simulation && !yielded && !screenOff &&
                fullGroundFrame(st) && rawToOes.contentEquals(identity))
            if (trialFrameMs == 0L) targets[GlTargetId.FULL360]?.spec?.trial?.trial?.stop("invalid-frame")
            if (sensorNs > lastSensorNs) {
                lastSensorNs = sensorNs
                oesSerial = ++frameSerial
                latchedFrames++
                if (lastLatchNs != 0L) maxLatchGapNs = maxOf(maxLatchGapNs, now - lastLatchNs)
                lastLatchNs = now
                if (latchedFrames % 300L == 0L) {
                    Log.i(TAG, "cam-gl cadence latch=$latchedFrames present=$presentedFrames " +
                        "atNs=$now sensorNs=$lastSensorNs maxLatchGapNs=$maxLatchGapNs maxSwapNs=$maxSwapNs")
                    maxLatchGapNs = 0L
                    maxSwapNs = 0L
                }
            }
            redraw()
        }
    }

    private fun invalidatePasses() = targets.values.forEach { it.passes = null }

    private fun revokeTrialFrame() {
        trialClock.revoke()
        targets[GlTargetId.FULL360]?.spec?.trial?.trial?.stop()
    }

    private fun visibilityChanged() {
        if (screenOff || yielded || simulation) revokeTrialFrame()
        recomputeOcclusion()
        requestRedraw()
    }

    private fun recomputeOcclusion() {
        occluded = CameraGlMath.computeOccludedTargets(
            screenOff, yielded, targets[GlTargetId.FULL360]?.visible == true, targets[GlTargetId.SIDE_CAM]?.visible == true,
            targets[GlTargetId.SETTINGS_QUAD]?.visible == true, targets[GlTargetId.TURN_CALIB]?.visible == true,
            simulation, launcherVisible,
        )
        hasVisibleTargets = targets.any { (id, target) -> target.visible && id !in occluded }
    }

    private fun requestRedraw() {
        if (!handler.hasMessages(REDRAW)) handler.sendEmptyMessage(REDRAW)
    }

    private fun redraw() = guarded {
        val iterator = targets.iterator()
        while (iterator.hasNext()) {
            val (id, target) = iterator.next()
            if (!target.visible || id in occluded || target.width <= 0 || target.height <= 0) continue
            if (!makeCurrent(target.egl)) {
                surfaceError(id, "make-current")
                destroyTarget(target)
                iterator.remove()
                continue
            }
            val alreadyRevoked = target.spec.trial?.trial?.current() == false
            val drewSource = if (alreadyRevoked) false else draw(target)
            // A clear is a window update, never evidence of a fresh camera image.
            val revoked = alreadyRevoked || target.spec.trial?.trial?.current() == false
            if (revoked) {
                if (uploaded != null) clearTrial()
                val bg = target.spec.bgArgb
                glClearColor(
                    Color.red(bg) / 255f,
                    Color.green(bg) / 255f,
                    Color.blue(bg) / 255f,
                    Color.alpha(bg) / 255f,
                )
                glClear(GL_COLOR_BUFFER_BIT)
            }
            val swapAt = System.nanoTime()
            val swapped = eglSwapBuffers(display, target.egl)
            val swapEnd = System.nanoTime()
            if (!swapped) {
                surfaceError(id, "swap")
                destroyTarget(target)
                iterator.remove()
            } else if (revoked || !drewSource) {
                presentations.remove(target.window)
            } else {
                val liveOes = hasOesFrame && cameraStreaming
                val serial = if (liveOes) oesSerial else fallbackSerial
                val branch = if (liveOes) CameraSourceBranch.OES else CameraSourceBranch.FALLBACK
                if (serial > 0 && target.lastPresentedSource != serial) {
                    target.lastPresentedSource = serial
                    presentations[target.window] = CameraPresentation(
                        previewEpoch,
                        ++target.presentedSequence,
                        SystemClock.elapsedRealtime(),
                        branch,
                        targetGeneration = target.generation,
                        routeGeneration = target.route,
                        sourceSerial = serial,
                        swapStartNs = swapAt,
                        swapEndNs = swapEnd,
                        sensorNs = if (liveOes) lastSensorNs else 0L,
                        rear = target.spec.reverseZoom && target.spec.primaryAngle == CameraViewAngle.REAR,
                    )
                }
                presentedFrames++
                targetPresents.incrementAndGet(id.ordinal)
                val swapNs = swapEnd - swapAt
                maxSwapNs = maxOf(maxSwapNs, swapNs)
                if (swapNs > targetMaxSwapNs.get(id.ordinal)) targetMaxSwapNs.set(id.ordinal, swapNs)
            }
        }
        recomputeOcclusion()
    }

    private fun clearTrial() {
        uploaded?.trial?.stop()
        uploaded = null
        if (trialTexture != 0) glDeleteTextures(1, intArrayOf(trialTexture), 0)
        trialTexture = 0
        if (groundBinding == null) {
            groundProgram?.let { glDeleteProgram(it.id) }
            groundProgram = null
        }
    }

    private fun clearGround() {
        revokeTrialFrame()
        realtimeInput = false
        clearTrial()
        groundBinding = null
        groundSession = null
        groundProgram?.let { glDeleteProgram(it.id) }
        groundProgram = null
        if (groundTexture != 0) glDeleteTextures(1, intArrayOf(groundTexture), 0)
        groundTexture = 0
    }

    private fun uploadLookup(buffer: ByteBuffer): Int {
        if (groundProgram == null) groundProgram = Program(true, groundFragment)
        glActiveTexture(GL_TEXTURE1)
        var name = 0
        try {
            name = createTexture(GL_TEXTURE_2D)
            check(name != 0)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 266, 360, 0, GL_RGBA, GL_UNSIGNED_BYTE, buffer)
            check(glGetError() == GL_NO_ERROR)
            return name
        } catch (failure: RuntimeException) {
            if (name != 0) glDeleteTextures(1, intArrayOf(name), 0)
            throw failure
        } finally {
            glActiveTexture(GL_TEXTURE0)
        }
    }

    private fun installGround(session: GroundSession, binding: GroundBinding) {
        try {
            groundTexture = uploadLookup(binding.uploadBuffer())
            groundSession = session
            groundBinding = binding
        } catch (_: RuntimeException) {
            clearGround()
            Log.w(TAG, "Ground projection unavailable")
        }
    }

    private fun drawGround(target: Target, pass: Pass, normal: Program): Boolean {
        val spec = target.spec
        val full = target === targets[GlTargetId.FULL360] &&
            (target.width == 1600 || (spec.trial != null && target.width == 1040))
        val side = target === targets[GlTargetId.SIDE_CAM] && target.width == 1040
        val image = spec.trial
        if (image == null && (full || side) && (spec.feedMode != CameraFeedMode.QUAD_2X2 ||
            !fullGroundFrame(previousSt) || spec.cameraMap != groundBinding?.map)) {
            clearGround()
            return false
        }
        if ((!full && !side) || target.height != 720 || pass.x != 0 || pass.y != 0 ||
            pass.width != 532 || pass.height != 720 || spec.layoutMode != GlLayoutMode.FULL360_SPLIT ||
            spec.calibrateMiniQuad || simulation || yielded || screenOff ||
            spec.feedMode != CameraFeedMode.QUAD_2X2 || !fullGroundFrame(previousSt) ||
            !rawToOes.contentEquals(identity)) return false
        val texture = if (image != null) {
            if (!full || spec.reverseZoom || spec.cameraMap != previewMap || !image.trial.current()) return false
            if (uploaded !== image) {
                try {
                    trialTexture = uploadLookup(ByteBuffer.wrap(image.lookup.rgba))
                    uploaded = image
                } catch (_: RuntimeException) {
                    clearTrial()
                    Log.w(TAG, "Parked preview unavailable")
                    return false
                }
            }
            if (!image.trial.current()) return false
            trialTexture
        } else {
            if ((side || spec.reverseZoom) && groundSession?.verifiedAllLayouts != true) return false
            val binding = groundBinding ?: return false
            if (!binding.matches(groundSession, inputWidth, inputHeight) || binding.map != spec.cameraMap) {
                clearGround()
                return false
            }
            groundTexture
        }
        val shader = groundProgram ?: return false
        glActiveTexture(GL_TEXTURE1)
        glBindTexture(GL_TEXTURE_2D, texture)
        glActiveTexture(GL_TEXTURE0)
        glUseProgram(shader.id)
        glUniform1i(shader["uTex"], 0)
        glUniform1i(shader["uGround"], 1)
        glUniform2f(shader["uViewSize"], 532f, 720f)
        glUniform2f(shader["uRawSize"], inputWidth.toFloat(), inputHeight.toFloat())
        glUniformMatrix3fv(shader["uRawToTex"], 1, false, rawToOes, 0)
        glEnableVertexAttribArray(shader.position)
        glVertexAttribPointer(shader.position, 2, GL_FLOAT, false, 0, vertices)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        if (shader.position != normal.position) glDisableVertexAttribArray(shader.position)
        glUseProgram(normal.id)
        if (glGetError() == GL_NO_ERROR) return true
        clearGround()
        return false
    }

    private fun draw(target: Target): Boolean {
        val live = hasOesFrame && cameraStreaming
        val fallback = hasFallbackFrame && !live
        val program = if (live) requireNotNull(oesProgram) else requireNotNull(program2d)
        val spec = target.spec
        if (spec.layoutMode == GlLayoutMode.ORBIT_3D && hasDepthBuffer) {
            val ctx = orbitContext
            val renderer = bowlRenderer ?: Camera3dBowlRenderer().also { bowlRenderer = it }
            if (ctx != null && renderer.initIfNeeded(ctx)) {
                val nowMs = SystemClock.uptimeMillis()
                val dtSec = if (lastOrbitStepMs == 0L) 1f / 60f else ((nowMs - lastOrbitStepMs).coerceIn(1L, 100L) / 1000f)
                lastOrbitStepMs = nowMs
                val animating = orbitController.step(dtSec)
                val rois = FloatArray(16)
                for ((index, angle) in CameraMap.angles.withIndex()) {
                    val roi = spec.cameraMap.mappingFor(spec.feedMode, angle).roi
                    rois[index * 4] = roi.left
                    rois[index * 4 + 1] = roi.top
                    rois[index * 4 + 2] = roi.right - roi.left
                    rois[index * 4 + 3] = roi.bottom - roi.top
                }
                val halfU = 0.5f / (inputWidth * 0.5f).coerceAtLeast(1f)
                val halfV = 0.5f / (inputHeight * 0.5f).coerceAtLeast(1f)
                val pulse = 0.5f + 0.5f * kotlin.math.sin(nowMs * 0.008).toFloat()
                renderer.render(
                    width = target.width,
                    height = target.height,
                    orbit = orbitController,
                    oesTextureId = oes,
                    hasFrame = live,
                    quadRois = rois,
                    rawToTex = if (live) rawToOes else identity,
                    halfTexelU = halfU,
                    halfTexelV = halfV,
                    dewarpEnabled = true,
                    dewarpIntrinsic = Vf3FisheyeLens.intrinsicUniform,
                    dewarpRect = Vf3FisheyeLens.rectUniform,
                    ultraCloseActive = spec.ultraCloseAlert,
                    alertPulse = pulse,
                )
                if (animating && !handler.hasMessages(REDRAW)) handler.sendEmptyMessage(REDRAW)
                return live
            }
        }
        if (target === targets[GlTargetId.FULL360] && uploaded != null && uploaded !== spec.trial) clearTrial()
        val passes = target.passes ?: buildPasses(target, fallback).also { target.passes = it }
        fun color(argb: Int, write: (Float, Float, Float, Float) -> Unit) {
            write(Color.red(argb) / 255f, Color.green(argb) / 255f, Color.blue(argb) / 255f, Color.alpha(argb) / 255f)
        }
        color(spec.bgArgb, ::glClearColor)
        glClear(GL_COLOR_BUFFER_BIT)
        glUseProgram(program.id)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(if (live) GL_TEXTURE_EXTERNAL_OES else GL_TEXTURE_2D, if (live) oes else texture2d)
        glUniform1i(program["uTex"], 0)
        glUniform1i(program["uHasFrame"], if (live || fallback) 1 else 0)
        glUniformMatrix3fv(program["uRawToTex"], 1, false, if (live) rawToOes else identity, 0)
        glUniform1i(program["uDewarpEnabled"], 1)
        glUniform4fv(program["uDewarpIntrinsic"], 1, Vf3FisheyeLens.intrinsicUniform, 0)
        glUniform4fv(program["uDewarpRect"], 1, Vf3FisheyeLens.rectUniform, 0)
        color(spec.placeholderArgb) { r, g, b, a -> glUniform4f(program["uPlaceholderColor"], r, g, b, a) }
        glUniform1i(program["uSelectedSlot"], CameraMap.angles.indexOf(spec.selectedCalibAngle))
        glUniform1i(program["uSwapSrcSlot"], CameraMap.angles.indexOf(spec.swapSrcAngle))
        glUniform1i(program["uSwapDstSlot"], CameraMap.angles.indexOf(spec.swapDstAngle))
        glEnableVertexAttribArray(program.position)
        glVertexAttribPointer(program.position, 2, GL_FLOAT, false, 0, vertices)
        for (pass in passes) {
            glViewport(pass.x, target.height - pass.y - pass.height, pass.width, pass.height)
            if (pass.mode == 1 && (groundBinding != null || spec.trial != null)) {
                if (live && drawGround(target, pass, program)) continue
                spec.trial?.trial?.stop()
            }
            glUniform2f(program["uViewSize"], pass.width.toFloat(), pass.height.toFloat())
            glUniform1i(program["uMode"], pass.mode)
            glUniform2f(program["uHalfTexelQuad"], pass.halfU, pass.halfV)
            glUniformMatrix3fv(program["uPxToQuad[0]"], 4, false, pass.matrices, 0)
            glUniform4fv(program["uQuadRoi[0]"], 4, pass.rois, 0)
            glUniform4fv(program["uLayout"], 1, pass.layout, 0)
            glUniform4fv(program["uDiag"], 1, pass.diagonal, 0)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        }
        glDisableVertexAttribArray(program.position)
        return (live || fallback) && passes.isNotEmpty()
    }

    private fun buildPasses(target: Target, fallback: Boolean): List<Pass> {
        val spec = target.spec
        val full = RegionRect(0f, 0f, target.width.toFloat(), target.height.toFloat())
        val sourceW = (if (fallback) fallbackWidth else inputWidth).toFloat()
        val sourceH = (if (fallback) fallbackHeight else inputHeight).toFloat()
        return buildList {
            if (spec.layoutMode == GlLayoutMode.FULL360_SPLIT) {
                val miniMode = if (spec.calibrateMiniQuad) 2 else 1
                spec.secondaryRectPx?.let { add(buildPass(spec, it, miniMode, sourceW, sourceH)) }
            }
            val mode = when (spec.layoutMode) {
                GlLayoutMode.SINGLE, GlLayoutMode.FULL360_SPLIT -> 0
                GlLayoutMode.QUAD_TWO_PIECE_VIEW, GlLayoutMode.ORBIT_3D -> 1
                GlLayoutMode.QUAD_TWO_PIECE_CALIB -> 2
            }
            val rect = spec.primaryRectPx ?: full
            if (target === targets[GlTargetId.FULL360]) _fullSourceSize.value = sourceW to sourceH
            val fit = spec.rearFit(sourceW, sourceH)
            add(buildPass(spec, rect, mode, sourceW, sourceH, fit))
            for (pane in spec.extraPanes) {
                add(buildPass(spec.copy(primaryAngle = pane.angle), pane.rect, 0, sourceW, sourceH))
            }
        }
    }

    private fun buildPass(spec: GlRenderSpec, rect: RegionRect, mode: Int, frameW: Float, frameH: Float, fit: RearFit? = null): Pass {
        val width = (rect.right.toInt() - rect.left.toInt()).coerceAtLeast(2)
        val height = (rect.bottom.toInt() - rect.top.toInt()).coerceAtLeast(2)
        val w = width.toFloat()
        val h = height.toFloat()
        val layout = if (mode == 0) null else quadTwoPieceLayout(w, h)
        val matrices = FloatArray(36)
        val rois = FloatArray(16)
        var halfU = 0f
        var halfV = 0f
        val angles = if (layout == null) listOf(spec.primaryAngle) else CameraMap.angles
        for ((index, angle) in angles.withIndex()) {
            val mapping = spec.cameraMap.mappingFor(spec.feedMode, angle)
            val roi = mapping.roi
            val qw = frameW * (roi.right - roi.left)
            val qh = frameH * (roi.bottom - roi.top)
            val sideways = mapping.rotation == 90 || mapping.rotation == 270
            val sourceW = if (sideways) qh else qw
            val sourceH = if (sideways) qw else qh
            halfU = 0.5f / qw
            halfV = 0.5f / qh
            floatArrayOf(roi.left, roi.top, roi.right - roi.left, roi.bottom - roi.top).copyInto(rois, index * 4)
            val matrix = if (fit != null) {
                CameraGlMath.rearFitPxToQuad(
                    fit, rect.left.toInt().toFloat(), rect.top.toInt().toFloat(),
                    mapping.rotation, mapping.flipX, mapping.flipY, reverse = spec.reverseZoom,
                )
            } else if (layout == null) {
                val viewport = CameraGlMath.computeSingleCamViewportTransform(angle, sourceW, sourceH, w, h, spec.useRearBiasForSingle)
                CameraGlMath.buildSinglePxToQuadMatrix(viewport, sourceW, sourceH, mapping.rotation, mapping.flipX, mapping.flipY)
            } else {
                val region = layout.region(angle)
                val bounds = region.drawBounds
                val inset = spec.insets[CameraQuadrant.fromIndex(spec.cameraMap.quadrantOf(angle))] ?: QuadTileInset()
                val tile = computeQuadTileImageTransform(
                    sourceW, sourceH, bounds.right - bounds.left, bounds.bottom - bounds.top,
                    angle, inset, spec.calibrations[angle] ?: QuadTileCalibration.IDENTITY,
                    region.visibleAnchor.x - bounds.left, region.visibleAnchor.y - bounds.top,
                )
                CameraGlMath.buildBevTilePxToQuadMatrix(
                    tile, sourceW, sourceH, bounds.left, bounds.top, mapping.rotation, mapping.flipX, mapping.flipY,
                    BevTileHomography.defaultFor(angle),
                )
            }
            matrix.copyInto(matrices, index * 9)
        }
        val cx = layout?.centerX ?: w * 0.5f
        val cy = layout?.centerY ?: h * 0.5f
        val diagonalLength = hypot(cx, h - cy)
        return Pass(
            rect.left.toInt(), rect.top.toInt(), width, height, if (fit == null) mode else 3,
            matrices, rois,
            floatArrayOf(w, h, layout?.frontSplitY ?: 0f, layout?.featherHalfPx ?: 0f),
            floatArrayOf(cx, cy, (h - cy) / diagonalLength, cx / diagonalLength), halfU, halfV,
        )
    }

    private fun makeCurrent(surface: EGLSurface): Boolean = eglMakeCurrent(display, surface, surface, context)

    private fun destroyTarget(target: Target) {
        presentations.remove(target.window)
        target.spec.trial?.trial?.stop()
        if (makeCurrent(pbuffer) && uploaded != null && uploaded === target.spec.trial) clearTrial()
        eglDestroySurface(display, target.egl)
    }

    private fun surfaceError(id: GlTargetId, operation: String) {
        val error = eglGetError()
        if (error == EGL_BAD_SURFACE) badSurfaceErrors++
        Log.w(TAG, "cam-gl $operation target=$id err=0x${error.toString(16)}")
    }

    private fun post(action: () -> Unit) {
        synchronized(queueLock) {
            if (!closed) handler.post { if (!closed) guarded(action) }
        }
    }

    private fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (failure: RuntimeException) {
            Log.e(TAG, "Camera GL operation failed", failure)
        }
    }

    private fun <T> sync(action: () -> T): T? {
        val task = FutureTask(action)
        val claimed = AtomicBoolean()
        synchronized(queueLock) {
            if (closed || !handler.post {
                    if (claimed.compareAndSet(false, true)) {
                        if (closed) task.cancel(false) else task.run()
                    }
                }) return null
        }
        var interrupted = false
        return try {
            try {
                task.get(5, TimeUnit.SECONDS)
            } catch (_: TimeoutException) {
                null
            } catch (_: InterruptedException) {
                interrupted = true
                null
            }
        } catch (_: java.util.concurrent.CancellationException) {
            null
        } catch (failure: ExecutionException) {
            Log.e(TAG, "Camera GL operation failed", failure.cause)
            null
        } finally {
            // A running upload still borrows the caller's bitmap, even after its deadline.
            if (claimed.compareAndSet(false, true)) task.cancel(false)
            while (!task.isDone) {
                try {
                    task.get()
                } catch (_: InterruptedException) {
                    interrupted = true
                } catch (failure: ExecutionException) {
                    Log.e(TAG, "Camera GL operation failed", failure.cause)
                } catch (_: java.util.concurrent.CancellationException) {
                    break
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    fun close() {
        synchronized(queueLock) {
            if (closed) return
            closed = true
            thread.quitSafely()
        }
    }

    private fun releaseGl() {
        inputSurface?.release()
        inputTexture?.release()
        inputSurface = null
        inputTexture = null
        if (display == EGL_NO_DISPLAY) return
        targets.values.forEach(::destroyTarget)
        targets.clear()
        hasVisibleTargets = false
        if (pbuffer != EGL_NO_SURFACE) {
            if (makeCurrent(pbuffer)) {
                bowlRenderer?.release()
                bowlRenderer = null
                oesProgram?.let { glDeleteProgram(it.id) }
                clearGround()
                program2d?.let { glDeleteProgram(it.id) }
                glDeleteTextures(2, intArrayOf(oes, texture2d), 0)
            }
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
            eglDestroySurface(display, pbuffer)
        }
        if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context)
        eglTerminate(display)
        eglReleaseThread()
        display = EGL_NO_DISPLAY
        pbuffer = EGL_NO_SURFACE
        context = EGL_NO_CONTEXT
        oesProgram = null
        program2d = null
    }

    companion object {
        private const val FRAME = 1
        private const val REDRAW = 2
        private const val TAG = "CameraGlEngine"
    }
}
