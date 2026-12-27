package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.LIVE_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.LIVE_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.calibrated
import com.magicpro97.za002launcher.domain.adas.distanceMeters
import com.magicpro97.za002launcher.domain.adas.fitNearTruck
import com.magicpro97.za002launcher.domain.adas.metresText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShownRangeTest {
    private fun box(c: ObjectClass, l: Float, t: Float, r: Float, b: Float, side: SurroundSide = SurroundSide.FRONT) =
        Warning(c, 0.7f, l, t, r, b, distanceMeters(b - t, c.realHeightM, 320f), WarnLevel.NONE).calibrated(side)

    /** A box of [c] whose height gives [raw], as wide as it is for a whole car. */
    private fun raw(c: ObjectClass, raw: Float): Warning {
        val h = 134.4f * c.realHeightM / raw
        return box(c, 160f - 0.7f * h, 100f - h, 160f + 0.7f * h, 100f)
    }

    @Test fun wholeCarsKeepTheTapedPoints() {
        assertEquals(2f, raw(ObjectClass.CAR, 4f).frontMetres().first, 0.2f)
        assertEquals(3.5f, raw(ObjectClass.CAR, 8f).frontMetres().first, 0.5f)
        assertEquals(5.5f, raw(ObjectClass.CAR, 17f).frontMetres().first, 0.5f)
    }

    @Test fun shownMetresGrowWithTheBoxMetresAndNeverReachZero() {
        for (c in ObjectClass.entries) {
            val shown = (10..600).map { raw(c, it / 10f).frontMetres().first }
            assertTrue("$c", shown.zipWithNext().all { (a, b) -> b >= a } && shown.first() >= 1f)
        }
    }

    // Boxes of real vehicles moved to known distances through the lens model.
    @Test fun aCarCalledTruckAndASliceOfACarReadNear() {
        val truck1 = box(ObjectClass.TRUCK, 133f, 26f, 195f, 65f)
        assertEquals(11f, truck1.distanceM, 0.5f)
        assertEquals(2.8f, truck1.fitNearTruck().frontMetres().first, 0.4f) // VF3 at 2.5 m, was 11
        val truck2 = box(ObjectClass.TRUCK, 144f, 42f, 183f, 66f)
        assertEquals(4f, truck2.fitNearTruck().frontMetres().first, 0.7f) // VF3 at 4 m, was 18
        assertEquals(3f, box(ObjectClass.CAR, 129f, 24f, 179f, 41f).frontMetres().first, 0.3f) // slice at 2 m, was 4.3
    }

    @Test fun aRealTruckFarAwayStaysFar() {
        // 2.5 m wide, 3.2 m tall: 91 px a radian. Its box ends at the horizon, as a far truck's does.
        for (metres in listOf(10f, 20f, 40f)) {
            val w = 2.5f * 91f / metres
            val h = 3.2f * 90f / metres
            val truck = box(ObjectClass.TRUCK, 160f - w / 2, 63f - h, 160f + w / 2, 63f)
            assertTrue("$metres -> ${truck.distanceM}", truck.distanceM > metres)
            assertEquals("the warning scale keeps box metres", truck.distanceM, truck.rawDistanceM, 0f)
            assertTrue(truck.level < WarnLevel.RED)
            assertEquals("a far truck keeps its box scale on screen", truck.distanceM, truck.frontMetres().first, 0f)
        }
    }

    @Test fun aNearTruckWarnsRedAndHeldUnderTwoStaysRed() {
        val near = box(ObjectClass.TRUCK, 133f, 26f, 195f, 65f).fitNearTruck()
        assertEquals(WarnLevel.RED, near.level)
        assertTrue(near.frontMetres().first < 4f)

        tracker.reset(); hold.reset()
        look(0, 10f, box(ObjectClass.TRUCK, 120f, 30f, 200f, 80f))
        look(500, 10f, box(ObjectClass.TRUCK, 112f, 25f, 208f, 82f))
        val t = 1_000L
        assertEquals("<2m", look(t, 5f, box(ObjectClass.TRUCK, 105f, 20f, 215f, 84f)).text())
        val held = look(t + 800, 0f)
        assertEquals("<2m", held.text())
        assertEquals(WarnLevel.RED, held.minBy { it.first.warning.distanceM }.first.warning.level)
    }

    @Test fun aPersonOneMetreAheadIsUnderTwo() {
        val person = box(ObjectClass.PEDESTRIAN, 138f, 22f, 183f, 105f)
        assertEquals("<2m", metresText(person.frontMetres().first))
        assertEquals("the warning scale is unchanged", person.rawDistanceM, person.distanceM, 0f)
    }

    @Test fun sideMetresMatchTheWheelsOfRealCars() {
        val side = SurroundSide.LEFT
        assertEquals(2.5f, box(ObjectClass.CAR, 89f, 5f, 199f, 59f, side).sideMetres(), 0.5f) // SUV, 17-08-05
        assertEquals(4.1f, box(ObjectClass.CAR, 128f, 8f, 211f, 43f, side).sideMetres(), 0.8f) // white car, 13-44-34
        assertEquals(3f, box(ObjectClass.CAR, 151f, 4f, 244f, 41f, side).sideMetres(), 0.7f) // red car, 11-06-48
        assertTrue(box(ObjectClass.CAR, 121f, 15f, 166f, 38f, side).sideMetres() > 5f) // parked across the road
        // A truck beside the car: its roof is cut off, the wheels are not.
        assertTrue(box(ObjectClass.TRUCK, 82f, 0f, 230f, 43f, side).sideMetres() < 5f)
    }

    private val tracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
    private val hold = FrontNearHold()
    private fun look(atMs: Long, speed: Float?, vararg hits: Warning) =
        hold.update(tracker.update(hits.toList(), atMs, 320f).tracks, atMs, 320f, speed)
    private fun List<Pair<com.magicpro97.za002launcher.domain.adas.Track, RangeBy>>.text() =
        minByOrNull { it.first.warning.distanceM }?.let { metresText(it.first.warning.distanceM) }

    private fun approach(): Long {
        look(0, 10f, box(ObjectClass.CAR, 142f, 45f, 181f, 77f))
        look(500, 10f, box(ObjectClass.CAR, 138f, 40f, 195f, 79f))
        assertEquals("2m", look(1_000, 5f, box(ObjectClass.CAR, 124f, 33f, 214f, 82f)).text())
        return 1_000
    }

    @Test fun aCarLostWhileComingNearReadsUnderTwoUntilTimeIsUp() {
        val t = approach()
        for (dt in 800L..9_600L step 400L) assertEquals("<2m", look(t + dt, 0f).text())
        assertEquals(null, look(t + 10_400, 0f).text())
    }

    @Test fun aSliceOfTheNearCarDoesNotReplaceIt() {
        val t = approach()
        for (dt in 800L..4_000L step 400L) {
            assertEquals("<2m", look(t + dt, 0f, box(ObjectClass.CAR, 140f, 40f, 180f, 53f)).text())
        }
    }

    @Test fun theNearCarIsLetGoWhenItLeavesOrTheOwnCarDrivesOff() {
        var t = approach()
        look(t + 800, 0f)
        for (i in 1..3) look(t + 800 + i * 400, 0f, box(ObjectClass.CAR, 146f, 46f, 180f, 72f))
        assertEquals("3m", look(t + 2_400, 0f, box(ObjectClass.CAR, 146f, 46f, 180f, 72f)).text())

        tracker.reset(); hold.reset()
        t = approach()
        assertEquals("<2m", look(t + 1_600, 0f).text())
        assertEquals(null, look(t + 2_000, 6f).text())
    }

    @Test fun aStandingCarSeenOnceIsNotHeld() {
        repeat(4) { look(it * 500L, 0f, box(ObjectClass.CAR, 138f, 40f, 195f, 79f)) }
        assertEquals(null, look(4_000, 0f).text())
    }
}
