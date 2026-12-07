package com.magicpro97.za002launcher.detect

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/** SSD MobileNet V1 300 int8: COCO 90-class head, 300x300 uint8 input, 4.2 MB. */
const val MODEL_ASSET = "ssd-mobilenet-v1-300-int8.tflite"
const val SCORE_THRESHOLD = 0.5f

/**
 * Plain Interpreter over the TF COCO int8 sample. Its graph ends in `TFLite_Detection_PostProcess`,
 * so boxes arrive already decoded, sigmoid-scored and NMS'd (IoU 0.6) in normalized
 * [ymin, xmin, ymax, xmax] — no anchor decoding to re-implement.
 *
 * The MediaPipe EfficientDet-Lite0 export was dropped for the same reason it looks cheap: its heads
 * are raw (no post-process op, no anchor/scale metadata) and the Task API refuses it outright.
 */
class FrameDetector(
    context: Context,
    numThreads: Int = 2,
    private val scoreThreshold: Float = SCORE_THRESHOLD,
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

    /** One frame in, warning rows out. Coordinates are in [frame] pixels. */
    fun detect(frame: Bitmap): List<Warning> {
        fillInput(frame)
        // No output map: TFLite allocates the post-process tensors itself, so their runtime shapes
        // never have to be pre-sized and reading them back cannot desync a reused buffer.
        interpreter.runForMultipleInputsOutputs(arrayOf<Any>(inputBuffer), HashMap<Int, Any>())
        val boxes = floats(0)
        val classIds = floats(1)
        val scores = floats(2)
        val count = floats(3).get(0).roundToInt().coerceIn(0, boxes.capacity() / 4)

        val frameWidth = frame.width.toFloat()
        val frameHeight = frame.height.toFloat()
        val warnings = ArrayList<Warning>(count)
        for (i in 0 until count) {
            val confidence = scores.get(i)
            if (confidence < scoreThreshold) continue
            val objectClass = ObjectClass.COCO_INDEX[classIds.get(i).roundToInt()] ?: continue
            // Raw post-process boxes can poke a few pixels past the normalized square; clip to the frame.
            val ymin = boxes.get(i * 4).coerceIn(0f, 1f)
            val xmin = boxes.get(i * 4 + 1).coerceIn(0f, 1f)
            val ymax = boxes.get(i * 4 + 2).coerceIn(0f, 1f)
            val xmax = boxes.get(i * 4 + 3).coerceIn(0f, 1f)
            // Boxes leave the model normalized to the 300 px input; the pane draws on frame pixels.
            val distance = distanceMeters((ymax - ymin) * frameHeight, objectClass.realHeightM, frameWidth)
            warnings += Warning(
                objectClass, confidence,
                xmin * frameWidth, ymin * frameHeight, xmax * frameWidth, ymax * frameHeight,
                distance, warnLevel(distance),
            )
        }
        return warnings
    }

    private fun fillInput(frame: Bitmap) {
        // ponytail: one scaled copy plus a getPixels pass; the pane feeds a 320x144 mirror, so this is
        // ~1 ms. Revisit only if the pane starts dropping frames.
        val scaled = Bitmap.createScaledBitmap(frame, inputWidth, inputHeight, true)
        val pixels = IntArray(inputWidth * inputHeight)
        scaled.getPixels(pixels, 0, inputWidth, 0, 0, inputWidth, inputHeight)
        if (scaled !== frame) scaled.recycle()
        inputBuffer.rewind()
        for (pixel in pixels) {
            inputBuffer.put(quantize((pixel shr 16) and 0xFF))
            inputBuffer.put(quantize((pixel shr 8) and 0xFF))
            inputBuffer.put(quantize(pixel and 0xFF))
        }
        inputBuffer.rewind()
    }

    /** This tensor's real range is [-1, 1]: a pixel c maps to real 2c/255 - 1, then to a quantized byte. */
    private fun quantize(channel: Int): Byte {
        val real = channel / 255f * 2f - 1f
        return (real / inputScale + inputZeroPoint).roundToInt().coerceIn(0, 255).toByte()
    }

    private fun floats(index: Int): FloatBuffer =
        interpreter.getOutputTensor(index).asReadOnlyBuffer()
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

    /** Direct copy: mmap from a closed AssetFileDescriptor faults inside the TFLite JNI. */
    private fun loadModel(context: Context): ByteBuffer =
        context.assets.open(MODEL_ASSET).use { stream ->
            val bytes = ByteArray(stream.available())
            var read = 0
            while (read < bytes.size) read += stream.read(bytes, read, bytes.size - read)
            ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
                put(bytes)
                rewind()
            }
        }

    override fun close() = interpreter.close()
}
