package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.BoxReject
import com.magicpro97.za002launcher.domain.adas.FarCrop
import com.magicpro97.za002launcher.domain.adas.MAX_BOX_AREA_FRAC
import com.magicpro97.za002launcher.domain.adas.SIDE_DUPLICATE_CONTAIN
import com.magicpro97.za002launcher.domain.adas.SIDE_TILE_LARGE_UP_MAX
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.boxReject
import com.magicpro97.za002launcher.domain.adas.calibrated
import com.magicpro97.za002launcher.domain.adas.distanceMeters
import com.magicpro97.za002launcher.domain.adas.iou
import com.magicpro97.za002launcher.domain.adas.isValidBox
import com.magicpro97.za002launcher.domain.adas.warnLevel
import com.magicpro97.za002launcher.domain.camera.BodyLine
import com.magicpro97.za002launcher.domain.camera.CameraSlot
import com.magicpro97.za002launcher.domain.adas.onBody
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

/** SSD MobileNet V1 300 int8: COCO 90-class head, 300x300 uint8 input, 4.2 MB. */
const val MODEL_ASSET = "ssd-mobilenet-v1-300-int8.tflite"

/** Confidences tuned for wide-angle AHD fisheye cameras & Vietnamese motorcycles/traffic.
 * ponytail: 0.5 / 0.28 are deliberate choices, not model defaults. Lowering these (e.g. → 0.32)
 * brings in full-frame artifacts at ~0.33 confidence → RED collision alert every frame on static
 * scenes (confirmed regression commit a105153 → c7e969f). Raise NEAR_THRESHOLD only with a
 * measured FP/min number on a DVR clip (see harness in AdasHarnessTest.kt). */
const val NEAR_THRESHOLD = 0.5f
const val FAR_THRESHOLD = 0.28f

/**
 * Cars and trucks in the upright LEFT / RIGHT end crops. Seen flat from the side they score lower: a white car
 * overtaking in DVR 13-44-34 is kept in 16 of 49 frames instead of 12 and the SUV of 17-08-05 in 35 of 47 instead
 * of 32, with no new false frame in 8 clips by day and night. People and motorcycles stay at 0.5.
 */
internal const val SIDE_VEHICLE_THRESHOLD = 0.45f

/** Two detections of the same object from two tiles: keep the more confident one. */
const val ROI_NMS_IOU = 0.5f

private val FISHEYE_VEHICLE_CLASSES = setOf(ObjectClass.CAR, ObjectClass.TRUCK, ObjectClass.MOTORCYCLE)

/**
 * A crop of the native frame, letterboxed into the square model input. Fractions, not pixels, so a
 * mirrored or cropped frame still lands on the same piece of road.
 *
 * At 1600x720 the two far tiles are native 300x300 crops (scale 1.0, no shrinking at all): a 1.5 m
 * car at 50 m is 20 px on the frame and SSD300 needs 21, so the horizon band reaches ~48 m - and 21
 * px is exactly why nothing below scale 1.0 can carry 50 m. The near tile (1000x420) scales by 0.3
 * for the 0..25 m band and both kerbs, where a person is fat in the frame and 21 px is plenty.
 */
data class Roi(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val threshold: Float,
) {
    /** Model pixels per frame pixel for this crop (letterbox keeps the aspect, no stretch). */
    fun scale(inputPx: Int): Float = inputPx.toFloat() / max(w, h)

    /** Frame pixels of height for a box of [inputPx] in the model input. */
    fun realHeightPx(inputPx: Float, modelPx: Int): Float = inputPx / scale(modelPx)

    /** Classifies one box: real pixels back from the model square, then into frame coordinates. */
    fun toFrame(box: FloatArray, modelPx: Int, frameW: Int, frameH: Int): Rect {
        val s = scale(modelPx)
        val padX = (modelPx - w * s) / 2f
        val padY = (modelPx - h * s) / 2f
        return Rect(
            left = ((box[1] * modelPx - padX) / s + x).coerceIn(0f, frameW.toFloat()),
            top = ((box[0] * modelPx - padY) / s + y).coerceIn(0f, frameH.toFloat()),
            right = ((box[3] * modelPx - padX) / s + x).coerceIn(0f, frameW.toFloat()),
            bottom = ((box[2] * modelPx - padY) / s + y).coerceIn(0f, frameH.toFloat()),
        )
    }
}

