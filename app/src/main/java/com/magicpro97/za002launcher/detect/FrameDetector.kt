package com.magicpro97.za002launcher.detect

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

/** SSD300's smallest default box is 0.07 of the input: ~21 px (Liu et al., ECCV 2016, §3.4). */
const val MIN_OBJECT_PX = 21f

/** Confidences: near boxes are big and cheap to be sure of; far ones lose pixels, so ask less. */
const val NEAR_THRESHOLD = 0.5f
const val FAR_THRESHOLD = 0.30f

/** Two detections of the same object from two tiles: keep the more confident one. */
const val ROI_NMS_IOU = 0.5f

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

/** Fractions of the frame each tile covers. The near one keeps both kerbs in shot. */
private const val NEAR_X0 = 0.1875f
private const val NEAR_X1 = 0.8125f
private const val NEAR_Y0 = 0.4167f
private const val NEAR_Y1 = 1f

/**
 * The far tile: one square crop of [cropW] native px, centred on the lane and on the horizon band
 * (y 250..550 of 720), scaled into the 300 input. The width comes from the legal safe distance for
 * the current speed (see [farCropWidth]), so a slow car inspects 35 m and a fast one 70 m — the tile
 * zooms in instead of throwing pixels away, and the 21 px floor holds at every band.
 */
