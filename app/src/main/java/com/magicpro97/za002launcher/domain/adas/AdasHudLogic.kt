package com.magicpro97.za002launcher.domain.adas

/** Real metres from the car's side. Farther vehicles in the side cameras are neither shown nor heard. */
internal const val BSD_WARN_M = 5f

/** A side that already warns lets go here, so a car around [BSD_WARN_M] does not blink. */
internal const val BSD_WARN_EXIT_M = 5.5f

/** TTC threshold for forward COLLISION alert in [selectEmergencyAlert].
 * ponytail: 1.5 s is a deliberate choice (matches ISO 15623 FCW tier 2 / NHTSA 2.5–4 s zone top).
 * Note ORANGE_S=1.5 is the existing visual-warning threshold; this constant makes the ALERT gate
 * explicit and separable from the visual level. Raise if too many false collision alerts. */
internal const val COLLISION_TTC_S = 1.5f

/** Hysteresis margin (km/h) below posted speed limit before clearing an active overspeed alert. */
internal const val OVERSPEED_HYSTERESIS_KMH = 2

/** Rate-limit cooldown for overspeed audible beeps (~12 s so it alerts clearly without nagging). */
internal const val OVERSPEED_BEEP_COOLDOWN_MS = 12_000L

/** High-priority emergency ADAS banner state triggered by 4-way surround hazards, LDW, or overspeed. */
internal enum class AdasAlertKind(val isCritical: Boolean) {
    COLLISION(true),
    BLIND_SPOT_LEFT(true),
    BLIND_SPOT_RIGHT(true),
    REAR_WARNING(true),
    BLIND_SPOT(false),
    LANE_DEPARTURE(false),
    OVERSPEED(false),
}

/**
 * Three-level ADAS severity driving the edge border: a quiet frame normally, a yellow border for
 * warnings (WARN level, LDW, overspeed) and a red border for critical hazards (`isCritical`).
 */
internal enum class AdasSeverity { QUIET, WARN, CRITICAL }

internal fun adasSeverity(alert: AdasEmergencyAlert?, maxWarn: WarnLevel?): AdasSeverity = when {
    alert?.kind?.isCritical == true || maxWarn == WarnLevel.RED -> AdasSeverity.CRITICAL
    alert != null || maxWarn == WarnLevel.ORANGE || maxWarn == WarnLevel.YELLOW -> AdasSeverity.WARN
    else -> AdasSeverity.QUIET
}

internal data class AdasEmergencyAlert(
    val kind: AdasAlertKind,
    val distanceM: Int? = null,
    val speedLimitKmh: Int? = null,
    val laneEpisodeAtMs: Long? = null,
    val side: SurroundSide? = null,
    /** The turn signal points at [side]. */
    val signal: Boolean = false,
    val staying: Boolean = false,
    /** True when the obstacle is strictly closer than [ULTRA_CLOSE_M] (50 cm / 0.5 m). */
    val ultraClose: Boolean = false,
)

/**
 * Pure overspeed check with light downward hysteresis (`2 km/h`) to prevent flicker right on the
 * posted limit boundary.
 */
internal fun isOverspeeding(
    currentSpeedKmh: Int?,
    speedLimitKmh: Int?,
    wasOverspeeding: Boolean = false,
    hysteresisKmh: Int = OVERSPEED_HYSTERESIS_KMH,
): Boolean {
    if (currentSpeedKmh == null || speedLimitKmh == null || speedLimitKmh <= 0) return false
    return if (wasOverspeeding) {
        currentSpeedKmh > (speedLimitKmh - hysteresisKmh).coerceAtLeast(0)
    } else {
        currentSpeedKmh > speedLimitKmh
    }
}



/**
 * Compact live ADAS diagnostic summary displayed in Launcher Settings for on-road verification:
 * `AI: 180ms · T:2 L:1 R:0 S:1 · Làn:OK · Giới hạn:50`
 * Extended line 2: `Box: 3→1 (-2 lọc) · score:0.47 · maxArea:12%`
 */