data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val cx: Float get() = (left + right) / 2f
}

/**
 * Empirically calibrated wide-angle ROI fractions on real VinFast VF3 4-camera `.ts` footage
 * (82 frames × 4 angles = 328 views):
 * - FRONT: `X: 0.06..0.94`, `Y: 0.12..0.84` — trims the 16% blue VF3 front hood/bumper (which
 *   starts at Y=85.3% center / 71.9% corners and previously caused giant ego-hood false positives)
 *   and dark lens vignette corners while widening top to 0.12 so close vans/trucks are not clipped.
 * - REAR: `X: 0.06..0.94`, `Y: 0.00..0.84` — opens top ceiling to 0.00 so close vehicles near the
 *   downward-tilted fisheye horizon are never roof-clipped, while keeping bottom 0.84 bumper trim.
 * - LEFT / RIGHT: `X: 0.06..0.94`, `Y: 0.00..0.80` — opens top ceiling to 0.00 (raises near-vehicle
 *   recall from 0% -> 34.2% and blind-spot SUV recall from 0/10 -> 6/10 at 0 ms CPU) while keeping
 *   bottom 0.80 VF3 blue door trim.
 */
private const val FRONT_NEAR_X0 = 0.06f
private const val FRONT_NEAR_X1 = 0.94f
private const val FRONT_NEAR_Y0 = 0.12f
private const val FRONT_NEAR_Y1 = 0.84f

private const val REAR_NEAR_X0 = 0.06f
private const val REAR_NEAR_X1 = 0.94f
private const val REAR_NEAR_Y0 = 0.00f
private const val REAR_NEAR_Y1 = 0.84f

private const val SIDE_NEAR_X0 = 0.06f
private const val SIDE_NEAR_X1 = 0.94f
private const val SIDE_NEAR_Y0 = 0.00f
private const val SIDE_NEAR_Y1 = 0.80f

/**
 * The far tile: one square crop of [cropW] native px, centred on the lane and on the horizon band
 * (y 250..550 of 720), scaled into the 300 input. The width comes from the legal safe distance for
 * the current speed (see [farCropWidth]), so a slow car inspects 35 m and a fast one 70 m — the tile
 * zooms in instead of throwing pixels away, and the 21 px floor holds at every band.
 */
fun farRoi(frameW: Int, frameH: Int, cropW: Int): Roi {
    // cropW is calibrated for the 1600-px panel; scale proportionally for downscaled captures (e.g. 320x180).
    val scale = frameW / 1600f
    val scaled = (cropW * scale).roundToInt()
    val maxSize = minOf(frameW, frameH, 600)
    val minSize = (140 * scale).roundToInt().coerceIn(32, maxSize)
    val size = scaled.coerceIn(minSize, maxSize)
    val centreX = (frameW * 800f / 1600f).roundToInt()
    val centreY = (frameH * 400f / 720f).roundToInt()
    val x = (centreX - size / 2).coerceIn(0, frameW - size)
    val y = (centreY - size / 2).coerceIn(0, frameH - size)
    return Roi(x, y, size, size, FAR_THRESHOLD)
}

internal fun Warning.containsVehiclePart(part: Warning): Boolean {
    if (objectClass != ObjectClass.CAR && objectClass != ObjectClass.TRUCK) return false
    if (part.objectClass != ObjectClass.CAR && part.objectClass != ObjectClass.TRUCK) return false
    return (part.left + part.right) / 2f in left..right && (part.top + part.bottom) / 2f in top..bottom &&
        (part.right - part.left) * (part.bottom - part.top) < (right - left) * (bottom - top)
}

/** The upright VF3 DVR front view has its road horizon around y=60/180. */
internal fun cameraFarRoi(w: Int, h: Int, cropW: Int, slot: CameraSlot): Roi {
    val roi = farRoi(w, h, cropW)
    return if (slot == CameraSlot(0, 0)) roi.copy(y = (h / 3 - roi.h / 2).coerceAtLeast(0)) else roi
}

