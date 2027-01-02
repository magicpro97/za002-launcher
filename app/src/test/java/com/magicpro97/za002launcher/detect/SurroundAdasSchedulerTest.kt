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
                nowMs = 0L,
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
    fun frontOrangeAndRedHazardsKeepFrontWhileNoSideIsOwedALook() {
        val scheduler = SurroundAdasScheduler()
        val orangeSeq = List(6) {
            scheduler.nextSide(
                surroundEnabled = true,
                feedMode = CameraFeedMode.QUAD_2X2,
                frontLevel = WarnLevel.ORANGE,
                leftSignal = false,
                rightSignal = false,
                speedKmh = 45f,
                nowMs = 0L,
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
                nowMs = 0L,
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
                nowMs = 0L,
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
                nowMs = 0L,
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
                nowMs = 0L,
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
                    nowMs = 0L,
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
                    nowMs = 0L,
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
    fun fourIndependentTrackersConfirmOnHitOneAndHoldWithoutCrossBleed() {
        assertEquals(3_200L, SURROUND_HOLD_MS)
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

        // 2500 ms later (within SURROUND_HOLD_MS): LEFT track still held without blinking.
        val leftAt3500 = leftTracker.update(emptyList(), nowMs = 3_500L, frameWidth = 320f)
        assertEquals(1, leftAt3500.tracks.size)
        assertEquals(leftAt1000.tracks.first().id, leftAt3500.tracks.first().id)

        // Past SURROUND_HOLD_MS (3300 ms since last hit): LEFT track cleanly expires.
        val leftAt4300 = leftTracker.update(emptyList(), nowMs = 4_300L, frameWidth = 320f)
        assertTrue(leftAt4300.tracks.isEmpty())
    }

    @Test
    fun blindSpotRiskIsOrangeWithin5mAndRedWhenCloseOrSignalled() {
        fun trk(dist: Float, level: WarnLevel) = Track(
            id = 1,
            warning = Warning(ObjectClass.CAR, 0.55f, 80f, 60f, 180f, 130f, dist, level),
            vxPxPerS = 0f,
            vyPxPerS = 0f,
            trail = emptyList(),
        )
        // Reads 7.5 m, really about 4.9 m, without turn signal -> ORANGE blind-spot arc.
        val midNoSig = evaluateSideRisk(SurroundSide.LEFT, listOf(trk(7.5f, WarnLevel.YELLOW)), 100L, signalActive = false)
        assertEquals(WarnLevel.ORANGE, midNoSig.level)

        // The same WITH turn signal -> escalates immediately to RED.
        val midWithSig = evaluateSideRisk(SurroundSide.LEFT, listOf(trk(7.5f, WarnLevel.YELLOW)), 100L, signalActive = true)
        assertEquals(WarnLevel.RED, midWithSig.level)

        // <= 4 m WITHOUT turn signal -> critical proximity escalates immediately to RED.
        // It must be a vehicle that stays: seen once, or falling back past the car, it is only amber.
        val once = trk(3.6f, WarnLevel.ORANGE)
        val stays = once.copy(trail = listOf(once.warning))
        val closeNoSig = evaluateSideRisk(SurroundSide.RIGHT, listOf(stays), 100L, signalActive = false)
        assertEquals(WarnLevel.RED, closeNoSig.level)
        assertTrue(closeNoSig.staying)
        for (passing in listOf(once, stays.copy(vxPxPerS = 80f))) {
            val risk = evaluateSideRisk(SurroundSide.RIGHT, listOf(passing), 100L, signalActive = false)
            assertEquals(WarnLevel.ORANGE, risk.level)
            assertFalse(risk.staying)
        }
        // Moving right in LEFT is moving forward: a car overtaking from the mirror.
        assertTrue(evaluateSideRisk(SurroundSide.LEFT, listOf(stays.copy(vxPxPerS = 80f)), 100L).staying)
        assertFalse(evaluateSideRisk(SurroundSide.LEFT, listOf(stays.copy(vxPxPerS = -80f)), 100L).staying)

        // Beyond 5 real metres there is nothing to show or hear, whatever the signal, the level or a closing speed says.
        for (signal in listOf(false, true)) for (level in listOf(WarnLevel.YELLOW, WarnLevel.ORANGE, WarnLevel.RED)) {
            for (metres in listOf(8f, 11.5f, 16f)) {
                val far = trk(metres, level).let { it.copy(trail = listOf(it.warning)) }
                val farSide = evaluateSideRisk(SurroundSide.RIGHT, listOf(far), 100L, signalActive = signal)
                assertEquals(WarnLevel.NONE, farSide.level)
                assertTrue(farSide.topTracks.isEmpty())
                assertFalse(farSide.staying)
                assertEquals(null, farSide.closestRoundedM)
                assertEquals(metres, farSide.farRawM)
            }
        }
        // A far car does not lend its level or its distance to a near one.
        val both = evaluateSideRisk(SurroundSide.RIGHT, listOf(trk(11f, WarnLevel.RED), trk(6f, WarnLevel.ORANGE)), 100L)
        assertEquals(WarnLevel.ORANGE, both.level)
        assertEquals(4, both.closestRoundedM)

        // Around the limit a side that warns keeps warning until 5.5 m, one that does not needs 5 m.
        val edge = listOf(trk(8f, WarnLevel.ORANGE))
        assertEquals(WarnLevel.NONE, evaluateSideRisk(SurroundSide.LEFT, edge, 100L).level)
        assertEquals(WarnLevel.ORANGE, evaluateSideRisk(SurroundSide.LEFT, edge, 100L, wasNear = true).level)
    }

    /** One look after another at the car's own speed: 195 ms a tile, two tiles on every second front look. */
    private fun drive(level: WarnLevel, imminent: Boolean = false, signal: Boolean = false, seconds: Int = 60): Map<SurroundSide, List<Long>> {
        val scheduler = SurroundAdasScheduler()
        val at = SurroundSide.entries.associateWith { mutableListOf<Long>() }
        var now = 0L
        var fronts = 0
        while (now < seconds * 1_000L) {
            val side = scheduler.nextSide(true, CameraFeedMode.QUAD_2X2, level, signal, false, 35f, now, imminent)
            at.getValue(side) += now
            val tiles = when (side) {
                SurroundSide.FRONT -> 1 + fronts++ % 2
                SurroundSide.REAR -> 1
                else -> 2
            }
            now += tiles * 195L + 40L
        }
        return at
    }

    private fun List<Long>.longestGap() = zipWithNext { a, b -> b - a }.max()

    @Test
    fun everySideIsSeenInTimeWhateverIsAheadAndFrontKeepsMostLooks() {
        for (level in WarnLevel.entries) for (signal in listOf(false, true)) {
            val at = drive(level, signal = signal)
            for (side in listOf(SurroundSide.LEFT, SurroundSide.RIGHT)) {
                assertTrue("$level signal=$signal $side ${at.getValue(side).longestGap()}", at.getValue(side).longestGap() <= SURROUND_HOLD_MS)
            }
            assertTrue("$level rear", at.getValue(SurroundSide.REAR).longestGap() <= 2 * SIDE_LIMIT_MS + 1_000L)
            assertTrue("$level front", at.getValue(SurroundSide.FRONT).longestGap() <= 900L)
        }
        val locked = drive(WarnLevel.RED)
        assertTrue(locked.getValue(SurroundSide.FRONT).size > locked.getValue(SurroundSide.LEFT).size * 3)
    }

    @Test
    fun aCollisionSecondsAwayMakesTheSidesWaitLongerButNotForever() {
        val at = drive(WarnLevel.RED, imminent = true)
        assertTrue(at.getValue(SurroundSide.LEFT).longestGap() in SIDE_LIMIT_MS..IMMINENT_SIDE_LIMIT_MS + 900L)
        assertTrue(at.getValue(SurroundSide.FRONT).size > drive(WarnLevel.RED).getValue(SurroundSide.FRONT).size)
    }
}
