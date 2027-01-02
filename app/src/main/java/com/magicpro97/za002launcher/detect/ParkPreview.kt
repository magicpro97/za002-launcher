package com.magicpro97.za002launcher.detect

import android.os.SystemClock
import com.magicpro97.za002launcher.di.AppEntryPoints
import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.quadReady
import com.magicpro97.za002launcher.thermal.ThermalTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal fun previewReady(s: DrivingSample?, now: Long, start: DrivingSample? = null): Boolean =
    s != null && s.quadReady(now) && s.quietParkSinceMs >= 0 && s.atMs - s.quietParkSinceMs >= 1000 &&
        (start == null || (s.parkGeneration == start.parkGeneration && s.quietParkSinceMs == start.quietParkSinceMs))

internal val previewMap = CameraMap.from(listOf(0,1,2,3), listOf(0,0,270,90))

/** Relative display scale only. Offline multi-scene fit, never an installation credential. */
internal fun previewLookup(map: CameraMap, allowed: () -> Boolean): GroundLookup? {
    if (map != previewMap || !allowed()) return null
    fun eye(x: Double, y: Double, h: Double, yaw: Double, pitch: Double, roll: Double, fx: Double, fy: Double) =
        GroundEye(x,y,h,yaw,pitch,roll,fx,fy,324.0,187.5,1.45,listOf(-0.06014845,0.01594891,0.0,0.0))
    val eyes = listOf(
        eye(0.091104565, 1.352258618, 0.532968845, 0.095838008, 0.438822431, 0.027925268, 178.164918935, 176.442678372),
        eye(0.08522911, -1.388931556, 0.758, -3.046934863, 0.618438612, 0.027925268, 196.734901688, 194.833153409),
        eye(-0.90135736, 0.511450527, 0.843554689, -1.394504844, 0.824546224, 0.048007574, 178.259304486, 176.53615154),
        eye(0.65563921, 0.627133104, 0.897315426, 1.448191072, 0.964862887, -0.026283951, 183.238147406, 181.466866212),
    )
    return groundLookup(GroundProfile(map,1280,720,0.84,1.57,eyes),map,1280,720,266,360,40.0,allowed)
}

/** No View references. Worker and GL read only published snapshots, never UI state. */
internal class PreviewInputs(app: AppEntryPoints, val automatic: StateFlow<Boolean>) {
    val driving = app.drivingLock().driving
    val gear = app.gearSource()
    val gate = app.detectGate()
    val stock = app.stock360Handover()
    val pressure = app.resourceManager().pressure
    val gl = app.cameraGlEngine()
    private val bridge = app.cameraPreviewBridge()

    fun eligible(now: Long, start: DrivingSample? = null): Boolean {
        val config = bridge.quadConfig
        val frame = gl.trialFrameMs
        return !automatic.value && !stock.pendingOrActive && gear.gear == "P" && !gear.reversing &&
            previewReady(driving.value, now, start) && gate.source == AdasSource.CAMERA &&
            gate.previewActive && !gate.cameraBusy.value && pressure.value == ThermalTier.NORMAL &&
            gate.thermalTier.value == ThermalTier.NORMAL && config.feedMode == CameraFeedMode.QUAD_2X2 &&
            config.cameraMap == previewMap && frame > 0 && now - frame in 0 until 500L
    }
}

internal class ParkTrial(private val inputs: PreviewInputs, val start: DrivingSample) {
    private val reverse = inputs.gear.reverseGeneration
    private val stockEpoch = inputs.stock.changes.value
    private val epoch = inputs.gl.previewEpoch
    private val frameGeneration = inputs.gl.trialGeneration
    private val interruption = inputs.gate.engineInterruption.value.generation
    val stopped = MutableStateFlow(false)
    // Capture only the first cause. Never log per-frame or retain image data.
    @Volatile var firstStop: TrialStop? = null
        private set

    fun stop(reason: String = "owner") {
        if (!stopped.compareAndSet(false, true)) return
        val now = SystemClock.elapsedRealtime()
        val sample = inputs.driving.value
        val frame = inputs.gl.trialFrameMs
        val cause = when {
            reverse != inputs.gear.reverseGeneration || inputs.gear.reversing -> "reverse"
            stockEpoch != inputs.stock.changes.value || inputs.stock.pendingOrActive -> "stock"
            epoch != inputs.gl.previewEpoch -> "source"
            interruption != inputs.gate.engineInterruption.value.generation -> "interruption"
            sample == null || now - sample.atMs !in 0 until 500L -> "CAN"
            frameGeneration != inputs.gl.trialGeneration || frame == 0L || now - frame !in 0 until 500L -> "OES"
            else -> reason
        }
        firstStop = TrialStop(
            reason, cause, now, sample?.let { now - it.atMs }, frame.takeIf { it > 0 }?.let { now - it },
        )
    }

    fun current(): Boolean {
        if (stopped.value) return false
        if (stockEpoch != inputs.stock.changes.value || reverse != inputs.gear.reverseGeneration || epoch != inputs.gl.previewEpoch ||
            interruption != inputs.gate.engineInterruption.value.generation ||
            !inputs.eligible(SystemClock.elapsedRealtime(), start) || frameGeneration != inputs.gl.trialGeneration) stop("eligibility")
        return !stopped.value
    }
}

internal data class TrialStop(val requestedBy: String, val reason: String, val atMs: Long, val canAgeMs: Long?, val frameAgeMs: Long?)

internal class TrialImage(val trial: ParkTrial, val lookup: GroundLookup)

/** Single writer on the GL thread. Redrawing an already latched image only reads this state. */
internal class TrialFrameClock {
    @Volatile var frameMs = 0L
        private set
    @Volatile var generation = 0L
        private set

    fun latch(sensorNs: Long, previousNs: Long, nowNs: Long, supported: Boolean) {
        if (supported && sensorNs > previousNs && sensorNs >= 1_000_000L &&
            nowNs - sensorNs in 0 until 500_000_000L) frameMs = sensorNs / 1_000_000
        else revoke()
    }

    fun revoke() {
        if (frameMs == 0L) return
        frameMs = 0L
        generation++
    }
}