internal fun formatAdasDiagnosticLine(frame: AdasFrame?, speedLimitKmh: Int?): String {
    val limitText = speedLimitKmh?.toString() ?: "–"
    if (frame == null) {
        return "AI: – · T:0 L:0 R:0 S:0 · Làn:– · Giới hạn:$limitText\nBox: – (chưa có frame)"
    }
    val f = frame.surround.front.objectCount.takeIf { it > 0 } ?: frame.tracks.size
    val l = frame.surround.left.objectCount
    val r = frame.surround.right.objectCount
    val s = frame.surround.rear.objectCount
    val laneText = if (frame.laneHasPair == false) "1 mép" else when (frame.laneLevel) {
        LaneLevel.GREEN -> "OK"
        LaneLevel.YELLOW -> "Lệch nhẹ"
        LaneLevel.ORANGE -> "LỆCH"
        null -> "–"
    }
    val kept = frame.rawBoxCount - frame.filteredBoxCount
    val filteredNote = if (frame.filteredBoxCount > 0) " (-${frame.filteredBoxCount} lọc)" else ""
    val scoreStr = "%.2f".format(frame.topScore)
    val areaStr = "${(frame.maxBoxAreaFrac * 100).toInt()}%"
    val line2 = "Box: ${frame.rawBoxCount}→$kept$filteredNote · score:$scoreStr · maxArea:$areaStr"
    return "AI: ${frame.detectMs}ms · T:$f L:$l R:$r S:$s · Làn:$laneText · Giới hạn:$limitText\n$line2"
}

/**
 * Picks the single highest-severity active ADAS hazard for the unified emergency banner & beep:
 * 1. Forward collision (`WarnLevel.RED`, non-blind-spot) — closest track wins.
 * 2. Surround Left Blind Spot escalated to `RED` (turn signal OR critical `<= 4 m`).
 * 3. Surround Right Blind Spot escalated to `RED` (turn signal OR critical `<= 4 m`).
 * 4. Surround Rear hazard at `RED` (tailgating / close rear approach).
 * 5. Front-frame corner blind spot (`blind == true` and `level >= WarnLevel.ORANGE`).
 * 6. Vehicle present in a side camera (amber advisory).
 * 7. Overspeed, then lane departure.
 * Pure function so unit tests pin alert precedence directly on the JVM.
 */
internal fun selectEmergencyAlert(
    frame: AdasFrame?,
    currentSpeedKmh: Int? = null,
    speedLimitKmh: Int? = null,
    wasOverspeeding: Boolean = false,
    laneDeparture: LaneDeparture? = null,
): AdasEmergencyAlert? {
    if (frame != null) {
        // Forward COLLISION: RED non-blind-spot track, TTC < COLLISION_TTC_S, and in ego lane.
        // ponytail: !blind == "not beside the car" (inBlindSpot check), which is the proxy for
        // "in ego lane width" (see BLIND_LATERAL = 0.5 half-frame). Full lane-width check requires
        // frame.lane, which may be null when lane detection is off or at low speed.
        val redForward = frame.tracks
            .filter {
                !it.warning.blind &&
                    it.warning.level == WarnLevel.RED &&
                    (isUltraClose(it.warning.distanceM) ||
                        it.warning.ttcS.let { ttc -> ttc != null && ttc <= COLLISION_TTC_S })
            }
            .minByOrNull { it.warning.distanceM }
        if (redForward != null) {
            val dist = redForward.warning.displayDistanceM.takeIf { it.isFinite() && it > 0f }?.let(::roundMetres)
            return AdasEmergencyAlert(
                AdasAlertKind.COLLISION,
                dist,
                side = SurroundSide.FRONT,
                ultraClose = isUltraClose(redForward.warning.distanceM),
            )
        }
        val surround = frame.surround
        if (surround.left.level == WarnLevel.RED) {
            return AdasEmergencyAlert(
                AdasAlertKind.BLIND_SPOT_LEFT, surround.left.closestRoundedM, side = SurroundSide.LEFT,
                signal = surround.leftSignalActive, staying = surround.left.staying,
            )
        }
        if (surround.right.level == WarnLevel.RED) {
            return AdasEmergencyAlert(
                AdasAlertKind.BLIND_SPOT_RIGHT, surround.right.closestRoundedM, side = SurroundSide.RIGHT,
                signal = surround.rightSignalActive, staying = surround.right.staying,
            )
        }
        if (surround.rear.level == WarnLevel.RED) {
            return AdasEmergencyAlert(
                AdasAlertKind.REAR_WARNING,
                surround.rear.closestRoundedM,
                side = SurroundSide.REAR,
                ultraClose = isUltraClose(surround.rear.closestDistanceM),
            )
        }
        val blindSpot = frame.tracks
            .filter { it.warning.blind && it.warning.level >= WarnLevel.ORANGE }
            .minByOrNull { it.warning.distanceM }
        if (blindSpot != null) {
            val dist = blindSpot.warning.distanceM.takeIf { it.isFinite() && it > 0f }?.let(::roundMetres)
            return AdasEmergencyAlert(AdasAlertKind.BLIND_SPOT, dist)
        }
        // A parallel vehicle can be centred in a side camera and have no TTC.
        val left = surround.left.advisoryDistance()
        val right = surround.right.advisoryDistance()
        if (left != null && (right == null || left <= right)) {
            return AdasEmergencyAlert(AdasAlertKind.BLIND_SPOT, roundMetres(left), side = SurroundSide.LEFT, staying = surround.left.staying)
        }
        if (right != null) {
            return AdasEmergencyAlert(AdasAlertKind.BLIND_SPOT, roundMetres(right), side = SurroundSide.RIGHT, staying = surround.right.staying)
        }
    }
    if (isOverspeeding(currentSpeedKmh, speedLimitKmh, wasOverspeeding)) {
        return AdasEmergencyAlert(AdasAlertKind.OVERSPEED, speedLimitKmh = speedLimitKmh)
    }
    return laneDeparture?.let { AdasEmergencyAlert(AdasAlertKind.LANE_DEPARTURE, laneEpisodeAtMs = it.episodeAtMs) }
}

