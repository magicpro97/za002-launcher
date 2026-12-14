package com.magicpro97.za002launcher.detect

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer

@RunWith(AndroidJUnit4::class)
class TurnCameraGeometryTest {
    @Test
    fun liveLayoutRestoresUprightSidesAndRejectsStaleFrames() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = checkNotNull(target.getExternalFilesDir(null))
        val evidence = InstrumentationRegistry.getArguments().getString("dvrLuma")
        val tile = if (evidence == null) 16 else 360
        val width = tile * 2
        val dvr = if (evidence == null) ByteArray(width * width) { (it * 37 + it / width).toByte() }
        else File(dir, evidence).readBytes().also { assertEquals(width * width, it.size) }
        val live = ByteArray(dvr.size)
        // Construct a model of the measured live layout, independently of the production crop code.
        val order = listOf(1, 3, 0, 2)
        val raw = listOf(90, 270, 180, 0)
        for (q in order.indices) for (y in 0 until tile) for (x in 0 until tile) {
            val (rx, ry) = when (raw[q]) {
                90 -> tile - 1 - y to x
                180 -> tile - 1 - x to tile - 1 - y
                270 -> y to tile - 1 - x
                else -> x to y
            }
            live[index(order[q], rx, ry, tile)] = dvr[index(q, x, y, tile)]
        }

        val config = QuadCameraConfig()
        val sheet = Bitmap.createBitmap(tile * 2, (tile + 28) * 3, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(Color.BLACK) }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 20f }
        val uv = ByteBuffer.wrap(ByteArray(tile * tile) { 128.toByte() })
        for ((column, overlay) in listOf(SideCamOverlay.LEFT, SideCamOverlay.RIGHT).withIndex()) {
            val side = checkNotNull(overlay.toSurroundSideOrNull())
            val angle = if (column == 0) CameraViewAngle.LEFT else CameraViewAngle.RIGHT
            val manual = config.copy(viewAngle = angle)
            assertEquals(config.roiFor(side), manual.viewRoi())
            assertEquals(config.rotationFor(side), manual.viewRotationDeg())
            val images = listOf(dvr to false, dvr to true, live to false).map { (source, useDvr) ->
                IntArray(tile * tile).also { pixels ->
                    renderTurnCameraYuv(turnCameraCrop(config, side, useDvr), ByteBuffer.wrap(source), uv, uv,
                        width, 1, tile, 1, width, width, tile, tile, pixels)
                }
            }
            val upright = IntArray(tile * tile) { i ->
                val value = dvr[index(column + 2, i % tile, i / tile, tile)].toInt() and 0xff
                Color.rgb(value, value, value)
            }
            assertArrayEquals(upright, images[1])
            assertArrayEquals(upright, images[2])
            val wrongQuadrant = if (column == 0) 0 else 2
            val wrong = IntArray(tile * tile) { i ->
                val x = i % tile
                val y = i / tile
                val value = dvr[if (column == 0) index(wrongQuadrant, tile - 1 - x, tile - 1 - y, tile)
                    else index(wrongQuadrant, x, y, tile)].toInt() and 0xff
                Color.rgb(value, value, value)
            }
            assertArrayEquals(wrong, images[0])
            val transform = quadrantCenterCropTransform(tile.toFloat(), tile.toFloat(), width.toFloat(),
                width.toFloat(), manual.viewRoi(), manual.viewRotationDeg()).applyTo(Matrix())
            val q = order[column + 2]
            // The raw pixel center corresponding to upright upper-left must map to upper-left.
            val topLeft = floatArrayOf(((q % 2) * tile + (if (column == 0) tile - .5f else .5f)) / 2,
                ((q / 2) * tile + (if (column == 0) tile - .5f else .5f)) / 2)
            transform.mapPoints(topLeft)
            assertArrayEquals(floatArrayOf(.5f, .5f), topLeft, .001f)
            images.forEachIndexed { row, pixels ->
                val bitmap = Bitmap.createBitmap(pixels, tile, tile, Bitmap.Config.ARGB_8888)
                val frame = SideCamPreviewFrame(side, bitmap, row.toLong(), dvrLayout = row == 1)
                val oldLayout = CameraPreviewBridge.turnCameraDvrLayout
                try {
                    CameraPreviewBridge.turnCameraDvrLayout = !frame.dvrLayout
                    assertNull(frame.bitmapFor(overlay))
                    CameraPreviewBridge.turnCameraDvrLayout = frame.dvrLayout
                    assertSame(bitmap, frame.bitmapFor(overlay))
                    assertNull(frame.copy(calibration = TurnCameraTrial(overlay, frame.dvrLayout)).bitmapFor(overlay))
                    assertNull(frame.bitmapFor(if (column == 0) SideCamOverlay.RIGHT else SideCamOverlay.LEFT))
                } finally {
                    CameraPreviewBridge.turnCameraDvrLayout = oldLayout
                }
                val x = (column * tile).toFloat()
                val y = (row * (tile + 28)).toFloat()
                val source = listOf("Before: DVR / current", "After: DVR / DVR", "Modeled live / current")[row]
                canvas.drawText("$overlay: $source", x + 5, y + 21, label)
                canvas.drawBitmap(bitmap, x, y + 28, null)
                bitmap.recycle()
                assertNull(frame.bitmapFor(overlay))
            }
        }
        if (evidence != null) File(dir, "turncam-calibration-emulator.png").outputStream().use {
            check(sheet.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        sheet.recycle()
    }

    @Test
    fun confirmedLayoutPersistsAndCanBeRevertedWithoutChangingOtherSettings() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = DefaultCarPrefsRepository(context)
        val before = repo.preferences.first()
        try {
            repo.confirmTurnCameraLayout(!before.turnCameraDvrLayout) { false }
            assertEquals(before, repo.preferences.first())
            for (dvr in listOf(true, false)) {
                repo.confirmTurnCameraLayout(dvr) { true }
                assertEquals(before.copy(turnCameraDvrLayout = dvr), DefaultCarPrefsRepository(context).preferences.first())
            }
        } finally {
            repo.confirmTurnCameraLayout(before.turnCameraDvrLayout) { true }
        }
    }

    private fun index(q: Int, x: Int, y: Int, tile: Int): Int =
        ((q / 2) * tile + y) * (2 * tile) + (q % 2) * tile + x
}
