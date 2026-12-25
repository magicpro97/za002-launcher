package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.AdasAlertKind
import com.magicpro97.za002launcher.domain.adas.LIVE_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.LIVE_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.ObjectClass.CAR
import com.magicpro97.za002launcher.domain.adas.ObjectClass.MOTORCYCLE
import com.magicpro97.za002launcher.domain.adas.ObjectClass.PEDESTRIAN
import com.magicpro97.za002launcher.domain.adas.ObjectClass.TRUCK
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.calibrated
import com.magicpro97.za002launcher.domain.adas.distanceMeters
import com.magicpro97.za002launcher.domain.adas.iou
import com.magicpro97.za002launcher.domain.adas.selectEmergencyAlert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OneBoxPerVehicleTest {
    private fun hit(type: ObjectClass, x: Int, y: Int, w: Int, h: Int, conf: Int = 60) = Warning(
        type, conf / 100f, x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(),
        distanceMeters(h.toFloat(), type.realHeightM, 320f), WarnLevel.NONE,
    ).calibrated(SurroundSide.FRONT)

    private fun tracker() = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)

    private fun live(vararg hits: Warning): List<Track> {
        val tracker = tracker()
        return (0..3).map { tracker.update(hits.toList(), it * 350L, 320f).tracks }.last()
    }

    private fun overlaps(a: Warning, b: Warning): Boolean {
        val ix = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0f)
        val iy = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0f)
        val smaller = minOf((a.right - a.left) * (a.bottom - a.top), (b.right - b.left) * (b.bottom - b.top))
        return iou(a, b) >= .45f || ix * iy >= .8f * smaller
    }

    @Test fun replayedCarLogShowsOneBoxPerVehicle() {
        val rows = checkNotNull(javaClass.getResource("/automotive/front-live-pairs.csv")).readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
                line.split(",").drop(1).chunked(6).map { f ->
                    val (conf, x, y, w, h) = f.drop(1).map(String::toInt)
                    hit(ObjectClass.valueOf(f[0]), x, y, w, h, conf)
                }
            }
        val vehicles = setOf(CAR, TRUCK)
        val duplicates = rows.filter { (a, b) -> overlaps(a, b) && a.objectClass in vehicles && b.objectClass in vehicles }
        val separate = rows - duplicates.toSet()
        val doubled = duplicates.count { (a, b) -> live(a, b).size > 1 }
        println("one-box replay pairs=${rows.size} duplicateVehicles=${duplicates.size} stillDoubled=$doubled " +
            "separate=${separate.size} wronglyMerged=${separate.count { (a, b) -> live(a, b).size < 2 }}")
        assertEquals(66, duplicates.size)
        assertEquals(0, doubled)
        assertTrue(separate.all { (a, b) -> live(a, b).size == 2 })
        for ((a, b) in duplicates) {
            val shown = live(a, b).single().warning
            assertTrue(shown.distanceM <= minOf(a.distanceM, b.distanceM) + .001f)
            assertTrue(shown.level >= maxOf(a.level, b.level))
        }
    }

    @Test fun classFlipKeepsOneBoxAndASteadyLabel() {
        val tracker = tracker()
        val shown = (0..11).map { i ->
            // Steady car, then the model alternates between the two four-wheel classes.
            val type = if (i >= 4 && i % 2 == 0) TRUCK else CAR
            tracker.update(listOf(hit(type, 151, 56, 11, 8)), i * 350L, 320f)
        }.drop(LIVE_MIN_HITS)
        assertTrue(shown.all { it.tracks.size == 1 && it.ghosts.isEmpty() })
        assertEquals(setOf(CAR), shown.map { it.tracks.single().warning.objectClass }.toSet())
        assertEquals(1, shown.map { it.tracks.single().id }.toSet().size)
    }

    @Test fun neighboursAndPartlyHiddenCarsStaySeparate() {
        assertEquals(2, live(hit(CAR, 100, 50, 40, 30), hit(CAR, 132, 50, 40, 30)).size)
        assertEquals(2, live(hit(CAR, 120, 50, 60, 40), hit(CAR, 165, 45, 25, 14)).size)
        assertEquals(2, live(hit(TRUCK, 100, 30, 50, 60), hit(CAR, 140, 55, 30, 25)).size)
    }

    @Test fun peopleAndMotorcyclesNeverMergeIntoACar() {
        for (type in listOf(MOTORCYCLE, PEDESTRIAN)) {
            assertEquals(setOf(CAR, type), live(hit(CAR, 120, 40, 70, 50), hit(type, 130, 50, 14, 34))
                .map { it.warning.objectClass }.toSet())
        }
    }

    @Test fun mergedBoxKeepsTheCollisionAlertOfItsParts() {
        // The large box holds still while the box inside it closes fast.
        val tracker = tracker()
        var tracks = emptyList<Track>()
        for (i in 0..5) {
            val near = hit(CAR, 130, 50, 40, 20 + i * 5).copy(distanceM = 12f - i * 2f)
            tracks = tracker.update(listOf(hit(TRUCK, 125, 20, 60, 80), near), i * 350L, 320f).tracks
        }
        val shown = tracks.single().warning
        assertEquals(WarnLevel.RED, shown.level)
        assertTrue(checkNotNull(shown.ttcS) < 1f)
        val alert = selectEmergencyAlert(Frame(null, tracks, emptyList(), null, 0L))
        assertEquals(AdasAlertKind.COLLISION, alert?.kind)
    }
}