/**
 * The near tile for [side]: empirically calibrated VF3 wide-angle road coverage.
 */
fun nearRoi(frameW: Int, frameH: Int, side: SurroundSide = SurroundSide.FRONT): Roi = when (side) {
    SurroundSide.FRONT -> roi(frameW, frameH, FRONT_NEAR_X0, FRONT_NEAR_X1, FRONT_NEAR_Y0, FRONT_NEAR_Y1, NEAR_THRESHOLD)
    SurroundSide.REAR -> roi(frameW, frameH, REAR_NEAR_X0, REAR_NEAR_X1, REAR_NEAR_Y0, REAR_NEAR_Y1, NEAR_THRESHOLD)
    SurroundSide.LEFT, SurroundSide.RIGHT ->
        roi(frameW, frameH, SIDE_NEAR_X0, SIDE_NEAR_X1, SIDE_NEAR_Y0, SIDE_NEAR_Y1, NEAR_THRESHOLD)
}

// The sampler already applied the slot rotation. Cover the road from front to rear
// with equal-scale overlapping tiles, retaining the central crop's SSD magnification.
internal fun uprightSideRoi(side: SurroundSide, slot: CameraSlot?, w: Int, h: Int): Roi? {
    if (slot == null || slot.flipX || slot.flipY) return null
    val known = when (side) {
        SurroundSide.LEFT -> slot.quadrant == 2 && (slot.rotationDeg == 0 || slot.rotationDeg == 270)
        SurroundSide.RIGHT -> slot.quadrant == 3 && (slot.rotationDeg == 0 || slot.rotationDeg == 90)
        else -> false
    }
    if (!known) return null
    return roi(w, h, 0.22f, 0.78f, 0f, 0.60f, NEAR_THRESHOLD)
}

/** LARGE_UP: the box covers more than [SIDE_TILE_LARGE_UP_MAX] of one upright side tile. */
internal fun Warning.exceedsSideTile(tile: Roi): Boolean =
    (right - left) * (bottom - top) > SIDE_TILE_LARGE_UP_MAX * tile.w * tile.h

/**
 * Side tiles only: drops a box over the old 0.55-tile limit when it covers a smaller same-class box
 * by [SIDE_DUPLICATE_CONTAIN]; a large box with no such partner stays, it is how a close car shows.
 */
internal fun List<Warning>.dropSideDuplicates(tile: Roi): List<Warning> {
    val bigArea = MAX_BOX_AREA_FRAC * tile.w * tile.h
    return filterNot { big ->
        val area = (big.right - big.left) * (big.bottom - big.top)
        area > bigArea && any { small ->
            val smallArea = (small.right - small.left) * (small.bottom - small.top)
            small !== big && small.objectClass == big.objectClass && smallArea < area && smallArea > 0f &&
                (minOf(big.right, small.right) - maxOf(big.left, small.left)).coerceAtLeast(0f) *
                (minOf(big.bottom, small.bottom) - maxOf(big.top, small.top)).coerceAtLeast(0f) >=
                SIDE_DUPLICATE_CONTAIN * smallArea
        }
    }
}

internal fun Roi.sideEnd(frameW: Int, right: Boolean): Roi {
    val inset = (frameW * SIDE_NEAR_X0).roundToInt()
    return copy(x = if (right) frameW - inset - w else inset)
}

private fun roi(
    frameW: Int,
    frameH: Int,
    fx0: Float,
    fx1: Float,
    fy0: Float,
    fy1: Float,
    threshold: Float,
): Roi {
    // Double math then round: 250f/720f * 720 is 249.99998 in Float, which would shave a pixel.
    val x0 = (frameW * fx0.toDouble()).roundToInt().coerceIn(0, frameW - 1)
    val x1 = (frameW * fx1.toDouble()).roundToInt().coerceIn(x0 + 1, frameW)
    val y0 = (frameH * fy0.toDouble()).roundToInt().coerceIn(0, frameH - 1)
    val y1 = (frameH * fy1.toDouble()).roundToInt().coerceIn(y0 + 1, frameH)
    return Roi(x0, y0, x1 - x0, y1 - y0, threshold)
}