fun farRoi(frameW: Int, frameH: Int, cropW: Int): Roi {
    // cropW is calibrated for the 1600-px panel; scale proportionally for downscaled captures (e.g. 320x144).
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

/** The near tile: 0..25 m and both kerbs, confidence floor 0.5. */
fun nearRoi(frameW: Int, frameH: Int): Roi = roi(frameW, frameH, NEAR_X0, NEAR_X1, NEAR_Y0, NEAR_Y1, NEAR_THRESHOLD)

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
class FrameDetector(
    context: Context,
    // Measured on emulator-5554 (320x144): 4 threads beats 2 on the near tile (44 vs 50 ms) and
    // near+far (86 vs 94 ms); under FAR_STEP=2 the weighted frame is ~65 vs 72 ms. DetectLatencyTest
    // holds the whole table. 4 threads matches the 4 big A55 cores.
    numThreads: Int = 4,
) : AutoCloseable {

    private val interpreter = Interpreter(
        loadModel(context),
        Interpreter.Options().apply { setNumThreads(numThreads) },
    )

    private val inputTensor = interpreter.getInputTensor(0)
    private val inputHeight = inputTensor.shape()[1]
    private val inputWidth = inputTensor.shape()[2]
    private val inputScale = inputTensor.quantizationParams().scale
    private val inputZeroPoint = inputTensor.quantizationParams().zeroPoint
    private val inputBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(inputWidth * inputHeight * 3).order(ByteOrder.nativeOrder())

    /** The letterbox canvas is reused frame to frame: no 300x300 bitmap per tile per frame. */
    private val square = Bitmap.createBitmap(inputWidth, inputHeight, Bitmap.Config.ARGB_8888)
    private val squareCanvas = Canvas(square).apply { drawColor(Color.BLACK) }
    private val pixels = IntArray(inputWidth * inputHeight)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Tiles the last [detect] call actually ran: 1 near-only, 2 near+far. */
    var lastTiles = 0
        private set

    /** SSD300's post-process caps at this many detections; read it off the model, else the TF default. */
    private val maxDetections: Int = runCatching {
        interpreter.getOutputTensor(0).shape().let { if (it.size >= 2) it[1] else 10 }
    }.getOrDefault(10)

    // Pinned post-process outputs: TFLite overwrites these arrays each run instead of reallocating.
    // ponytail: static shapes (SSD300, max_detections=10). A dynamic-shape model would throw here —
    // that is the one case to fall back to the empty-map runForMultipleInputsOutputs.
    private val boxesOut = Array(1) { Array(maxDetections) { FloatArray(4) } }
    private val classesOut = Array(1) { FloatArray(maxDetections) }
    private val scoresOut = Array(1) { FloatArray(maxDetections) }
    private val countOut = FloatArray(1)
    private val outputs: Map<Int, Any> =
        mapOf(0 to boxesOut, 1 to classesOut, 2 to scoresOut, 3 to countOut)

    /** One frame in, warning rows out. Coordinates are in [frame] pixels. */
    fun detect(frame: Bitmap, crop: FarCrop? = null, includeFar: Boolean = true): List<Warning> {
        val tiles = ArrayList<Roi>(2)
        if (includeFar && crop != null) tiles += farRoi(frame.width, frame.height, crop.widthPx)
        tiles += nearRoi(frame.width, frame.height)
        lastTiles = tiles.size
        val rows = ArrayList<Warning>(8)
        for (roi in tiles) rows += detectTile(frame, roi)
        return nms(rows)
    }

    /** Run one tile: crop, letterbox, infer, map every box back into frame pixels. */
    private fun detectTile(frame: Bitmap, roi: Roi): List<Warning> {
        val s = roi.scale(inputWidth)
        // One draw scales the crop straight into the square: no per-tile Bitmap allocation.
        val dstW = (roi.w * s).roundToInt().coerceAtLeast(1)
        val dstH = (roi.h * s).roundToInt().coerceAtLeast(1)
        val dx = (inputWidth - dstW) / 2f
        val dy = (inputHeight - dstH) / 2f
        squareCanvas.drawColor(Color.BLACK)
        squareCanvas.drawBitmap(
            frame,
            android.graphics.Rect(roi.x, roi.y, roi.x + roi.w, roi.y + roi.h),
            RectF(dx, dy, dx + dstW, dy + dstH),
            paint,
        )
        square.getPixels(pixels, 0, inputWidth, 0, 0, inputWidth, inputHeight)
        inputBuffer.rewind()
        for (pixel in pixels) {
            inputBuffer.put(quantize((pixel shr 16) and 0xFF))
            inputBuffer.put(quantize((pixel shr 8) and 0xFF))
            inputBuffer.put(quantize(pixel and 0xFF))
        }
        inputBuffer.rewind()

        // Pinned outputs: TFLite overwrites these arrays, it does not reallocate them per run.
        interpreter.runForMultipleInputsOutputs(arrayOf<Any>(inputBuffer), outputs)
        val count = countOut[0].roundToInt().coerceIn(0, maxDetections)

        val out = ArrayList<Warning>(count)
        for (i in 0 until count) {
            val confidence = scoresOut[0][i]
            if (confidence < roi.threshold) continue
            val objectClass = ObjectClass.COCO_INDEX[classesOut[0][i].roundToInt()] ?: continue
            val raw = boxesOut[0][i]
            val box = floatArrayOf(
                raw[0].coerceIn(0f, 1f),
                raw[1].coerceIn(0f, 1f),
                raw[2].coerceIn(0f, 1f),
                raw[3].coerceIn(0f, 1f),
            )
            val rect = roi.toFrame(box, inputWidth, frame.width, frame.height)
            // The distance wants the box height in FRAME pixels at the full 1600-px width.
            val realHeight = roi.realHeightPx((box[2] - box[0]) * inputHeight, inputWidth)
            val distance = distanceMeters(realHeight, objectClass.realHeightM, frame.width.toFloat())
            out += Warning(
                objectClass, confidence,
                rect.left, rect.top, rect.right, rect.bottom,
                distance, warnLevel(distance),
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

    /** This tensor's real range is [-1, 1]: a pixel c maps to real 2c/255 - 1, then to a quantized byte. */
    private fun quantize(channel: Int): Byte {
        val real = channel / 255f * 2f - 1f
        return (real / inputScale + inputZeroPoint).roundToInt().coerceIn(0, 255).toByte()
    }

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
