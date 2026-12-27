package com.magicpro97.za002launcher.domain.adas

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** IoU a warning needs against a live (velocity-predicted) track to inherit its id.
 * ponytail: 0.3 chosen per coordinator spec; TRACK_IOU lowered would merge unrelated objects. */
const val TRACK_IOU = 0.30f

/**
 * Fallback normalized center-distance threshold when a fast-moving object (e.g. motorcycle
 * across a 350 ms gap on UIS8581A) moves slightly past the IoU overlap floor.
 */
const val TRACK_CENTER_FACTOR = 0.85f

/** How long a box that left the frame keeps fading out as a ghost. */
const val GHOST_MS = 1000L

/** Past boxes kept per id, drawn as the motion smear. */
const val TRAIL_LEN = 3

/** Default short hold window used by unit tests (300 ms). */
const val HOLD_MS = 300L

/**
 * Live automotive hold window (1150 ms) for UIS8581A where each inference takes ~250–450 ms and
 * `FAR_STEP = 2` alternates near+far with near-only: bridges 2–3 missed frames without blinking.
 */
const val LIVE_HOLD_MS = 1150L

/**
 * Hold window (3200 ms) for secondary surround cameras (`LEFT`, `RIGHT`, `REAR`) in time-sliced
 * 4-way ADAS mode. It outlasts the longest gap the scheduler leaves a side (3.1 s, SurroundAdasSchedulerTest). Prevents blind-spot / rear
 * tracks from expiring between scheduled slots.
 */
const val SURROUND_HOLD_MS = 3200L

/** Live confirmation hits for FRONT tracker.
 * ponytail: 3 hits = deliberate choice for "3 consecutive frames" per coordinator spec.
 * Lower value = faster confirm but more glare false-positives on night video.
 * Raise only with measured miss-rate on a DVR clip (see AdasHarnessTest.kt). */
const val LIVE_MIN_HITS = 3

/** Number of consecutive misses before an alert-state track exits the confirmed set.
 * ponytail: 8 miss at ~2.5fps inference = ~3.2s coast; keeps alert stable across brief occlusions
 * (tunnel pillar, rain). Raise to increase hysteresis; lower to respond faster to disappearing objects. */
internal const val ALERT_EXIT_MISSES = 8

/** Secondary surround trackers confirm on the 1st valid hit (`conf >= SURROUND_MIN_CONF`) to avoid starvation. */
const val SURROUND_MIN_HITS = 1
const val SURROUND_MIN_CONF = 0.34f

/** Weight of the new box in position/size EMA smoothing: responsive tracking with minimal lag. */
const val BOX_EMA = 0.68f

/** Confidence/distance shortcut so real hazards in 18 m or `conf >= 0.42` appear on the very 1st frame. */
internal const val INSTANT_CONFIRM_CONF = 0.42f
internal const val INSTANT_CONFIRM_M = 18f
/** Far-tile hits already passed FAR_THRESHOLD and run only every other FRONT tick; waiting 3 of
 * those outruns LIVE_HOLD_MS on a loaded UIS8581A. A plausible far hit needs only 2 sightings
 * (not 1) so a single-frame night glare still cannot confirm a track. */
internal const val FAR_FAST_CONFIRM_CONF = 0.32f

/**
 * Near latch (docs/adas-near-range.md, option 1): a confirmed track at or under this distance whose
 * object grew into a LARGE / LARGE_UP / CURB box is still there, just too big for the box filter.
 * ponytail: 3 m chosen by the owner; box-fit distance already reads ~2 m for a car flank at 1 m.
 */
const val NEAR_LATCH_M = 3f

/**
 * How long past the normal hold a closing near track may live on rejected-box evidence alone.
 * ponytail: 3 s chosen by the owner; bounded so an oversized artifact cannot pin an alert forever.
 */
const val NEAR_LATCH_MS = 3_000L

/** Overlap, or share of the smaller box covered, above which two four-wheel boxes are one vehicle. */
internal const val VEHICLE_IOU = 0.45f
internal const val VEHICLE_CONTAIN = 0.80f

