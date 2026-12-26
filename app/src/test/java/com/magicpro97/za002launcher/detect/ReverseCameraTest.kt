package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.warnLevel
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import com.magicpro97.za002launcher.domain.ReverseCanLogBudget
import com.magicpro97.za002launcher.data.camera.readRearCameraTrim
import com.magicpro97.za002launcher.data.camera.putRearCameraTrim
import com.magicpro97.za002launcher.detect.gl.CameraGlMath
import com.magicpro97.za002launcher.detect.gl.GlLayoutMode
import com.magicpro97.za002launcher.detect.gl.GlRenderSpec
import com.magicpro97.za002launcher.detect.gl.rearFit
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.RearCameraTrim
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs

class ReverseCameraTest {
    @get:Rule val temp = TemporaryFolder()
    private val dst = RegionRect(533f, 0f, 1600f, 720f)

    @Test fun rearTileZoomKeepsBumperAndFollowsTargetSize() {
        val spec = GlRenderSpec(
            GlLayoutMode.FULL360_SPLIT, CameraFeedMode.QUAD_2X2, CameraMap.DEFAULT,
            CameraViewAngle.REAR, primaryRectPx = dst,
        )
        val zoom = spec.copy(reverseZoom = true)
        for ((w, h) in listOf(1280f to 720f, 640f to 480f)) {
            val full = spec.rearFit(w, h)!!
            val fit = zoom.rearFit(w, h)!!
            assertEquals(full.scale * 1.3f, fit.scale, 0.001f)
            assertEquals("the bumper edge is the bottom of the screen", dst.bottom, fit.imageRect.bottom, 0.001f)
            assertEquals("D shows the same picture, only not mirrored", fit, spec.copy(rearFill = true).rearFit(w, h))
            assertTrue(fit.imageRect.top < full.imageRect.top)
            assertEquals(dst.centerX, fit.imageRect.centerX, 0.001f)
        }
        assertNull(zoom.copy(primaryAngle = CameraViewAngle.FRONT).rearFit(1280f, 720f))
        val moved = zoom.copy(primaryRectPx = RegionRect(0f, 0f, 400f, 300f))
        assertEquals(200f, moved.rearFit(1280f, 720f)!!.imageRect.centerX, 0.001f)
    }

    @Test fun filledRearPictureLeavesNoDarkBandAndNeverLosesTheBumper() {
        val spec = GlRenderSpec(
            GlLayoutMode.FULL360_SPLIT, CameraFeedMode.QUAD_2X2, CameraMap.from(listOf(0, 1, 2, 3), listOf(0, 0, 270, 90)),
            CameraViewAngle.REAR, primaryRectPx = dst, rearFill = true,
        )
        val image = spec.rearFit(1280f, 720f)!!.imageRect
        assertTrue(image.left <= dst.left && image.right >= dst.right && image.top <= dst.top)
        assertEquals(dst.bottom, image.bottom, 0.001f)
        for (panY in listOf(-0.2f, 0.2f)) {
            val trimmed = spec.copy(rearTrim = RearCameraTrim.of(0f, panY, 0f)).rearFit(1280f, 720f)!!
            assertTrue(trimmed.renderedRearRect.bottom <= dst.bottom + 0.001f)
        }
    }

    @Test fun busyCameraIsAskedForTwiceASecondWhileReversing() {
        assertEquals(500L, cameraRetryDelayMs(busy = true, reversing = true, backoffMs = 6_000L))
        assertEquals(6_000L, cameraRetryDelayMs(busy = true, reversing = false, backoffMs = 6_000L))
        assertEquals("a broken camera keeps its backoff", 6_000L, cameraRetryDelayMs(busy = false, reversing = true, backoffMs = 6_000L))
    }

    @Test fun missingAndVerifiedSteeringChooseDifferentGuides() {
        val fixed = ReverseGuidelineMath.guides(dst, null)
        assertEquals(ReverseGuidelineMath.staticBumper(dst), fixed[2].points)
        assertEquals(ReverseGuidelineMath.ackermann(dst, 0), fixed.take(2).map { it.points })
        val yellow = 0xFFFFC24D.toInt()
        val green = 0xFF69F0AE.toInt()
        for (angle in listOf(null, -250, 0, 250)) {
            val paths = ReverseGuidelineMath.guides(dst, angle)
            val rails = ReverseGuidelineMath.ackermann(dst, angle ?: 0)
            assertEquals(rails, paths.take(2).map { it.points })
            assertTrue(paths.take(2).all { it.color == if (angle == null) yellow else green })
            val bars = paths.takeLast(3)
            assertEquals(listOf(0xFFFF5252.toInt(), yellow, green), bars.map { it.color })
            for ((index, step) in listOf(8, 16, 24).withIndex()) {
                assertEquals(listOf(rails[0][step], rails[1][step]), bars[index].points)
            }
        }
    }