private fun SideRiskSummary.advisoryDistance(): Float? {
    if (level != WarnLevel.ORANGE) return null
    var closest: Float? = null
    for (track in topTracks) {
        val w = track.warning
        if (track.consecutiveMisses > 0 || w.objectClass == ObjectClass.PEDESTRIAN) continue
        if (w.distanceM > 0f && w.distanceM <= (closest ?: BSD_WARN_EXIT_M)) closest = w.distanceM
    }
    return closest
}

/**
 * Rate limiter for audible emergency ADAS beeps so continuous red tracks beep rhythmically rather
 * than buzzing continuously on every frame, while overspeed respects a longer 12 s cooldown.
 * Pure, testable on JVM.
 */
internal class AdasAlertRateLimiter(
    private val collisionCooldownMs: Long = 1_800L,
    private val warningCooldownMs: Long = 2_500L,
    private val overspeedCooldownMs: Long = OVERSPEED_BEEP_COOLDOWN_MS,
) {
    private var lastBeepMs: Long = Long.MIN_VALUE
    private var lastKind: AdasAlertKind? = null

    fun shouldBeep(kind: AdasAlertKind, nowMs: Long): Boolean {
        val cooldown = when {
            kind.isCritical -> collisionCooldownMs
            kind == AdasAlertKind.OVERSPEED -> overspeedCooldownMs
            else -> warningCooldownMs
        }
        // Immediately escalate when moving from a lower-priority warning to an active RED hazard,
        // or from passive overspeed to an active road/lane/blind-spot warning.
        val escalated = (kind.isCritical && lastKind != null && lastKind?.isCritical == false) ||
            (lastKind == AdasAlertKind.OVERSPEED && kind != AdasAlertKind.OVERSPEED)
        if (!escalated && lastBeepMs != Long.MIN_VALUE && nowMs - lastBeepMs < cooldown) {
            return false
        }
        lastBeepMs = nowMs
        lastKind = kind
        return true
    }

    fun reset() {
        lastBeepMs = Long.MIN_VALUE
        lastKind = null
    }
}

/** Placed AR label rectangle used for zero-collision vertical de-overlapping in dense traffic. */
internal data class PlacedPill(
    var x: Float = 0f,
    var y: Float = 0f,
    var w: Float = 0f,
    var h: Float = 0f,
)

/**
 * Resolves a non-overlapping Y coordinate inside `[minY, maxY]` for an AR distance pill at
 * `[pillX, pillX + pillW]`, stepping upward or downward around any already-placed [placed] pills
 * (`0 until placedCount`). Zero allocations on the hot DrawScope path.
 */
internal fun resolvePillY(
    preferredY: Float,
    pillX: Float,
    pillW: Float,
    pillH: Float,
    placed: List<PlacedPill>,
    placedCount: Int,
    minY: Float,
    maxY: Float,
    gapPx: Float = 4f,
): Float {
    var y = preferredY.coerceIn(minY, maxY)
    val step = pillH + gapPx
    repeat(6) {
        var collided = false
        for (i in 0 until placedCount) {
            val other = placed[i]
            val overlapX = pillX < other.x + other.w + gapPx && pillX + pillW + gapPx > other.x
            val overlapY = y < other.y + other.h + gapPx && y + pillH + gapPx > other.y
            if (overlapX && overlapY) {
                collided = true
                // Prefer shifting upward toward sky if room remains, else shift downward below other.
                val up = other.y - step
                y = if (up >= minY) up else (other.y + other.h + gapPx).coerceAtMost(maxY)
                break
            }
        }
        if (!collided) return y
    }
    return y.coerceIn(minY, maxY)
}