/** One id this frame, with the velocity the direction arrow is drawn from (frame px / s). */
data class Track(
    val id: Int,
    val warning: Warning,
    val vxPxPerS: Float,
    val vyPxPerS: Float,
    /** Older boxes, oldest first; the newest is [warning] itself. */
    val trail: List<Warning>,
    /** Closing speed in m/s, positive when the object gets nearer. */
    val closingMps: Float = 0f,
    /** 1 while the box was seen this frame, falling to 0 while it is held after a miss. */
    val hold: Float = 1f,
    /** Consecutive miss count since the last matched frame. 0 while the box is actively seen.
     * Alert gate: a confirmed track exits the alert set when this reaches [ALERT_EXIT_MISSES]. */
    val consecutiveMisses: Int = 0,
)

/** A box that just left the scene; [alpha] falls 1 -> 0 over [GHOST_MS]. */
data class Ghost(val warning: Warning, val alpha: Float)

data class Scene(val tracks: List<Track>, val ghosts: List<Ghost>) {
    val warnings: List<Warning> get() = tracks.map { it.warning }
}

/** Overlap over union of two boxes; 0 when they do not touch. */
fun iou(a: Warning, b: Warning): Float {
    val l = max(a.left, b.left)
    val t = max(a.top, b.top)
    val r = min(a.right, b.right)
    val btm = min(a.bottom, b.bottom)
    if (r <= l || btm <= t) return 0f
    val inter = (r - l) * (btm - t)
    val union = (a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top) - inter
    return if (union <= 0f) 0f else inter / union
}

private val Warning.fourWheeled get() = objectClass == ObjectClass.CAR || objectClass == ObjectClass.TRUCK
private val Warning.area get() = (right - left) * (bottom - top)

/**
 * Two boxes of one car or truck. SSD draws a second box on part of a vehicle and flips CAR/TRUCK on it;
 * in the 2026-12-24/25 logs 66 of 360 FRONT heartbeats showed such a pair. Neighbours and a car partly
 * hidden behind a nearer one overlap less than this. People and motorcycles never merge into a car.
 */
internal fun Warning.sameVehicle(other: Warning): Boolean {
    if (!fourWheeled || !other.fourWheeled) return false
    if (iou(this, other) >= VEHICLE_IOU) return true
    val inter = (min(right, other.right) - max(left, other.left)).coerceAtLeast(0f) *
        (min(bottom, other.bottom) - max(top, other.top)).coerceAtLeast(0f)
    val smaller = min(area, other.area)
    return smaller > 0f && inter >= VEHICLE_CONTAIN * smaller
}

/**
 * One output track per vehicle. Only the output is merged: every box keeps its own live track, so
 * switching between two boxes of one car never looks like closing speed. The result takes the largest
 * box, the class with the most hits (oldest on a tie, so it does not flip) and the oldest id, and it
 * is never less severe than any of its parts.
 */
private fun List<Track>.onePerVehicle(hits: (Track) -> Int): List<Track> {
    if (size < 2) return this
    val groups = ArrayList<MutableList<Track>>(size)
    for (t in sortedByDescending { it.warning.area }) {
        val group = groups.firstOrNull { it[0].warning.sameVehicle(t.warning) }
        if (group == null) groups += mutableListOf(t) else group += t
    }
    if (groups.size == size) return this
    return groups.map { group ->
        if (group.size == 1) return@map group[0]
        // The part that raises an alert in selectEmergencyAlert decides ttc and blind together.
        val alert = group.maxWith(
            compareBy<Track> {
                val w = it.warning
                when {
                    !w.blind && w.level == WarnLevel.RED && w.ttcS != null && w.ttcS <= COLLISION_TTC_S -> 2
                    w.blind && w.level >= WarnLevel.ORANGE -> 1
                    else -> 0
                }
            }.thenBy { it.warning.level }.thenByDescending { it.warning.distanceM },
        )
        val label = group.sortedBy { it.id }.maxBy(hits).warning.objectClass
        val nearest = group.minBy { it.warning.distanceM }.warning
        group[0].copy(
            id = group.minOf { it.id },
            warning = group[0].warning.copy(
                objectClass = label,
                distanceM = nearest.distanceM,
                rawDistanceM = nearest.rawDistanceM,
                fisheyeEstimate = nearest.fisheyeEstimate,
                level = group.maxOf { it.warning.level },
                ttcS = alert.warning.ttcS,
                blind = alert.warning.blind,
            ),
            closingMps = alert.closingMps,
            hold = group.maxOf { it.hold },
            consecutiveMisses = group.minOf { it.consecutiveMisses },
        )
    }.sortedBy { it.id }
}

