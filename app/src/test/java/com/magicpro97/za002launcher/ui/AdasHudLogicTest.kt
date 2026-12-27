package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.domain.adas.AdasAlertKind
import com.magicpro97.za002launcher.domain.adas.AdasAlertRateLimiter
import com.magicpro97.za002launcher.domain.adas.AdasEmergencyAlert
import com.magicpro97.za002launcher.domain.adas.AdasSeverity
import com.magicpro97.za002launcher.domain.adas.COLLISION_TTC_S
import com.magicpro97.za002launcher.domain.adas.PlacedPill
import com.magicpro97.za002launcher.domain.adas.adasSeverity
import com.magicpro97.za002launcher.domain.adas.formatAdasDiagnosticLine
import com.magicpro97.za002launcher.domain.adas.isOverspeeding
import com.magicpro97.za002launcher.domain.adas.resolvePillY
import com.magicpro97.za002launcher.domain.adas.selectEmergencyAlert
import com.magicpro97.za002launcher.detect.Frame
import com.magicpro97.za002launcher.detect.LaneFit
import com.magicpro97.za002launcher.domain.adas.LaneDeparture
import com.magicpro97.za002launcher.domain.adas.LaneDepartureSide
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.detect.buildSurroundSnapshot
import com.magicpro97.za002launcher.detect.evaluateSideRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdasHudLogicTest {

    private fun track(
        id: Int,
        level: WarnLevel,
        distanceM: Float,
        blind: Boolean = false,
        ttcS: Float? = null,
    ): Track = Track(
        id = id,
        warning = Warning(
            objectClass = ObjectClass.CAR,
            confidence = 0.85f,
            left = 100f,
            top = 50f,
            right = 180f,
            bottom = 120f,
            distanceM = distanceM,
            level = level,
            blind = blind,
            ttcS = ttcS,
        ),
        vxPxPerS = 0f,
        vyPxPerS = 0f,
        trail = emptyList(),
    )

    private fun laneWithOffset(offset: Float): LaneFit = LaneFit(
        leftSlope = 0f,
        leftIntercept = 60f,
        rightSlope = 0f,
        rightIntercept = 260f,
        topY = 80f,
        bottomY = 179f,
        offset = offset,
        rows = 8,
    )

    @Test
    fun emergencyAlertPrioritizesCollisionThenBlindSpotThenOverspeedThenLaneDeparture() {
        assertNull(selectEmergencyAlert(null))

        val safeFrame = Frame(
            bitmap = null,
            tracks = listOf(track(1, WarnLevel.YELLOW, 15f)),
            ghosts = emptyList(),
            lane = laneWithOffset(0.05f),
            detectMs = 40L,
        )
        assertNull(selectEmergencyAlert(safeFrame, currentSpeedKmh = 45, speedLimitKmh = 50))

        val laneOnly = safeFrame.copy(lane = laneWithOffset(0.55f))
        assertNull(selectEmergencyAlert(laneOnly, currentSpeedKmh = 45))
        val departure = LaneDeparture(LaneDepartureSide.LEFT, episodeAtMs = 1_000L)
        assertEquals(
            AdasAlertKind.LANE_DEPARTURE,
            selectEmergencyAlert(laneOnly, laneDeparture = departure)?.kind,
        )
        assertEquals(
            AdasAlertKind.OVERSPEED,
            selectEmergencyAlert(laneOnly, 55, 50, laneDeparture = departure)?.kind,
        )

        val blindAndLane = laneOnly.copy(
            tracks = listOf(track(2, WarnLevel.ORANGE, 4.2f, blind = true)),
        )
        val blindAlert = selectEmergencyAlert(blindAndLane, currentSpeedKmh = 55, speedLimitKmh = 50, laneDeparture = departure)
        assertEquals(AdasAlertKind.BLIND_SPOT, blindAlert?.kind)
        assertEquals(4, blindAlert?.distanceM)

        val collisionAndBlind = blindAndLane.copy(
            tracks = listOf(
                track(2, WarnLevel.ORANGE, 4.2f, blind = true),
                // ttcS=1.0 < COLLISION_TTC_S=1.5 required for COLLISION alert (phase 2 step 3).
                track(3, WarnLevel.RED, 3.1f, blind = false, ttcS = 1.0f),
            ),
        )
        val collisionAlert = selectEmergencyAlert(collisionAndBlind, currentSpeedKmh = 65, speedLimitKmh = 50, laneDeparture = departure)
        assertEquals(AdasAlertKind.COLLISION, collisionAlert?.kind)
        assertEquals(3, collisionAlert?.distanceM)
    }

    @Test
    fun collisionAlertRequiresTtcBelowThreshold() {
        // RED track without TTC (stationary / very slow closing) must NOT trigger COLLISION alert.
        val redNoTtc = Frame(
            bitmap = null, tracks = listOf(track(1, WarnLevel.RED, 3.0f, blind = false, ttcS = null)),
            ghosts = emptyList(), lane = null, detectMs = 100L,
            surround = buildSurroundSnapshot(SideRiskSummary(SurroundSide.FRONT), SideRiskSummary(SurroundSide.LEFT), SideRiskSummary(SurroundSide.RIGHT), SideRiskSummary(SurroundSide.REAR)),
        )
        assertNull("RED without TTC must not fire COLLISION", selectEmergencyAlert(redNoTtc))
        // RED with TTC=1.6 (>= COLLISION_TTC_S=1.5) must also not trigger.
        val redSlowTtc = redNoTtc.copy(tracks = listOf(track(2, WarnLevel.RED, 3.0f, ttcS = 1.6f)))
        assertNull("RED with TTC=1.6s >= COLLISION_TTC_S must not fire", selectEmergencyAlert(redSlowTtc))
        // RED with TTC=1.4 (< 1.5) triggers.
        val redFastTtc = redNoTtc.copy(tracks = listOf(track(3, WarnLevel.RED, 3.0f, ttcS = 1.4f)))
        assertEquals(AdasAlertKind.COLLISION, selectEmergencyAlert(redFastTtc)?.kind)
    }

    @Test
    fun overspeedDetectionHysteresisBannerAndCooldownWorkEvenWithoutCameraFrame() {
        assertFalse(isOverspeeding(currentSpeedKmh = null, speedLimitKmh = 50))
        assertFalse(isOverspeeding(currentSpeedKmh = 50, speedLimitKmh = 50))
        assertTrue(isOverspeeding(currentSpeedKmh = 51, speedLimitKmh = 50))
        // Downward hysteresis (2 km/h) prevents flicker right at 50/49 until speed drops to <= 48.
        assertTrue(isOverspeeding(currentSpeedKmh = 50, speedLimitKmh = 50, wasOverspeeding = true))
        assertTrue(isOverspeeding(currentSpeedKmh = 49, speedLimitKmh = 50, wasOverspeeding = true))
        assertFalse(isOverspeeding(currentSpeedKmh = 48, speedLimitKmh = 50, wasOverspeeding = true))

        // Works even when camera ADAS is off (frame == null).
        val alert = selectEmergencyAlert(frame = null, currentSpeedKmh = 64, speedLimitKmh = 50)
        assertEquals(AdasAlertKind.OVERSPEED, alert?.kind)
        assertEquals(50, alert?.speedLimitKmh)

        // 12 s cooldown on overspeed beeps, while higher-priority road alerts escalate immediately.
        val limiter = AdasAlertRateLimiter()
        assertTrue(limiter.shouldBeep(AdasAlertKind.OVERSPEED, 10_000L))
        assertFalse(limiter.shouldBeep(AdasAlertKind.OVERSPEED, 20_000L))
        assertTrue(limiter.shouldBeep(AdasAlertKind.OVERSPEED, 22_000L))
        // Escalating from overspeed to lane departure or collision beeps immediately.
        assertTrue(limiter.shouldBeep(AdasAlertKind.LANE_DEPARTURE, 22_500L))
    }

    @Test
    fun diagnosticStatusLineFormatsLiveAdasCountsLaneAndSpeedLimit() {
        assertTrue(
            "null frame returns two lines",
            formatAdasDiagnosticLine(frame = null, speedLimitKmh = 50)
                .startsWith("AI: – · T:0 L:0 R:0 S:0 · Làn:– · Giới hạn:50"),
        )
        val frame = Frame(
            bitmap = null,
            tracks = listOf(track(1, WarnLevel.YELLOW, 15f), track(2, WarnLevel.ORANGE, 8f)),
            ghosts = emptyList(),
            lane = laneWithOffset(0.05f),
            detectMs = 180L,
            surround = buildSurroundSnapshot(
                front = SideRiskSummary(SurroundSide.FRONT, objectCount = 2),
                left = SideRiskSummary(SurroundSide.LEFT, objectCount = 1),
                right = SideRiskSummary(SurroundSide.RIGHT, objectCount = 0),
                rear = SideRiskSummary(SurroundSide.REAR, objectCount = 1),
            ),
            rawBoxCount = 3,
            filteredBoxCount = 1,
            maxBoxAreaFrac = 0.57f,
            topScore = 0.47f,
        )
        val diag = formatAdasDiagnosticLine(frame, speedLimitKmh = 60)
        assertTrue("line 1", diag.startsWith("AI: 180ms · T:2 L:1 R:0 S:1 · Làn:OK · Giới hạn:60"))
        assertTrue("line 2 raw→kept", diag.contains("Box: 3→2"))
        assertTrue("line 2 filtered note", diag.contains("(-1 lọc)"))
        assertTrue("line 2 score", diag.contains("score:0.47"))
        assertTrue("line 2 maxArea", diag.contains("maxArea:57%"))
    }

    @Test
    fun rateLimiterEnforcesCooldownAndAllowsCollisionEscalation() {
        val limiter = AdasAlertRateLimiter(collisionCooldownMs = 1_800L, warningCooldownMs = 2_500L)
        assertTrue(limiter.shouldBeep(AdasAlertKind.LANE_DEPARTURE, 10_000L))
        assertFalse(limiter.shouldBeep(AdasAlertKind.LANE_DEPARTURE, 11_000L))
        // Escalation to active collision bypasses lower-severity cooldown immediately.
        assertTrue(limiter.shouldBeep(AdasAlertKind.COLLISION, 11_200L))
        // Repeated collision obeys its own cooldown.
        assertFalse(limiter.shouldBeep(AdasAlertKind.COLLISION, 12_000L))
        assertTrue(limiter.shouldBeep(AdasAlertKind.COLLISION, 13_000L))
        limiter.reset()
        assertTrue(limiter.shouldBeep(AdasAlertKind.BLIND_SPOT, 13_100L))
    }

    @Test
    fun resolvePillYPreventsVerticalOverlapInDenseTraffic() {
        val placed = listOf(
            PlacedPill(x = 100f, y = 120f, w = 80f, h = 24f),
            PlacedPill(),
        )
        val resolvedY = resolvePillY(
            preferredY = 124f,
            pillX = 110f,
            pillW = 80f,
            pillH = 24f,
            placed = placed,
            placedCount = 1,
            minY = 48f,
            maxY = 280f,
            gapPx = 4f,
        )
        // Must shift cleanly outside [120, 144] without overlapping.
        assertTrue("resolvedY=$resolvedY must not overlap [120..144]", resolvedY + 24f <= 120f || resolvedY >= 144f)
    }

    @Test
    fun frameArTracksArePreSortedAndCappedAtFour() {
        val tracks = listOf(
            track(1, WarnLevel.YELLOW, 18f),
            track(2, WarnLevel.RED, 4f),
            track(3, WarnLevel.ORANGE, 7f),
            track(4, WarnLevel.RED, 2.5f),
            track(5, WarnLevel.ORANGE, 9f),
            track(6, WarnLevel.YELLOW, 12f),
        )
        val frame = Frame(bitmap = null, tracks = tracks, ghosts = emptyList(), lane = null, detectMs = 50L)
        assertEquals(listOf(4, 2, 3, 5), frame.arTracks.map { it.id })
    }

    @Test
    fun orangeSideBannerNeedsAFreshVehicleAndYieldsToRed() {
        val car = track(1, WarnLevel.YELLOW, 7.6f)
        fun alert(right: Track, rear: List<Track> = emptyList()): AdasEmergencyAlert? {
            val frame = Frame(
                bitmap = null, tracks = emptyList(), ghosts = emptyList(), lane = null, detectMs = 40L,
                surround = buildSurroundSnapshot(
                    SideRiskSummary(SurroundSide.FRONT), SideRiskSummary(SurroundSide.LEFT),
                    evaluateSideRisk(SurroundSide.RIGHT, listOf(right), 100L),
                    evaluateSideRisk(SurroundSide.REAR, rear, 100L),
                ),
            )
            return selectEmergencyAlert(frame, currentSpeedKmh = 75)
        }
        assertEquals(SurroundSide.RIGHT, alert(car)?.side)
        assertNull(alert(car.copy(consecutiveMisses = 1)))
        assertNull(alert(car.copy(warning = car.warning.copy(objectClass = ObjectClass.PEDESTRIAN))))
        assertNull(alert(track(2, WarnLevel.ORANGE, 7.8f)))
        assertEquals(AdasAlertKind.REAR_WARNING, alert(car, listOf(track(3, WarnLevel.RED, 3f)))?.kind)
    }

    @Test
    fun surroundBlindSpotEscalatesOnTurnSignalOrCriticalProximityAndRearTriggersWarning() {
        val midSideCar = listOf(track(10, WarnLevel.ORANGE, 7.5f))

        // Mid-distance (box 7.5 m, really about 4.9 m) without turn signal: side BSD stays at ORANGE (amber banner).
        val leftNoSignal = evaluateSideRisk(SurroundSide.LEFT, midSideCar, updatedAtMs = 100L, signalActive = false)
        assertEquals(WarnLevel.ORANGE, leftNoSignal.level)
        assertEquals(WarnLevel.ORANGE, leftNoSignal.topTracks.first().warning.level)

        val frameNoSignal = Frame(
            bitmap = null,
            tracks = emptyList(),
            ghosts = emptyList(),
            lane = null,
            detectMs = 40L,
            surround = buildSurroundSnapshot(
                front = SideRiskSummary(SurroundSide.FRONT),
                left = leftNoSignal,
                right = SideRiskSummary(SurroundSide.RIGHT),
                rear = SideRiskSummary(SurroundSide.REAR),
            ),
        )
        val advisory = selectEmergencyAlert(frameNoSignal, currentSpeedKmh = 0)
        assertEquals(AdasAlertKind.BLIND_SPOT, advisory?.kind)
        assertEquals(SurroundSide.LEFT, advisory?.side)
        assertEquals(5, advisory?.distanceM)
        assertEquals(AdasSeverity.WARN, adasSeverity(advisory, WarnLevel.ORANGE))

        // A vehicle that stays at <= 4 m (seen in two looks) escalates to RED even WITHOUT turn signal.
        val criticalSideCar = listOf(track(14, WarnLevel.ORANGE, 3.2f).let { it.copy(trail = listOf(it.warning)) })
        val leftCriticalNoSignal = evaluateSideRisk(SurroundSide.LEFT, criticalSideCar, updatedAtMs = 150L, signalActive = false)
        assertEquals(WarnLevel.RED, leftCriticalNoSignal.level)
        val frameCritical = frameNoSignal.copy(
            surround = buildSurroundSnapshot(
                front = SideRiskSummary(SurroundSide.FRONT),
                left = leftCriticalNoSignal,
                right = SideRiskSummary(SurroundSide.RIGHT),
                rear = SideRiskSummary(SurroundSide.REAR),
            ),
        )
        assertEquals(AdasAlertKind.BLIND_SPOT_LEFT, selectEmergencyAlert(frameCritical)?.kind)
        assertEquals(2, selectEmergencyAlert(frameCritical)?.distanceM)

        // With matching left turn signal at the same distance: escalates immediately to RED + BLIND_SPOT_LEFT banner.
        val leftWithSignal = evaluateSideRisk(SurroundSide.LEFT, midSideCar, updatedAtMs = 200L, signalActive = true)
        assertEquals(WarnLevel.RED, leftWithSignal.level)
        assertEquals(WarnLevel.RED, leftWithSignal.topTracks.first().warning.level)

        val frameLeftRed = frameNoSignal.copy(
            surround = buildSurroundSnapshot(
                front = SideRiskSummary(SurroundSide.FRONT),
                left = leftWithSignal,
                right = SideRiskSummary(SurroundSide.RIGHT),
                rear = SideRiskSummary(SurroundSide.REAR),
                leftSignalActive = true,
            ),
        )
        val leftAlert = selectEmergencyAlert(frameLeftRed)
        assertEquals(AdasAlertKind.BLIND_SPOT_LEFT, leftAlert?.kind)
        assertEquals(5, leftAlert?.distanceM)

        // Right turn signal + ORANGE object in right blind spot escalates to RED + BLIND_SPOT_RIGHT.
        val rightWithSignal = evaluateSideRisk(
            SurroundSide.RIGHT,
            listOf(track(11, WarnLevel.ORANGE, 6.4f)),
            updatedAtMs = 250L,
            signalActive = true,
        )
        assertEquals(WarnLevel.RED, rightWithSignal.level)
        val frameRightRed = frameNoSignal.copy(
            surround = buildSurroundSnapshot(
                front = SideRiskSummary(SurroundSide.FRONT),
                left = SideRiskSummary(SurroundSide.LEFT),
                right = rightWithSignal,
                rear = SideRiskSummary(SurroundSide.REAR),
                rightSignalActive = true,
            ),
        )
        val rightAlert = selectEmergencyAlert(frameRightRed)
        assertEquals(AdasAlertKind.BLIND_SPOT_RIGHT, rightAlert?.kind)
        assertEquals(4, rightAlert?.distanceM)

        // Rear close approach at RED triggers REAR_WARNING; ORANGE rear does not trigger RED banner.
        val rearOrange = evaluateSideRisk(SurroundSide.REAR, listOf(track(12, WarnLevel.ORANGE, 7.5f)), updatedAtMs = 300L)
        assertEquals(WarnLevel.ORANGE, rearOrange.level)
        val frameRearOrange = frameNoSignal.copy(
            surround = buildSurroundSnapshot(
                front = SideRiskSummary(SurroundSide.FRONT),
                left = SideRiskSummary(SurroundSide.LEFT),
                right = SideRiskSummary(SurroundSide.RIGHT),
                rear = rearOrange,
            ),
        )
        assertNull(selectEmergencyAlert(frameRearOrange))

        val rearRed = evaluateSideRisk(SurroundSide.REAR, listOf(track(13, WarnLevel.RED, 3.8f)), updatedAtMs = 350L)
        assertEquals(WarnLevel.RED, rearRed.level)
        val frameRearRed = frameNoSignal.copy(
            surround = buildSurroundSnapshot(
                front = SideRiskSummary(SurroundSide.FRONT),
                left = SideRiskSummary(SurroundSide.LEFT),
                right = SideRiskSummary(SurroundSide.RIGHT),
                rear = rearRed,
            ),
        )
        val rearAlert = selectEmergencyAlert(frameRearRed)
        assertEquals(AdasAlertKind.REAR_WARNING, rearAlert?.kind)
        // Uncalibrated REAR still alerts but must not present a numeric distance as measured.
        assertNull(rearAlert?.distanceM)

        // Rate limiter immediately escalates from LANE_DEPARTURE to escalated BLIND_SPOT_LEFT.
        val limiter = AdasAlertRateLimiter(collisionCooldownMs = 1_800L, warningCooldownMs = 2_500L)
        assertTrue(limiter.shouldBeep(AdasAlertKind.LANE_DEPARTURE, 10_000L))
        assertTrue(limiter.shouldBeep(AdasAlertKind.BLIND_SPOT_LEFT, 10_400L))
        assertFalse(limiter.shouldBeep(AdasAlertKind.REAR_WARNING, 11_000L))
        assertTrue(limiter.shouldBeep(AdasAlertKind.REAR_WARNING, 12_300L))
    }

    @Test
    fun `three level ADAS border severity`() {
        // Quiet frame: no alert, no warning level.
        assertEquals(AdasSeverity.QUIET, adasSeverity(null, WarnLevel.NONE))
        assertEquals(AdasSeverity.QUIET, adasSeverity(null, null))

        // Warning border: WARN level (YELLOW/ORANGE) and non-critical alert kinds.
        assertEquals(AdasSeverity.WARN, adasSeverity(null, WarnLevel.YELLOW))
        assertEquals(AdasSeverity.WARN, adasSeverity(null, WarnLevel.ORANGE))
        assertEquals(
            AdasSeverity.WARN,
            adasSeverity(AdasEmergencyAlert(AdasAlertKind.LANE_DEPARTURE), WarnLevel.NONE),
        )
        assertEquals(
            AdasSeverity.WARN,
            adasSeverity(AdasEmergencyAlert(AdasAlertKind.OVERSPEED, speedLimitKmh = 50), WarnLevel.NONE),
        )

        // Critical border: isCritical kind wins even when tracking is quiet, and RED level alone is enough.
        assertEquals(
            AdasSeverity.CRITICAL,
            adasSeverity(AdasEmergencyAlert(AdasAlertKind.COLLISION, distanceM = 6), WarnLevel.NONE),
        )
        assertEquals(AdasSeverity.CRITICAL, adasSeverity(null, WarnLevel.RED))
        assertEquals(
            AdasSeverity.CRITICAL,
            adasSeverity(AdasEmergencyAlert(AdasAlertKind.LANE_DEPARTURE), WarnLevel.RED),
        )
    }
}
