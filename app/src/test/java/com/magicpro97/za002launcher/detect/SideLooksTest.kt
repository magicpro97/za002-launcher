package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.AdasAlertKind
import com.magicpro97.za002launcher.domain.adas.AdasEmergencyAlert
import com.magicpro97.za002launcher.domain.adas.AlertSoundPolicy
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SoundOutcome
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** From the picture the detector gets to what the driver sees and hears. */
class SideLooksTest {
    private val ownerMap = CameraMap.from(listOf(0, 1, 2, 3), listOf(0, 0, 270, 90))

    @Test fun theDetectorLooksAtUprightSidesWhileTheScreenKeepsThemAlongTheBody() {
        val owner = QuadCameraConfig(cameraMap = ownerMap)
        for ((side, turn) in listOf(SurroundSide.LEFT to 270, SurroundSide.RIGHT to 90)) {
            assertEquals(0, owner.analysisMapping(side).rotation)
            assertEquals(turn, owner.mappingFor(side).rotation)
            assertEquals(turn, owner.displayTurn(side))
            assertEquals(owner.mappingFor(side).roi, owner.analysisMapping(side).roi)
        }
        for (side in listOf(SurroundSide.FRONT, SurroundSide.REAR)) assertEquals(owner.mappingFor(side), owner.analysisMapping(side))
        // The other known layout has every quadrant turned, FRONT too: there the turn makes them upright.
        for (map in listOf(CameraMap.DEFAULT, CameraMap.from(listOf(0, 1, 2, 3), listOf(0, 0, 0, 0)))) {
            val config = QuadCameraConfig(cameraMap = map)
            for (side in SurroundSide.entries) {
                assertEquals(config.mappingFor(side), config.analysisMapping(side))
                assertEquals(0, config.displayTurn(side))
            }
        }
    }

    /** The drawn box must cover the same camera pixels as the box the detector found. */
    @Test fun boxesTurnWithThePicture() {
        val config = QuadCameraConfig(cameraMap = ownerMap)
        val box = Warning(ObjectClass.CAR, .7f, 32f, 18f, 96f, 54f, 3f, WarnLevel.ORANGE)
        for (side in listOf(SurroundSide.LEFT, SurroundSide.RIGHT)) {
            val drawn = box.turned(config.displayTurn(side), 320f, 180f)
            val shown = config.mappingFor(side)
            val source = unrotateNormalizedRect(drawn.left / 320, drawn.top / 180, drawn.right / 320, drawn.bottom / 180, shown.rotation)
            assertEquals(.1f, source.left, 1e-4f)
            assertEquals(.1f, source.top, 1e-4f)
            assertEquals(.3f, source.right, 1e-4f)
            assertEquals(.3f, source.bottom, 1e-4f)
        }
        assertEquals(box, box.turned(0, 320f, 180f))
    }

    private fun side(staying: Boolean = true, signal: Boolean = false, side: SurroundSide = SurroundSide.LEFT) =
        AdasEmergencyAlert(AdasAlertKind.BLIND_SPOT_LEFT, 3, side = side, signal = signal, staying = staying)

    @Test fun aCarBesideBeepsOnceUntilItsSideWasEmptyAndASignalTowardsItKeepsBeeping() {
        val policy = AlertSoundPolicy()
        fun at(ms: Long, alert: AdasEmergencyAlert, on: Boolean = true, standing: Boolean = false) = policy.decide(alert, ms, on, standing)
        assertEquals(SoundOutcome.ONE_LOOK, at(0, side(staying = false)))
        assertEquals(SoundOutcome.PLAY, at(1_000, side()))
        for (t in 1_300L..20_000L step 300L) assertEquals(SoundOutcome.SAME_CAR, at(t, side()))
        assertEquals(SoundOutcome.PLAY, at(20_100, side(signal = true)))
        assertEquals(SoundOutcome.RATE, at(20_400, side(signal = true)))
        assertEquals(SoundOutcome.PLAY, at(22_000, side(signal = true)))
        assertEquals("the side was empty for five seconds", SoundOutcome.PLAY, at(27_100, side()))
        assertEquals("the other side has its own car", SoundOutcome.PLAY, at(29_000, side(side = SurroundSide.RIGHT)))
        assertEquals(SoundOutcome.STANDING, AlertSoundPolicy().decide(side(), 0, soundOn = true, standing = true))
        assertEquals(SoundOutcome.OFF, AlertSoundPolicy().decide(side(signal = true), 0, soundOn = false, standing = false))
        val collision = AdasEmergencyAlert(AdasAlertKind.COLLISION, 4)
        assertEquals(SoundOutcome.PLAY, AlertSoundPolicy().decide(collision, 0, soundOn = true, standing = true))
    }

    @Test fun theAlertWindowIsForWhenHomeCannotShowIt() {
        val alert = side()
        assertFalse(needsAlertWindow(alert, homeShown = true, homeCovered = false, sideCam = SideCamOverlay.NONE))
        assertTrue(needsAlertWindow(alert, homeShown = false, homeCovered = false, sideCam = SideCamOverlay.NONE))
        assertTrue(needsAlertWindow(alert, homeShown = true, homeCovered = true, sideCam = SideCamOverlay.RIGHT))
        assertFalse("the signal's own view draws it", needsAlertWindow(alert, homeShown = false, homeCovered = true, sideCam = SideCamOverlay.LEFT))
    }

    @Test fun aMutedNotificationStreamGivesWayToOneThatCanBeHeard() {
        assertEquals(5, audibleStream { 3 })
        assertEquals(3, audibleStream { if (it == 3) 7 else 0 })
        assertEquals(4, audibleStream { if (it == 4) 1 else 0 })
        assertEquals(5, audibleStream { 0 })
    }

    @Test fun logLinesAddUpInsteadOfRepeating() {
        val tally = SoundTally()
        repeat(5) { tally.note("REAR", "RATE", "raw=8.7") }
        tally.note("REAR", "PLAY", "stream=5")
        assertEquals("REAR.RATE=5 REAR.PLAY=1 stream=5", tally.drain())
        assertTrue(tally.isEmpty)
        val looks = LookStats()
        looks.look(SurroundSide.FRONT, 1_000)
        looks.look(SurroundSide.LEFT, 1_400, intArrayOf(200, 80, 60, 90))
        looks.look(SurroundSide.LEFT, 3_600)
        assertEquals("FRONT=1/3000ms LEFT=2/2200ms upLEFT=200/80/60/90 RIGHT=0/0ms REAR=0/0ms", looks.drain(4_000))
    }

    @Test fun edgeBrightnessNamesTheSkySide() {
        val sky = IntArray(320 * 180) { if (it / 320 < 18) 220 else 60 }
        assertEquals(listOf(220, 60, 60, 60), edgeLuma(sky, 320, 180).toList())
    }
}