    @Test fun reverseAnalysisRequiresOpenRearQuad() {
        fun enabled(r: Boolean, open: Boolean, angle: CameraViewAngle, mode: CameraFeedMode = CameraFeedMode.QUAD_2X2) =
            reverseAnalysisEnabled(r, open, angle, mode)
        assertTrue(enabled(true, true, CameraViewAngle.REAR))
        assertFalse(enabled(false, true, CameraViewAngle.REAR))
        assertFalse(enabled(true, false, CameraViewAngle.REAR))
        assertFalse(enabled(true, true, CameraViewAngle.FRONT))
        assertFalse(enabled(true, true, CameraViewAngle.REAR, CameraFeedMode.SINGLE_FULL))
        assertTrue("closed by the driver", reverseAnalysisEnabled(true, false, CameraViewAngle.REAR, CameraFeedMode.QUAD_2X2, rearWatch = true))
        assertFalse(reverseAnalysisEnabled(false, false, CameraViewAngle.REAR, CameraFeedMode.QUAD_2X2, rearWatch = true))
        assertEquals(400L, REVERSE_INTERVAL_MS)
    }

    @Test fun rearDangerIncludesOrangeAndRedByDistanceOrTtc() {
        fun risk(m: Float, ttc: Float? = null): SideRiskSummary {
            val box = Warning(ObjectClass.CAR, 0.95f, 12f, 20f, 100f, 160f, m, warnLevel(m, ttc), ttc)
            return evaluateSideRisk(SurroundSide.REAR, listOf(Track(1, box, 0f, 0f, emptyList())), 100L)
        }
        assertFalse(risk(10.01f, 1.51f).isRearDanger())
        assertTrue(risk(10f).isRearDanger())
        assertTrue(risk(22f, 1.5f).isRearDanger())
        assertEquals(WarnLevel.RED, risk(5f).level)
        assertEquals(WarnLevel.RED, risk(22f, 1f).level)
        assertFalse(SideRiskSummary(SurroundSide.REAR).isRearDanger())
    }

    @Test fun landscapeAndPortraitFitKeepTheEntireTile() {
        for ((w, h, rotation) in listOf(Triple(640f, 360f, 0), Triple(360f, 640f, 90), Triple(360f, 640f, 270))) {
            val fit = CameraGlMath.rearFit(dst, w, h, RearCameraTrim.ZERO)
            val rect = fit.renderedRearRect
            assertEquals(minOf(dst.width / w, dst.height / h), fit.scale, 0.0001f)
            assertEquals(w / h, rect.width / rect.height, 0.0001f)
            assertEquals(dst.centerX, rect.centerX, 0.001f)
            assertEquals(dst.centerY, rect.centerY, 0.001f)
            if (rotation != 0) assertEquals(RegionRect(864f, 0f, 1269f, 720f), rect)
            val matrix = CameraGlMath.rearFitPxToQuad(fit, dst.left, dst.top, rotation, false, false, reverse = false)
            val corners = listOf(rect.left to rect.top, rect.left to rect.bottom, rect.right to rect.top, rect.right to rect.bottom)
            val uv = corners.map { (x, y) ->
                val u = matrix[0] * (x - dst.left) + matrix[3] * (y - dst.top) + matrix[6]
                val v = matrix[1] * (x - dst.left) + matrix[4] * (y - dst.top) + matrix[7]
                assertTrue(abs(u - u.toInt()) < 0.001f || abs(u - 1f) < 0.001f)
                assertTrue(abs(v - v.toInt()) < 0.001f || abs(v - 1f) < 0.001f)
                u.coerceIn(0f, 1f).let { if (it < 0.5f) 0 else 1 } to if (v < 0.5f) 0 else 1
            }
            assertEquals(setOf(0 to 0, 0 to 1, 1 to 0, 1 to 1), uv.toSet())
        }
    }

    private fun FloatArray.uv(x: Float, y: Float) =
        floatArrayOf(this[0] * x + this[3] * y + this[6], this[1] * x + this[4] * y + this[7])

