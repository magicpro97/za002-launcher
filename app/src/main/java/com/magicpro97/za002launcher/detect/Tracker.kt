package com.magicpro97.za002launcher.detect

import kotlin.math.max
import kotlin.math.min

/** IoU a warning needs against a live track to inherit its id. */
const val TRACK_IOU = 0.25f

/** How long a box that left the frame keeps fading out as a ghost. */
const val GHOST_MS = 1000L

/** Past boxes kept per id, drawn as the motion smear. */
const val TRAIL_LEN = 3

/**
 * How long a track that missed a frame keeps being drawn before it becomes a ghost. The detector at
 * 3 fps drops a box for one frame often enough that deleting it immediately made boxes blink; at
 * 300 ms a single miss is invisible and a real departure still clears in a third of a second.
 */
const val HOLD_MS = 300L

/** Weight of the new box in the position/size smoothing: half old, half new, no lag to speak of. */
const val BOX_EMA = 0.5f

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

/**
 * Frame-to-frame ids by IoU, no Kalman: at 3 fps a filter only adds lag to boxes the model already
 * jitters by the same amount. Greedy match per warning, same class only, so a pedestrian never
 * inherits a car's id; unmatched live tracks become ghosts that fade out over one second.
 */
class Tracker(
    private val iouThreshold: Float = TRACK_IOU,
    private val ghostMs: Long = GHOST_MS,
    private val trailLen: Int = TRAIL_LEN,
    private val holdMs: Long = HOLD_MS,
) {
    private class Live(val id: Int, var warning: Warning, var lastMs: Long) {
        val trail = ArrayList<Warning>()
        var vx = 0f
        var vy = 0f
        var closing = 0f
        var hold = 1f
    }

    private class Lost(val warning: Warning, val deathMs: Long)

    private val live = ArrayList<Live>()
    private val lost = ArrayList<Lost>()
    private var nextId = 1

    /** Ids handed out since construction: the heartbeat's `ids=` counter. */
    val issuedIds: Int get() = nextId - 1

    fun update(warnings: List<Warning>, nowMs: Long, frameWidth: Float = 0f): Scene {
        val matched = HashSet<Int>()
        val next = ArrayList<Live>(warnings.size)
        for (w in warnings) {
            var best = -1
            var bestIou = iouThreshold
            for (i in live.indices) {
                val l = live[i]
                if (i in matched || l.warning.objectClass != w.objectClass) continue
                val overlap = iou(l.warning, w)
                if (overlap >= bestIou) {
                    best = i
                    bestIou = overlap
                }
            }
            if (best < 0) {
                next += Live(nextId++, annotate(w, 0f, frameWidth), nowMs)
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
            val closing = (l.warning.distanceM - w.distanceM) / dt
            l.closing = if (l.trail.isEmpty()) closing else (l.closing + closing) / 2f
            l.trail += l.warning
            while (l.trail.size > trailLen) l.trail.removeAt(0)
            // The model jitters a box by a few px every frame; half old half new keeps the outline
            // still without lagging behind a car that is really moving.
            l.warning = annotate(smooth(l.warning, w), l.closing, frameWidth)
            l.hold = 1f
            l.lastMs = nowMs
            next += l
        }
        // A miss is not a departure: hold the box, fading, for holdMs before it becomes a ghost.
        for (i in live.indices) {
            if (i in matched) continue
            val l = live[i]
            val goneMs = nowMs - l.lastMs
            if (goneMs <= holdMs) {
                l.hold = 1f - goneMs.toFloat() / holdMs
                next += l
            } else {
                lost += Lost(l.warning, nowMs + ghostMs)
            }
        }
        live.clear()
        live += next
        lost.removeAll { it.deathMs <= nowMs }
        return Scene(
            tracks = live.map {
                Track(it.id, it.warning, it.vx, it.vy, it.trail.toList(), it.closing, it.hold)
            },
            ghosts = lost.map { Ghost(it.warning, ((it.deathMs - nowMs).toFloat() / ghostMs).coerceIn(0f, 1f)) }
        )
    }

    /** Half old half new on the four edges and on the distance: the box stops shivering, not moving. */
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
        )
    }

    /** Adds the two derived warnings: TTC (from closing speed) and the blind corner flag. */
    private fun annotate(w: Warning, closingMps: Float, frameWidth: Float): Warning {
        val ttc = ttcSeconds(w.distanceM, closingMps)
        val blind = frameWidth > 0f && w.distanceM <= BLIND_M && inBlindSpot(centerX(w), frameWidth)
        return w.copy(ttcS = ttc, blind = blind, level = warnLevel(w.distanceM, ttc))
    }

    private fun centerX(w: Warning) = (w.left + w.right) / 2f
    private fun centerY(w: Warning) = (w.top + w.bottom) / 2f
}
