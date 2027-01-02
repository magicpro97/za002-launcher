package com.magicpro97.za002launcher.detect

import android.content.Context
import android.media.Image
import android.os.SystemClock
import com.magicpro97.za002launcher.data.exportLauncherConfig
import com.magicpro97.za002launcher.data.camera.readQuadTileCalibrations
import com.magicpro97.za002launcher.data.camera.readQuadTileInsets
import com.magicpro97.za002launcher.data.launcherDataStore
import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.QuadStore
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.quadReady
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

internal class ParkQuadCapture(
    private val context: Context,
    private val scope: CoroutineScope,
    private val sample: () -> DrivingSample?,
    private val config: () -> QuadCameraConfig,
    private val epoch: () -> Long,
    private val permitted: () -> Boolean,
    private val log: (String) -> Unit,
) {
    private companion object {
        val gate = QuadAdmission()
    }

    fun offer(image: Image, nowNs: Long, realtime: Boolean, sessionStartNs: Long) {
        val parked = sample() ?: return
        if (!parked.quadReady(SystemClock.elapsedRealtime()) || gate.done(parked)) return
        val quad = config()
        if (quad.feedMode != CameraFeedMode.QUAD_2X2 || !permitted()) return
        val width = image.width
        val height = image.height
        if (width !in 4..1280 || height !in 4..720 || width % 2 != 0 || height % 2 != 0) return
        val generation = epoch()
        val timestamp = image.timestamp
        if (!gate.claim(parked, timestamp, nowNs, realtime, sessionStartNs)) return
        try {
            val at = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - timestamp) / 1_000_000L
            // Never hand an Image or a borrowed buffer to the IO job.
            val planes = image.planes.map { plane ->
                val source = plane.buffer.duplicate()
                require(source.remaining() in 1..1048576)
                QuadPlane(ByteArray(source.remaining()).also { source.get(it) }, plane.rowStride, plane.pixelStride)
            }
            scope.launch(Dispatchers.IO) {
                fun allowed(): Boolean {
                    val current = sample() ?: return false
                    return isActive && gate.matches(parked, current, SystemClock.elapsedRealtime()) &&
                        permitted() && epoch() == generation && config() == quad
                }
                try {
                    if (!allowed()) return@launch
                    val settings = withTimeout(2000) { context.launcherDataStore.data.first() }
                    val slots = JSONObject()
                    for (angle in CameraViewAngle.entries) {
                        if (angle == CameraViewAngle.ALL_4) continue
                        val slot = quad.cameraMap.slot(angle)
                        slots.put(angle.name, JSONObject().put("quadrant", slot.quadrant)
                            .put("rotationDeg", slot.rotationDeg).put("flipX", slot.flipX).put("flipY", slot.flipY))
                    }
                    val metadata = JSONObject().put("capturedUnixMs", at).put("imageTimestampNs", timestamp)
                        .put("timestampSource", "REALTIME").put("parkSinceElapsedMs", parked.quadSinceMs)
                        .put("width", width).put("height", height).put("format", "I420")
                        .put("feed", quad.feedMode.name).put("activeSlots", slots)
                        .put("surround", "surround.bmp: launcher split CPU reference 266x360 without HUD")
                        .put("settings", exportLauncherConfig(settings)).toString()
                    val pixels = packI420(width, height, planes)
                    val bmp = surroundBmp(pixels, width, height, quad.cameraMap,
                        settings.readQuadTileCalibrations(), settings.readQuadTileInsets(), ::allowed) ?: return@launch
                    if (allowed() && QuadStore(context.noBackupFilesDir).save(at, metadata, pixels, bmp, ::allowed)) {
                        gate.saved(parked)
                        log("quad snapshot saved")
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    log("quad snapshot skipped: " + failure.javaClass.simpleName)
                }
            }.invokeOnCompletion { gate.release() }
        } catch (failure: RuntimeException) {
            gate.release()
            log("quad copy skipped: " + failure.javaClass.simpleName)
        }
    }
}

internal class QuadAdmission {
    private val busy = AtomicBoolean()
    @Volatile private var last = 0L
    fun done(sample: DrivingSample) = sample.parkGeneration <= last
    private var attempted = 0L
    private var retryAtNs = 0L

    fun claim(sample: DrivingSample, exposureNs: Long, nowNs: Long, realtime: Boolean, sessionStartNs: Long): Boolean {
        // USB timestamps are elapsedRealtime milliseconds. quadSinceMs resets on every
        // non-parked observation and every >=500 ms gap, even if drain sees a newer sample.
        if (!realtime || sessionStartNs <= 0 || exposureNs < sessionStartNs || exposureNs > nowNs ||
            nowNs - exposureNs >= 500_000_000L || !sample.quadReady(nowNs / 1_000_000L) ||
            exposureNs / 1_000_000L - sample.quadSinceMs < 1000L) return false
        if (!busy.compareAndSet(false, true)) return false
        if (done(sample) || sample.parkGeneration < attempted ||
            (sample.parkGeneration == attempted && nowNs < retryAtNs)) {
            release()
            return false
        }
        retryAtNs = if (attempted == sample.parkGeneration) Long.MAX_VALUE else nowNs + 1_000_000_000L
        attempted = sample.parkGeneration
        return true
    }
    fun saved(sample: DrivingSample) { last = sample.parkGeneration }
    fun release() = busy.set(false)
    fun matches(start: DrivingSample, current: DrivingSample, now: Long) =
        current.parkGeneration == start.parkGeneration && current.quadSinceMs == start.quadSinceMs &&
            current.quadReady(now)
}

internal data class QuadPlane(val bytes: ByteArray, val row: Int, val step: Int)

internal fun packI420(width: Int, height: Int, planes: List<QuadPlane>): ByteArray {
    require(planes.size == 3)
    val output = ByteArray(width * height * 3 / 2)
    var pos = 0
    planes.forEachIndexed { index, plane ->
        val divisor = if (index == 0) 1 else 2
        val columns = width / divisor
        require(plane.step in 1..2 && plane.row >= (columns - 1) * plane.step + 1)
        repeat(height / divisor) { y ->
            val offset = y * plane.row
            if (plane.step == 1) {
                plane.bytes.copyInto(output, pos, offset, offset + columns)
                pos += columns
            } else {
                repeat(columns) { x -> output[pos++] = plane.bytes[offset + 2 * x] }
            }
        }
    }
    return output
}
