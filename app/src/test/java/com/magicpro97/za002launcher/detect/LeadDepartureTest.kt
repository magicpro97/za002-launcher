package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.LaneDrivingSnapshot
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.distanceMeters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up boxes: they pin the rules. They are not evidence that a real departure is seen. */
class LeadDepartureTest {
    private val lines = ArrayList<String>()
    private val lead = LeadDeparture { lines += it }
    private var now = 0L
    private var reminders = 0

    private fun box(height: Float, centre: Float = 160f, kind: ObjectClass = ObjectClass.CAR, bottom: Float = 60f + height): Warning {
        val d = distanceMeters(height, kind.realHeightM, 320f)
        return Warning(kind, 0.6f, centre - height * .7f, bottom - height, centre + height * .7f, bottom, d, WarnLevel.NONE)
    }

    private fun step(vararg boxes: Warning, gear: String? = "D", speed: Int = 0, reversing: Boolean = false, usbAgeMs: Long = 0) {
        now += 700
        lead.refresh(now, LaneDrivingSnapshot(gear, speed, false, false, false, now - usbAgeMs), reversing)
        if (lead.look(now, boxes.toList(), 320f)) reminders++
    }

    private fun stand(looks: Int = 7, gear: String = "D") = repeat(looks) { step(box(40f + it % 2), gear = gear) }

    private fun driveOff(vararg more: Warning, gear: String = "D") {
        for (h in listOf(33f, 27f, 22f, 18f, 15f, 13f)) step(box(h), *more, gear = gear)
    }

    @Test fun aLeadThatDrivesOffRemindsOnceTwoSecondsLater() {
        stand()
        step(box(33f)); step(box(27f)); step(box(22f))
        assertEquals("not before two seconds of leaving", 0, reminders)
        step(box(18f)); step(box(15f)); step(box(13f))
        stand()
        driveOff()
        assertEquals(1, reminders)
        assertTrue(lines.toString(), lines.first().startsWith("lead reminded waitMs=2"))
        // The next stop starts afresh.
        step(speed = 12)
        stand()
        driveOff()
        assertEquals(2, reminders)
    }

    @Test fun neutralAtALightCountsButReverseParkAndUnknownGearDoNot() {
        stand(gear = "N")
        driveOff(gear = "N")
        assertEquals(1, reminders)
        for ((gear, reversing) in listOf("P" to false, "R" to false, null to false, "D" to true)) {
            lead.reset()
            repeat(7) { step(box(40f), gear = gear, reversing = reversing) }
            for (h in listOf(33f, 27f, 22f, 18f, 15f)) step(box(h), gear = gear, reversing = reversing)
        }
        assertEquals(1, reminders)
    }

    @Test fun rollingOffCancels() {
        stand()
        step(box(33f)); step(box(27f)); step(box(22f), speed = 1)
        step(box(18f)); step(box(15f)); step(box(13f)); step(box(12f))
        assertEquals(0, reminders)
        assertTrue(lines.toString(), lines.single().startsWith("lead cancel why=moved leaving=2"))
    }

    @Test fun aLostOrBlinkingBoxIsNotADeparture() {
        stand()
        repeat(12) { step() }
        assertEquals(0, reminders)
        assertTrue(lines.single().startsWith("lead cancel why=lost"))
        lead.reset()
        repeat(20) { if (it % 3 == 0) step() else step(box(40f)) }
        assertEquals(0, reminders)
        // A small fragment of a car that is still there, now and then.
        repeat(20) { step(box(if (it % 3 == 0) 24f else 40f)) }
        assertEquals(0, reminders)
    }

    @Test fun aVehicleLeavingToTheSideOrCrossingIsNotADeparture() {
        stand()
        for (i in 1..6) step(box(40f - 2 * i, centre = 160f + 14 * i))
        assertEquals(0, reminders)
        assertTrue(lines.toString(), lines.any { "why=aside" in it })
        lead.reset()
        for (x in 60..260 step 20) step(box(35f, centre = x.toFloat()))
        assertEquals(0, reminders)
    }

    @Test fun someoneOrAnotherVehicleInFrontHoldsItBackAndItComesLateOrNotAtAll() {
        for (kind in listOf(ObjectClass.PEDESTRIAN, ObjectClass.MOTORCYCLE)) {
            lead.reset()
            stand()
            driveOff(box(45f, centre = 150f, kind = kind, bottom = 120f))
            assertEquals("$kind", 0, reminders)
        }
        assertTrue(lines.any { "lead hold why=blocked by=PEDESTRIAN" in it })
    }

    @Test fun aLeadThatCreepsUpOneMetreOrWasNeverStillDoesNotRemind() {
        stand()
        repeat(12) { step(box(33f)) }
        assertEquals(0, reminders)
        lead.reset()
        driveOff() // Never stood behind it.
        assertEquals(0, reminders)
        lead.reset()
        repeat(8) { step(box(9f)) } // About ten real metres away: not the car in front at a light.
        for (h in listOf(7f, 6f, 5f, 5f)) step(box(h))
        assertEquals(0, reminders)
    }

    @Test fun staleSpeedCancels() {
        stand()
        repeat(6) { step(box(33f - 3 * it), usbAgeMs = 2_000) }
        assertEquals(0, reminders)
        assertFalse(lead.watching)
        assertTrue(lines.toString(), lines.single().startsWith("lead cancel why=stale"))
    }
}