/**
 * Velocity-assisted frame-to-frame tracker tuned for ~2.5–3 fps automotive inference:
 * - Predicts each live box forward using its smoothed velocity before matching, so moving traffic
 *   keeps a stable ID across 300–450 ms frame intervals.
 * - Matches primarily by IoU (`>= iouThreshold`), falling back to proximity for small/fast vehicles.
 * - Holds missed tracks across [holdMs] (coasting gently) so `FAR_STEP` alternation or a single
 *   dropped detection never causes ghost flickering.
 * - Optional [minHits] confirmation suppresses 1-frame night/glare false positives while passing
 *   high-confidence or close (`<= 8 m`) hazards immediately.
 */
class Tracker(
    private val iouThreshold: Float = TRACK_IOU,
    private val ghostMs: Long = GHOST_MS,
    private val trailLen: Int = TRAIL_LEN,
    private val holdMs: Long = HOLD_MS,
    private val minHits: Int = 1,
    private val minConfidence: Float = 0f,
) {
    private class Live(val id: Int, var warning: Warning, var lastMs: Long, var hits: Int) {
        val trail = ArrayList<Warning>()
        var vx = 0f
        var vy = 0f
        var closing = 0f
        var hold = 1f
        var lastTickMs = lastMs
        /** Consecutive miss frames since the last matched detection. Reset to 0 on match. */
        var consecutiveMisses: Int = 0
    }

    private class Lost(val warning: Warning, val deathMs: Long)

    private val live = ArrayList<Live>()
    private val lost = ArrayList<Lost>()
    private var nextId = 1

    /** Ids handed out since construction: the heartbeat's `ids=` counter. */
    val issuedIds: Int get() = nextId - 1

    /** Clears all live/ghost tracks when pausing ADAS (e.g. gear P, camera yield, or surround off). */
    fun reset() {
        live.clear()
        lost.clear()
    }

    /**
     * [evidence] holds boxes the geometry filter rejected as oversized (LARGE / LARGE_UP / CURB).
     * They never create or move a track; they only keep a confirmed, closing track within
     * [NEAR_LATCH_M] alive for up to [NEAR_LATCH_MS] past its hold while they still overlap it.
     */
    fun update(
        warnings: List<Warning>,
        nowMs: Long,
        frameWidth: Float = 0f,
        evidence: List<Warning> = emptyList(),
    ): Scene {
        val matched = HashSet<Int>()
        val next = ArrayList<Live>(warnings.size)
        for (w in warnings) {
            if (w.confidence < minConfidence) continue
            var best = -1
            var bestScore = Float.NEGATIVE_INFINITY
            for (i in live.indices) {
                val l = live[i]
                if (i in matched || l.warning.objectClass != w.objectClass) continue
                val pred = predict(l, nowMs)
                val overlap = max(iou(pred, w), iou(l.warning, w))
                val score = if (overlap >= iouThreshold) {
                    1f + overlap
                } else {
                    val dist = hypot(centerX(w) - centerX(pred), centerY(w) - centerY(pred))
                    val diagA = hypot(pred.right - pred.left, pred.bottom - pred.top)
                    val diagB = hypot(w.right - w.left, w.bottom - w.top)
                    val maxDist = ((diagA + diagB) * 0.5f) * TRACK_CENTER_FACTOR
                    if (maxDist > 1f && dist <= maxDist) {
                        1f - dist / maxDist
                    } else {
                        Float.NEGATIVE_INFINITY
                    }
                }
                if (score > bestScore) {
                    best = i
                    bestScore = score
                }
            }
            if (best < 0) {
                val fh = if (frameWidth > 0f) frameWidth * 9f / 16f else 180f
                val first = if (w.objectClass == ObjectClass.TRUCK && w.rawDistanceM <= TRUCK_FIT_RAW_M) {
                    w.fitNearTruck(frameWidth, fh)
                } else {
                    w
                }
                val instant = first.confidence >= INSTANT_CONFIRM_CONF || first.distanceM <= INSTANT_CONFIRM_M
                val farFast = !instant && first.farTile && first.confidence >= FAR_FAST_CONFIRM_CONF
                val initialHits = when {
                    instant -> minHits
                    farFast -> (minHits - 1).coerceAtLeast(1)
                    else -> 1
                }
                next += Live(nextId++, annotate(first, 0f, frameWidth), nowMs, hits = initialHits)
                continue
            }
            matched += best
            val l = live[best]
            val dt = (nowMs - l.lastMs).coerceAtLeast(1L) / 1000f
            val vx = (centerX(w) - centerX(l.warning)) / dt
            val vy = (centerY(w) - centerY(l.warning)) / dt
            // Half old half new: one noisy frame otherwise flips the arrow a full 180 degrees.
            l.vx = if (l.trail.isEmpty()) vx else (l.vx + vx) / 2f
            l.vy = if (l.trail.isEmpty()) vy else (l.vy + vy) / 2f
            // Same smoothing for the closing speed: the depth formula jitters by metres per frame.
            val rawClosing = (l.warning.distanceM - w.distanceM) / dt
            l.trail += l.warning
            while (l.trail.size > trailLen) l.trail.removeAt(0)
            val fh = if (frameWidth > 0f) frameWidth * 9f / 16f else 180f
            val smoothed = smooth(l.warning, w)
            val tracked = smoothed.fitNearTruck(frameWidth, fh)
            // A truck's width fit moves its distance; TTC follows fitted metres, not raw height or smoothing.
            val prevFit = l.warning.fitNearTruck(frameWidth, fh)
            val closing = if (tracked.distanceM != smoothed.distanceM || prevFit.distanceM != l.warning.distanceM) {
                (prevFit.distanceM - tracked.distanceM) / dt
            } else {
                rawClosing
            }
            l.closing = if (l.trail.size == 1) closing else (l.closing + closing) / 2f
            l.warning = annotate(tracked, l.closing, frameWidth)
            l.hold = 1f
            l.hits = (l.hits + 1).coerceAtMost(minHits + 10)
            l.consecutiveMisses = 0
            l.lastMs = nowMs
            l.lastTickMs = nowMs
            next += l
        }
        // A miss is not a departure: hold & gently coast the box for holdMs before turning ghost.
        // ponytail: far boxes only arrive every other FRONT tick, so give them 2x hold to bridge.
        for (i in live.indices) {
            if (i in matched) continue
            val l = live[i]
            val hold = if (l.warning.farTile) holdMs * 2 else holdMs
            val goneMs = nowMs - l.lastMs
            if (goneMs <= hold + NEAR_LATCH_MS && isNearLatched(l, evidence)) {
                // The object is evidently still there: freeze box, misses and fade; no coasting.
                l.lastTickMs = nowMs
                l.hold = 1f
                next += l
            } else if (goneMs <= hold) {
                val stepDt = ((nowMs - l.lastTickMs).coerceIn(0L, 400L)) / 1000f
                if (stepDt > 0f && l.hits >= minHits) {
                    val dx = l.vx * stepDt * 0.35f
                    val dy = l.vy * stepDt * 0.35f
                    l.warning = l.warning.copy(
                        left = l.warning.left + dx,
                        top = l.warning.top + dy,
                        right = l.warning.right + dx,
                        bottom = l.warning.bottom + dy,
                    )
                }
                l.lastTickMs = nowMs
                l.consecutiveMisses++
                l.hold = (1f - goneMs.toFloat() / hold).coerceIn(0.15f, 1f)
                next += l
            } else if (l.hits >= minHits) {
                lost += Lost(l.warning, nowMs + ghostMs)
            }
        }
        live.clear()
        live += next
        lost.removeAll { it.deathMs <= nowMs }
        // Alert-confirmed: needs minHits and hasn't been missed ALERT_EXIT_MISSES consecutive times.
        val confirmed = live.filter { it.hits >= minHits && it.consecutiveMisses < ALERT_EXIT_MISSES }
        val hits = confirmed.associate { it.id to it.hits }
        val vehicles = confirmed.map {
            Track(it.id, it.warning, it.vx, it.vy, it.trail.toList(), it.closing, it.hold, it.consecutiveMisses)
        }.onePerVehicle { hits.getValue(it.id) }
        return Scene(
            tracks = vehicles,
            ghosts = lost.filter { gone -> vehicles.none { it.warning.sameVehicle(gone.warning) } }
                .map { Ghost(it.warning, ((it.deathMs - nowMs).toFloat() / ghostMs).coerceIn(0f, 1f)) },
        )
    }

    private fun isNearLatched(l: Live, evidence: List<Warning>): Boolean {
        val w = l.warning
        if (l.hits < minHits || l.consecutiveMisses >= ALERT_EXIT_MISSES) return false
        if (!(w.distanceM <= NEAR_LATCH_M) || l.closing <= 0f) return false
        return evidence.any { e ->
            e.confidence >= minConfidence && (iou(e, w) >= iouThreshold ||
                (centerX(w) in e.left..e.right && centerY(w) in e.top..e.bottom))
        }
    }

    /** Predicts where a live box is likely to be at [nowMs] using its smoothed velocity. */
    private fun predict(l: Live, nowMs: Long): Warning {
        val dt = ((nowMs - l.lastMs).coerceIn(0L, 600L)) / 1000f
        if (dt <= 0f || (l.vx == 0f && l.vy == 0f)) return l.warning
        val dx = l.vx * dt
        val dy = l.vy * dt
        return l.warning.copy(
            left = l.warning.left + dx,
            top = l.warning.top + dy,
            right = l.warning.right + dx,
            bottom = l.warning.bottom + dy,
        )
    }

    /** EMA smoothing on the four edges and distance so the box stops shivering while still tracking motion. */
    private fun smooth(old: Warning, new: Warning): Warning {
        val k = BOX_EMA
        return new.copy(
            left = old.left + (new.left - old.left) * k,
            top = old.top + (new.top - old.top) * k,
            right = old.right + (new.right - old.right) * k,
            bottom = old.bottom + (new.bottom - old.bottom) * k,
            distanceM = if (old.distanceM.isFinite() && new.distanceM.isFinite()) {
                old.distanceM + (new.distanceM - old.distanceM) * k
            } else {
                new.distanceM
            },
            // Sticky per track: a near/far tile swap must not silently drop the 2x hold or TTC guard.
            farTile = old.farTile || new.farTile,
        )
    }

    /** Adds the two derived warnings: TTC (from closing speed) and the blind corner flag. */
    private fun annotate(w: Warning, closingMps: Float, frameWidth: Float): Warning {
        // Sub-21px zoom hits are now visible. A single pixel of height jitter can
        // imply a collision, so retain distance alerts but do not extrapolate TTC.
        val tinyFar = w.farTile && minOf(w.right - w.left, w.bottom - w.top) < MIN_OBJECT_PX
        val ttc = if (tinyFar) null else ttcSeconds(w.distanceM, closingMps)
        val blind = frameWidth > 0f && w.distanceM <= BLIND_M && inBlindSpot(centerX(w), frameWidth)
        return w.copy(ttcS = ttc, blind = blind, level = warnLevel(w.distanceM, ttc))
    }

    private fun centerX(w: Warning) = (w.left + w.right) / 2f
    private fun centerY(w: Warning) = (w.top + w.bottom) / 2f
}
