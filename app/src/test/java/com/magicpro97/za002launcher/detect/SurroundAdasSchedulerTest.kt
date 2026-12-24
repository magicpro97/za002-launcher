package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.LIVE_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.LIVE_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SURROUND_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_CONF
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SurroundAdasSchedulerTest {

    @Test
    fun cityDefaultCycleGivesFrontHalfAndSplitsLeftRightRearEqually() {
        val scheduler = SurroundAdasScheduler()
        val seq = List(12) {
            scheduler.nextSide(
                surroundEnabled = true,
                feedMode = CameraFeedMode.QUAD_2X2,
                frontLevel = WarnLevel.NONE,
                leftSignal = false,
                rightSignal = false,
                speedKmh = 35f,
            )
        }
        assertEquals(
            listOf(
                SurroundSide.FRONT, SurroundSide.LEFT, SurroundSide.FRONT,
                SurroundSide.RIGHT, SurroundSide.FRONT, SurroundSide.REAR,
                SurroundSide.FRONT, SurroundSide.LEFT, SurroundSide.FRONT,
                SurroundSide.RIGHT, SurroundSide.FRONT, SurroundSide.REAR,
            ),
            seq,
        )
        assertEquals(6, seq.count { it == SurroundSide.FRONT })
        assertEquals(2, seq.count { it == SurroundSide.LEFT })
        assertEquals(2, seq.count { it == SurroundSide.RIGHT })
        assertEquals(2, seq.count { it == SurroundSide.REAR })
    }

    @Test
    fun frontOrangeAndRedHazardsLock100PercentToFront() {
        val scheduler = SurroundAdasScheduler()
        val orangeSeq = List(6) {
            scheduler.nextSide(
                surroundEnabled = true,
                feedMode = CameraFeedMode.QUAD_2X2,
                frontLevel = WarnLevel.ORANGE,
                leftSignal = false,
                rightSignal = false,
                speedKmh = 45f,
            )
        }
        assertTrue(orangeSeq.all { it == SurroundSide.FRONT })

        // Even with an active turn signal, FRONT RED locks 100% to FRONT.
        val redWithSignalSeq = List(6) {
            scheduler.nextSide(
                surroundEnabled = true,
                feedMode = CameraFeedMode.QUAD_2X2,
                frontLevel = WarnLevel.RED,
                leftSignal = true,
                rightSignal = false,
                speedKmh = 50f,
            )
        }
        assertTrue(redWithSignalSeq.all { it == SurroundSide.FRONT })
    }

    @Test
    fun turnSignalsBoostMatchingBlindSpotSideTo50PercentWhenFrontNotRed() {
        val scheduler = SurroundAdasScheduler()
        val leftSeq = List(6) {
            scheduler.nextSide(
                surroundEnabled = true,
                feedMode = CameraFeedMode.QUAD_2X2,
                frontLevel = WarnLevel.YELLOW,
                leftSignal = true,
                rightSignal = false,
                speedKmh = 40f,
            )
        }
        assertEquals(
            listOf(
                SurroundSide.LEFT, SurroundSide.FRONT,
                SurroundSide.LEFT, SurroundSide.FRONT,
                SurroundSide.LEFT, SurroundSide.FRONT,
            ),
            leftSeq,
        )

        scheduler.reset()
        val rightSeq = List(6) {
            scheduler.nextSide(
                surroundEnabled = true,
                feedMode = CameraFeedMode.QUAD_2X2,
                frontLevel = WarnLevel.ORANGE,
                leftSignal = false,
                rightSignal = true,
                speedKmh = 80f,
            )
        }
        assertEquals(
            listOf(
                SurroundSide.RIGHT, SurroundSide.FRONT,
                SurroundSide.RIGHT, SurroundSide.FRONT,
                SurroundSide.RIGHT, SurroundSide.FRONT,
            ),
            rightSeq,
        )
    }

    @Test
    fun highwaySpeedGivesFrontAtLeast66PercentOfTicks() {
        val scheduler = SurroundAdasScheduler()
        val seq = List(9) {
            scheduler.nextSide(
                surroundEnabled = true,
                feedMode = CameraFeedMode.QUAD_2X2,
                frontLevel = WarnLevel.NONE,
                leftSignal = false,
                rightSignal = false,
                speedKmh = 85f,
            )
        }
        assertEquals(6, seq.count { it == SurroundSide.FRONT })
        assertEquals(1, seq.count { it == SurroundSide.LEFT })
        assertEquals(1, seq.count { it == SurroundSide.RIGHT })
        assertEquals(1, seq.count { it == SurroundSide.REAR })
    }

    @Test
    fun surroundDisabledOrSingleFullForcesFrontOnly() {
        val scheduler = SurroundAdasScheduler()
        repeat(6) {
            assertEquals(
                SurroundSide.FRONT,
                scheduler.nextSide(
                    surroundEnabled = false,
                    feedMode = CameraFeedMode.QUAD_2X2,
                    frontLevel = WarnLevel.NONE,
                    leftSignal = true,
                    rightSignal = false,
                    speedKmh = 30f,
                ),
            )
            assertEquals(
                SurroundSide.FRONT,
                scheduler.nextSide(
                    surroundEnabled = true,
                    feedMode = CameraFeedMode.SINGLE_FULL,
                    frontLevel = WarnLevel.NONE,
                    leftSignal = false,
                    rightSignal = true,
                    speedKmh = 30f,
                ),
            )
        }
    }

    @Test
    fun secondarySidesRunNearOnlyAndPauseGuardsApplyAcrossAllDirections() {
        val pacer = DetectPacer()
        assertTrue(shouldIncludeFarTile(SurroundSide.FRONT, 0L, pacer))
        assertFalse(shouldIncludeFarTile(SurroundSide.FRONT, 1L, pacer))
        assertTrue(shouldIncludeFarTile(SurroundSide.FRONT, 2L, pacer))
        for (side in listOf(SurroundSide.LEFT, SurroundSide.RIGHT, SurroundSide.REAR)) {
            assertFalse("$side must stay near-only on frame 0", shouldIncludeFarTile(side, 0L, pacer))
            assertFalse("$side must stay near-only on frame 2", shouldIncludeFarTile(side, 2L, pacer))
        }

        assertFalse(shouldPauseSurroundInference(gear = "P", screenOff = false))  // P no longer pauses ADAS
        assertTrue(shouldPauseSurroundInference(gear = "R", screenOff = false))
        assertTrue(shouldPauseSurroundInference(gear = "D", screenOff = true))
        assertFalse(shouldPauseSurroundInference(gear = "D", screenOff = false))
        assertFalse(shouldPauseSurroundInference(gear = null, screenOff = false))
    }

    @Test
    fun fourIndependentTrackersConfirmOnHitOneAndHoldFor2800MsWithoutCrossBleed() {
        assertEquals(2_800L, SURROUND_HOLD_MS)
        assertEquals(1, SURROUND_MIN_HITS)
        assertEquals(0.34f, SURROUND_MIN_CONF, 1e-4f)
        val frontTracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
        val leftTracker = Tracker(holdMs = SURROUND_HOLD_MS, minHits = SURROUND_MIN_HITS, minConfidence = SURROUND_MIN_CONF)
        val rightTracker = Tracker(holdMs = SURROUND_HOLD_MS, minHits = SURROUND_MIN_HITS, minConfidence = SURROUND_MIN_CONF)
        val rearTracker = Tracker(holdMs = SURROUND_HOLD_MS, minHits = SURROUND_MIN_HITS, minConfidence = SURROUND_MIN_CONF)

        val sideCar = Warning(
            objectClass = ObjectClass.CAR,
            confidence = 0.36f,
            left = 100f,
            top = 60f,
            right = 200f,
            bottom = 140f,
            distanceM = 11.2f,
            level = WarnLevel.YELLOW,
        )

        // Detection arrives on LEFT only at t = 1000 ms (confirmed immediately on hit #1!).
        val leftAt1000 = leftTracker.update(listOf(sideCar), nowMs = 1_000L, frameWidth = 320f)
        assertEquals(1, leftAt1000.tracks.size)
        // Other 3 trackers must remain completely clean (zero cross-bleed).
        assertTrue(frontTracker.update(emptyList(), nowMs = 1_000L, frameWidth = 320f).tracks.isEmpty())
        assertTrue(rightTracker.update(emptyList(), nowMs = 1_000L, frameWidth = 320f).tracks.isEmpty())
        assertTrue(rearTracker.update(emptyList(), nowMs = 1_000L, frameWidth = 320f).tracks.isEmpty())

        // 2500 ms later (within SURROUND_HOLD_MS = 2800 ms): LEFT track still held without blinking.
        val leftAt3500 = leftTracker.update(emptyList(), nowMs = 3_500L, frameWidth = 320f)
        assertEquals(1, leftAt3500.tracks.size)
        assertEquals(leftAt1000.tracks.first().id, leftAt3500.tracks.first().id)

        // Past SURROUND_HOLD_MS (2900 ms since last hit): LEFT track cleanly expires.
        val leftAt3900 = leftTracker.update(emptyList(), nowMs = 3_900L, frameWidth = 320f)
        assertTrue(leftAt3900.tracks.isEmpty())
    }

    @Test
    fun blindSpotRiskEscalatesAt12mOrangeAnd4mOrTurnSignalRed() {
        fun trk(dist: Float, level: WarnLevel) = Track(
            id = 1,
            warning = Warning(ObjectClass.CAR, 0.55f, 80f, 60f, 180f, 130f, dist, level),
            vxPxPerS = 0f,
            vyPxPerS = 0f,
            trail = emptyList(),
        )
        // 11.5 m without turn signal -> ORANGE blind-spot arc.
        val midNoSig = evaluateSideRisk(SurroundSide.LEFT, listOf(trk(11.5f, WarnLevel.YELLOW)), 100L, signalActive = false)
        assertEquals(WarnLevel.ORANGE, midNoSig.level)

        // 11.5 m WITH turn signal -> escalates immediately to RED.
        val midWithSig = evaluateSideRisk(SurroundSide.LEFT, listOf(trk(11.5f, WarnLevel.YELLOW)), 100L, signalActive = true)
        assertEquals(WarnLevel.RED, midWithSig.level)

        // <= 4 m WITHOUT turn signal -> critical proximity escalates immediately to RED.
        val closeNoSig = evaluateSideRisk(SurroundSide.RIGHT, listOf(trk(3.6f, WarnLevel.ORANGE)), 100L, signalActive = false)
        assertEquals(WarnLevel.RED, closeNoSig.level)

        // 16 m without turn signal -> stays YELLOW (no false BSD alarm).
        val farSide = evaluateSideRisk(SurroundSide.RIGHT, listOf(trk(16f, WarnLevel.YELLOW)), 100L, signalActive = false)
        assertEquals(WarnLevel.YELLOW, farSide.level)
    }
}