/**
 * Plain Interpreter over the TF COCO int8 sample. Its graph ends in `TFLite_Detection_PostProcess`,
 * so boxes arrive already decoded, sigmoid-scored and NMS'd (IoU 0.6) in normalized
 * [ymin, xmin, ymax, xmax] — no anchor decoding to re-implement.
 *
 * Three native tiles per frame instead of the whole frame squashed into one square: 1600x720 into 300
 * px shrinks by 0.2, so a 1.5 m car at 50 m became 4 px and SSD never fired. The two far tiles are
 * crops at native resolution (scale 1.0), the near tile is scaled 0.3, and all three result sets are
 * NMS'd together. Two inferences on a far frame, one otherwise; the far tile runs every FAR_STEP frames.
 */
class FrameDetector internal constructor(
    context: Context,
    numThreads: Int,
    afterInterpreterOpened: ((Interpreter) -> Unit)?,
) : AutoCloseable {
    // 4 threads matches the 4 big A55 cores and gave the lowest weighted latency in DetectLatencyTest.
    constructor(context: Context, numThreads: Int = 4) : this(context, numThreads, null)

    private val interpreter: Interpreter
    private val inputHeight: Int
    private val inputWidth: Int
    private val inputScale: Float
    private val inputZeroPoint: Int
    private val inputBuffer: ByteBuffer
    private val quantLut: ByteArray
    private val rgbBytes: ByteArray
    private val square: Bitmap
    private val squareCanvas: Canvas
    private val pixels: IntArray
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val srcRect = android.graphics.Rect()
    private val dstRect = RectF()
    private val inputsArray: Array<Any>
    private val boxBuf = FloatArray(4)
    private val maxDetections: Int
    private val boxesOut: Array<Array<FloatArray>>
    private val classesOut: Array<FloatArray>
    private val scoresOut: Array<FloatArray>
    private val countOut = FloatArray(1)
    private val outputs: Map<Int, Any>

    init {
        interpreter = Interpreter(loadModel(context), Interpreter.Options().apply { setNumThreads(numThreads) })
        var bitmap: Bitmap? = null
        try {
            afterInterpreterOpened?.invoke(interpreter)
            val inputTensor = interpreter.getInputTensor(0)
            inputHeight = inputTensor.shape()[1]
            inputWidth = inputTensor.shape()[2]
            inputScale = inputTensor.quantizationParams().scale
            inputZeroPoint = inputTensor.quantizationParams().zeroPoint
            val inputLength = inputWidth * inputHeight * 3
            inputBuffer = ByteBuffer.allocateDirect(inputLength).order(ByteOrder.nativeOrder())
            quantLut = ByteArray(256) { quantize(it) }
            rgbBytes = ByteArray(inputLength)
            square = Bitmap.createBitmap(inputWidth, inputHeight, Bitmap.Config.ARGB_8888)
            bitmap = square
            squareCanvas = Canvas(square).apply { drawColor(Color.BLACK) }
            pixels = IntArray(inputWidth * inputHeight)
            inputsArray = arrayOf(inputBuffer)

            // Pinned SSD300 outputs are overwritten each inference.
            maxDetections = runCatching {
                interpreter.getOutputTensor(0).shape().let { if (it.size >= 2) it[1] else 10 }
            }.getOrDefault(10)
            boxesOut = Array(1) { Array(maxDetections) { FloatArray(4) } }
            classesOut = Array(1) { FloatArray(maxDetections) }
            scoresOut = Array(1) { FloatArray(maxDetections) }
            outputs = mapOf(0 to boxesOut, 1 to classesOut, 2 to scoresOut, 3 to countOut)
        } catch (failure: Throwable) {
            runCatching { bitmap?.recycle() }.exceptionOrNull()?.let(failure::addSuppressed)
            runCatching { interpreter.close() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    /** Tiles the last [detect] call actually ran: all side tiles are near. */
    var lastIncludedFar = false
        private set
    var lastTiles = 0
        private set

    /**
     * Detection count after NMS and before [isValidBox] filter, from the last [detect] call.
     * Useful for diagnostics: compare [lastRawCount] with the returned list size.
     */
    var lastRawCount: Int = 0; private set

    /** [isValidBox] filter rejection count from the last [detect] call (raw - kept after filter). */
    var lastFilteredCount: Int = 0; private set

    /** Maximum box-to-frame area fraction among all raw detections in the last [detect] call. */
    var lastMaxBoxAreaFrac: Float = 0f; private set

    /** Top raw score among all detections in the last [detect] call. */
    var lastTopScore: Float = 0f; private set

    internal var lastFisheyeSample: FisheyeSample? = null; private set

    /**
     * LEFT / RIGHT / REAR boxes from the last [detect] call that passed the score but failed as
     * LARGE (incl. the upright tile rule) or CURB: near-latch evidence for [Tracker.update], never
     * tracks of their own. Always empty for FRONT.
     */
    internal var lastNearEvidence: List<Warning> = emptyList(); private set

    /**
     * One frame in, warning rows out. Coordinates are in [frame] pixels.
     * When [farTileFrame] is provided (extracted directly from a high-resolution `>= 640×360`
     * camera quadrant), the far inference reads crisp native pixels instead of upscaling [frame].
     */
    internal fun detect(
        frame: Bitmap,
        crop: FarCrop? = null,
        includeFar: Boolean = true,
        side: SurroundSide = SurroundSide.FRONT,
        farTileFrame: Bitmap? = null,
        farTileRoi: Roi? = null,
        rearLowLight: Boolean = false,
        fisheyeRange: FisheyeRange? = null,
        frontLens: Vf3Fisheye? = null,
        useDefaultFisheyePose: Boolean = false,
        stats: DetectionStats? = null,
        cameraSlot: CameraSlot? = null,
        bodyLine: BodyLine? = null,
        bodyTurnDeg: Int = 0,
    ): List<Warning> {
        val rows = ArrayList<Warning>(8)
        var far: Roi? = null
        var ranTiles = 0
        if (includeFar && crop != null) {
            val fRoi = farTileRoi ?: farRoi(frame.width, frame.height, crop.widthPx)
            far = fRoi
            if (farTileFrame != null) {
                rows += detectTileFromSource(
                    source = farTileFrame,
                    srcX = 0,
                    srcY = 0,
                    srcW = farTileFrame.width,
                    srcH = farTileFrame.height,
                    mappingRoi = fRoi,
                    farTile = true,
                    stats = stats,
                    frameW = frame.width,
                    frameH = frame.height,
                )
            } else {
                rows += detectTile(frame, fRoi, stats, farTile = true)
            }
            ranTiles++
        }
        val upright = uprightSideRoi(side, cameraSlot, frame.width, frame.height)
        val near = upright ?: nearRoi(frame.width, frame.height, side)
        // The two end crops of a side overlap by 78 px and miss next to nothing the centre crop finds
        // (SUV and white car, DVR 17-08-05 and 13-44-34), for two inferences a look instead of three.
        var nearRows = if (upright == null) {
            detectTile(frame, near, stats, side == SurroundSide.REAR && rearLowLight)
        } else {
            detectTile(frame, upright.sideEnd(frame.width, right = false), stats, vehicleScore = SIDE_VEHICLE_THRESHOLD) +
                detectTile(frame, upright.sideEnd(frame.width, right = true), stats, vehicleScore = SIDE_VEHICLE_THRESHOLD)
        }
        rows += nearRows
        ranTiles += if (upright == null) 1 else 2
        lastTiles = ranTiles
        lastIncludedFar = far != null
        stats?.frame(lastIncludedFar, rows.size)
        if (bodyLine != null) {
            rows.removeAll { box ->
                box.turned(bodyTurnDeg, frame.width.toFloat(), frame.height.toFloat())
                    .onBody(bodyLine, frame.width, frame.height).also { if (it) stats?.bodyReject(box) }
            }
            nearRows = nearRows.filter { it in rows }
        }
        // Low IoU is common for a zoomed fragment inside a complete near vehicle.
        // Suppress just that fragment, leaving other objects in the far tile visible.
        if (far != null && nearRows.isNotEmpty()) {
            rows.removeAll { fragment ->
                fragment.farTile && nearRows.any { n ->
                    n.isValidBox(frame.width.toFloat(), frame.height.toFloat(), side) && n.containsVehiclePart(fragment)
                }
            }
        }
        val afterNms = nms(rows)
        lastRawCount = afterNms.size
        lastTopScore = afterNms.maxOfOrNull { it.confidence.toDouble() }?.toFloat() ?: 0f
        val fw = frame.width.toFloat(); val fh = frame.height.toFloat()
        lastFisheyeSample = null
        val evidence = ArrayList<Warning>(0)
        lastMaxBoxAreaFrac = afterNms.maxOfOrNull { w ->
            (((w.right - w.left) * (w.bottom - w.top)) / (fw * fh)).toDouble()
        }?.toFloat() ?: 0f
        // Apply shared geometric validity filter — rejects full-frame & REAR curb/sidewalk artifacts.
        val kept = afterNms.filter {
            // Partial objects on the far crop boundary have unreliable height and TTC.
            val reject = it.boxReject(fw, fh, side) ?: when {
                upright != null && it.exceedsSideTile(upright) -> BoxReject.LARGE
                far != null && it.farTile && (it.left <= far.x + 1 || it.top <= far.y + 1 ||
                    it.right >= far.x + far.w - 1 || it.bottom >= far.y + far.h - 1) -> BoxReject.EDGE
                else -> null
            }
            stats?.afterNms(reject, it)
            if (side != SurroundSide.FRONT && (reject == BoxReject.LARGE || reject == BoxReject.CURB)) evidence += it
            reject == null
        }.let { if (upright != null) it.dropSideDuplicates(upright) else it }
        lastNearEvidence = evidence
        lastFilteredCount = afterNms.size - kept.size
        val hits = kept.map { warning ->
            if (frontLens == null || side != SurroundSide.FRONT || warning !in nearRows ||
                warning.objectClass !in FISHEYE_VEHICLE_CLASSES
            ) return@map warning.calibrated(side)
            val reading = frontLens.measure(warning, near, frame.width, frame.height, fisheyeRange, useDefaultFisheyePose)
            if (lastFisheyeSample == null || reading.estimate == null) {
                lastFisheyeSample = FisheyeSample(warning.bottom / fh, warning.distanceM, reading)
            }
            warning.calibrated(side, reading.estimate)
        }
        if (side == SurroundSide.REAR) {
            RearRange.record(android.os.SystemClock.elapsedRealtime(), cameraSlot, frame.width, frame.height, hits)
        }
        return hits
    }

    /** Run one tile: crop, letterbox, infer, map every box back into frame pixels. */
    private fun detectTile(
        frame: Bitmap,
        roi: Roi,
        stats: DetectionStats?,
        rearLowLight: Boolean = false,
        farTile: Boolean = false,
        vehicleScore: Float = roi.threshold,
    ): List<Warning> =
        detectTileFromSource(
            source = frame,
            srcX = roi.x,
            srcY = roi.y,
            srcW = roi.w,
            srcH = roi.h,
            mappingRoi = roi,
            farTile = farTile,
            stats = stats,
            frameW = frame.width,
            frameH = frame.height,
            rearLowLight = rearLowLight,
            vehicleScore = vehicleScore,
        )

    private fun detectTileFromSource(
        source: Bitmap,
        srcX: Int,
        srcY: Int,
        srcW: Int,
        srcH: Int,
        mappingRoi: Roi,
        farTile: Boolean,
        stats: DetectionStats?,
        frameW: Int,
        frameH: Int,
        rearLowLight: Boolean = false,
        vehicleScore: Float = mappingRoi.threshold,
    ): List<Warning> {
        val s = inputWidth.toFloat() / max(srcW, srcH).coerceAtLeast(1)
        // One draw scales the crop straight into the square: no per-tile Bitmap allocation.
        val dstW = (srcW * s).roundToInt().coerceAtLeast(1)
        val dstH = (srcH * s).roundToInt().coerceAtLeast(1)
        val dx = (inputWidth - dstW) / 2f
        val dy = (inputHeight - dstH) / 2f
        squareCanvas.drawColor(Color.BLACK)
        srcRect.set(srcX, srcY, srcX + srcW, srcY + srcH)
        dstRect.set(dx, dy, dx + dstW, dy + dstH)
        squareCanvas.drawBitmap(source, srcRect, dstRect, paint)
        square.getPixels(pixels, 0, inputWidth, 0, 0, inputWidth, inputHeight)
        val lut = quantLut
        val dst = rgbBytes
        var o = 0
        for (pixel in pixels) {
            dst[o++] = lut[(pixel ushr 16) and 0xFF]
            dst[o++] = lut[(pixel ushr 8) and 0xFF]
            dst[o++] = lut[pixel and 0xFF]
        }
        inputBuffer.rewind()
        inputBuffer.put(dst)
        inputBuffer.rewind()

        // Pinned outputs: TFLite overwrites these arrays, it does not reallocate them per run.
        interpreter.runForMultipleInputsOutputs(inputsArray, outputs)
        val count = countOut[0].roundToInt().coerceIn(0, maxDetections)

        val out = ArrayList<Warning>(count)
        val minScore = if (rearLowLight) REAR_LOW_LIGHT_SCORE else vehicleScore
        for (i in 0 until count) {
            val confidence = scoresOut[0][i]
            if (!confidence.isFinite()) continue
            if (stats == null && confidence < minScore) continue
            val objectClass = ObjectClass.COCO_INDEX[classesOut[0][i].roundToInt()]
            stats?.candidate(objectClass, confidence)
            if (objectClass == null || confidence < minScore) continue
            val raw = boxesOut[0][i]
            boxBuf[0] = raw[0].coerceIn(0f, 1f)
            boxBuf[1] = raw[1].coerceIn(0f, 1f)
            boxBuf[2] = raw[2].coerceIn(0f, 1f)
            boxBuf[3] = raw[3].coerceIn(0f, 1f)
            val rect = mappingRoi.toFrame(boxBuf, inputWidth, frameW, frameH)
            val fourWheels = objectClass == ObjectClass.CAR || objectClass == ObjectClass.TRUCK
            if (confidence < (if (fourWheels) vehicleScore else mappingRoi.threshold) &&
                !allowsDimRearCar(confidence, objectClass, rect.left / frameW, rect.right / frameW)
            ) continue
            // The distance wants the box height in FRAME pixels at the full frame width.
            val realHeight = mappingRoi.realHeightPx((boxBuf[2] - boxBuf[0]) * inputHeight, inputWidth)
            val distance = distanceMeters(realHeight, objectClass.realHeightM, frameW.toFloat())
            out += Warning(
                objectClass, confidence,
                rect.left, rect.top, rect.right, rect.bottom,
                distance, warnLevel(distance), modelScale = mappingRoi.scale(inputWidth),
                farTile = farTile, boxHeightPx = realHeight,
            )
        }
        return out
    }

    /** Same box from both tiles: keep the more confident read, never both. */
    private fun nms(warnings: List<Warning>): List<Warning> {
        val sorted = warnings.sortedByDescending { it.confidence }
        val kept = ArrayList<Warning>(sorted.size)
        for (w in sorted) {
            if (kept.none { iou(it, w) >= ROI_NMS_IOU }) kept += w
        }
        return kept
    }

    /**
     * This tensor's real range is [-1, 1]: a pixel c maps to real 2c/255 - 1, then to a quantized byte.
     * - uint8 input (zeroPoint ~ 128): output [0, 255] stored as signed bytes (-128..127 bit patterns).
     * - int8 input (zeroPoint ~ 0): output [-128, 127] — coerceIn(0,255) would clip dark pixels to 0.
     * ponytail: auto-select coerceIn range from zeroPoint; .toByte() wraps correctly for both cases.
     */
    private fun quantize(channel: Int): Byte {
        val real = channel / 255f * 2f - 1f
        val q = (real / inputScale + inputZeroPoint).roundToInt()
        // uint8 tensors have zeroPoint ≥ 64 (typically 128); int8 tensors have zeroPoint < 64 (typically 0).
        return if (inputZeroPoint >= 64) q.coerceIn(0, 255).toByte()
        else q.coerceIn(-128, 127).toByte()
    }

    /** Returns "scale=X zeroPoint=Y" for ADAS Settings diagnostics. */
    fun diagnosticQuantParams(): String = "scale=$inputScale zeroPoint=$inputZeroPoint"

    /** Direct copy: mmap from a closed AssetFileDescriptor faults inside the TFLite JNI. */
    private fun loadModel(context: Context): ByteBuffer =
        context.assets.open(MODEL_ASSET).use { stream ->
            val bytes = stream.readBytes()
            ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
                put(bytes)
                rewind()
            }
        }

    override fun close() {
        square.recycle()
        interpreter.close()
    }
}

/** One camera direction per heartbeat. Counts include both front tiles, before tracking. */
internal class DetectionStats(private val observer: ((Warning, BoxReject?) -> Unit)? = null) {
    private var frames = 0
    private var far = 0
    private var outputs = 0
    private var candidates = 0
    private var vehiclePeak = 0f
    private var passed = 0
    private var raw = 0
    private val rejects = IntArray(BoxReject.entries.size)

    fun candidate(kind: ObjectClass?, score: Float) {
        outputs++
        if (kind == null) return
        candidates++
        if (kind == ObjectClass.CAR || kind == ObjectClass.TRUCK) vehiclePeak = max(vehiclePeak, score)
    }

    fun frame(includedFar: Boolean, accepted: Int) {
        frames++
        if (includedFar) far++
        passed += accepted
    }

    private var bestRejectedVehicle: Warning? = null
    private var rejection: BoxReject? = null
    private var bestKept: Warning? = null

    fun bodyReject(box: Warning) {
        observer?.invoke(box, BoxReject.BODY)
        rejects[BoxReject.BODY.ordinal]++
    }

    fun afterNms(reason: BoxReject?, box: Warning) {
        observer?.invoke(box, reason)
        raw++
        if (reason == null) {
            if (box.confidence > (bestKept?.confidence ?: -1f)) bestKept = box
            return
        }
        rejects[reason.ordinal]++
        if ((box.objectClass == ObjectClass.CAR || box.objectClass == ObjectClass.TRUCK) &&
            box.confidence > (bestRejectedVehicle?.confidence ?: -1f)
        ) {
            bestRejectedVehicle = box
            rejection = reason
        }
    }

    private fun Warning.summary() =
        "${objectClass.name}${(confidence * 100).toInt()}@${left.roundToInt()},${top.roundToInt()}," +
            "${(right - left).roundToInt()}x${(bottom - top).roundToInt()}" +
            if (modelScale == 1f) "" else "/${if (farTile) "f" else "n"}${((right - left) * modelScale).roundToInt()}x${((bottom - top) * modelScale).roundToInt()}"

    fun drain(tracks: List<Track> = emptyList()): String {
        val snapshot = if (tracks.isEmpty()) "" else tracks.take(2).joinToString(",", " live=${tracks.size}:") {
            "#${it.id}m${it.consecutiveMisses}=${it.warning.summary()}"
        }
        if (frames == 0) return "-$snapshot"
        // frames/far, peak car or truck %, finite outputs / supported candidates / score pass / NMS / kept.
        val result = "$frames/$far v${(vehiclePeak * 100).toInt()} $outputs/$candidates/$passed/$raw/${raw - rejects.sum() + rejects[BoxReject.BODY.ordinal]}" +
            (if (rejects.any { it > 0 }) " drop=" + rejects.joinToString("/") else "") +
            (bestRejectedVehicle?.let { " reject=$rejection:${it.summary()}" } ?: "") +
            (bestKept?.let { " kept=${it.summary()}" } ?: "") + snapshot
        bestRejectedVehicle = null
        rejection = null
        bestKept = null
        frames = 0
        far = 0
        outputs = 0
        candidates = 0
        vehiclePeak = 0f
        passed = 0
        raw = 0
        rejects.fill(0)
        return result
    }
}