    @Test fun reverseSwapsColumnsAndKeepsRowsForEveryRotationSavedFlipAndTrim() {
        val trims = listOf(RearCameraTrim.ZERO, RearCameraTrim.of(0.12f, -0.08f, 15f), RearCameraTrim.of(-0.1f, 0.15f, -9f))
        for (trim in trims) for (rotation in listOf(0, 90, 180, 270)) {
            val radians = Math.toRadians(trim.rollDeg.toDouble())
            val c = kotlin.math.cos(radians).toFloat()
            val s = kotlin.math.sin(radians).toFloat()
            for (flipX in listOf(false, true)) for (flipY in listOf(false, true)) {
                val map = CameraMap.DEFAULT.withSlot(CameraViewAngle.REAR, 3, rotation, flipX, flipY)
                val spec = GlRenderSpec(
                    GlLayoutMode.FULL360_SPLIT, CameraFeedMode.QUAD_2X2, map,
                    CameraViewAngle.REAR, primaryRectPx = dst, rearTrim = trim,
                )
                fun sample(reverse: Boolean, column: Float, row: Float): FloatArray {
                    val fit = checkNotNull(spec.copy(reverseZoom = reverse).rearFit(1280f, 720f))
                    val matrix = CameraGlMath.rearFitPxToQuad(fit, dst.left, dst.top, rotation, flipX, flipY, reverse)
                    // Follow the same image row through trim, zoom and roll.
                    val x = column * fit.imageRect.width
                    val y = row * fit.imageRect.height
                    return matrix.uv(
                        fit.imageRect.centerX - dst.left + c * x - s * y,
                        fit.imageRect.centerY - dst.top + s * x + c * y,
                    )
                }
                for (x in listOf(-0.18f, 0.23f)) for (y in listOf(-0.12f, 0.21f)) {
                    assertArrayEquals(sample(false, -x, y), sample(true, x, y), 0.0001f)
                }
            }
        }
    }

    @Test fun rollAndPanLeaveAllCornersInBounds() {
        val fit = CameraGlMath.rearFit(dst, 360f, 640f, RearCameraTrim.of(0.25f, -0.25f, 15f))
        val b = fit.renderedRearRect
        assertTrue(b.left >= dst.left - 0.001f && b.right <= dst.right + 0.001f)
        assertTrue(b.top >= dst.top - 0.001f && b.bottom <= dst.bottom + 0.001f)
        assertEquals(360f / 640f, fit.imageRect.width / fit.imageRect.height, 0.0001f)
    }

    @Test fun bumperAndCurvesStayInsidePortraitImageAndRespectSign() {
        val image = CameraGlMath.rearFit(dst, 360f, 640f, RearCameraTrim.ZERO).imageRect
        val static = ReverseGuidelineMath.staticBumper(image)
        assertTrue(static.all { it.y > image.top + image.height * 0.8f })
        // Measured on the car: positive rawAngle = steering left. See ReverseGuidelineMath.ackermann.
        val left = ReverseGuidelineMath.ackermann(image, 350)
        val right = ReverseGuidelineMath.ackermann(image, -350)
        val straight = ReverseGuidelineMath.ackermann(image, 0)
        assertTrue(left[0].last().x < straight[0].last().x)
        assertTrue(right[1].last().x > straight[1].last().x)
        assertEquals(image.centerX * 2f, left[0].last().x + right[1].last().x, 0.001f)
        assertTrue((static + left.flatten() + right.flatten()).all { image.containsPoint(it.x, it.y) })
        assertEquals(ReverseGuidelineMath.ackermann(image, 540), ReverseGuidelineMath.ackermann(image, Int.MAX_VALUE))
    }

    @Test fun trimPersistsAndResetDoesNotTouchOtherPrefs() = runBlocking {
        val file = temp.root.resolve("trim.preferences_pb")
        val trim = RearCameraTrim.of(1f, Float.NaN, -20f)
        val unrelated = intPreferencesKey("unrelated")
        val writerJob = SupervisorJob()
        try {
            val writer = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + writerJob)) { file }
            assertEquals(RearCameraTrim.ZERO, writer.data.first().readRearCameraTrim())
            writer.edit {
                it[unrelated] = 7
                it.putRearCameraTrim(trim)
            }
        } finally {
            writerJob.cancelAndJoin()
        }
        val readerJob = SupervisorJob()
        try {
            val reader = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + readerJob)) { file }
            val saved = reader.data.first()
            assertEquals(RearCameraTrim.of(0.25f, 0f, -15f), saved.readRearCameraTrim())
            val reset = saved.toMutablePreferences()
            reset.putRearCameraTrim(RearCameraTrim.ZERO)
            assertEquals(RearCameraTrim.ZERO, reset.readRearCameraTrim())
            assertEquals(7, reset[unrelated])
        } finally {
            readerJob.cancelAndJoin()
        }
    }

    @Test fun canLogReportsTransitionsAndCapsEachReverseSession() {
        val budget = ReverseCanLogBudget()
        val frame = ByteArray(24)
        assertNull(budget.transition("D", frame, frame.size))
        val first = checkNotNull(budget.transition("R", frame, frame.size))
        assertEquals(20, first.substringAfter("raw=").split(" ").size)
        assertNull(budget.transition("R", frame, frame.size))
        repeat(24) { i ->
            frame[6] = (i + 1).toByte()
            assertNotNull(budget.transition("R", frame, frame.size))
        }
        frame[6] = 100
        assertNull(budget.transition("R", frame, frame.size))
        assertNull(budget.transition("P", frame, frame.size))
        assertNotNull(budget.transition("R", frame, frame.size))
    }
}
