package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.FOCAL_RATIO
import com.magicpro97.za002launcher.domain.adas.LaneLevel
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import kotlin.math.abs

/**
 * The launcher's top-down map: ego car at the bottom centre of [MapPanel], ahead is up, the panel's
 * top edge is the legal safe distance for the current speed. Every number here is geometry, not
 * taste, so a JVM test pins it without an Android runtime.
 */
data class MapPanel(val left: Float, val top: Float, val w: Float, val h: Float, val rangeM: Float) {
    val centreX: Float get() = left + w / 2f
    val bottom: Float get() = top + h
    val pxPerM: Float get() = h / rangeM
}

/**
 * Real width across the object, metres (Vietnamese traffic). ponytail: fixed table like
 * [ObjectClass.realHeightM] — a truck that is really 2.8 m wide reads 12% narrow; move to Settings
 * once the owner measures the ones he meets daily.
 */
fun realWidthM(c: ObjectClass): Float = when (c) {
    ObjectClass.PEDESTRIAN -> 0.6f
    ObjectClass.MOTORCYCLE -> 0.8f
    ObjectClass.CAR -> 1.8f
    ObjectClass.TRUCK -> 2.5f
}

/** Real length along the road, metres: the silhouette's own depth on the map, not a scaled width. */
fun realLengthM(c: ObjectClass): Float = when (c) {
    ObjectClass.PEDESTRIAN -> 0.6f
    ObjectClass.MOTORCYCLE -> 2.0f
    ObjectClass.CAR -> 4.5f
    ObjectClass.TRUCK -> 8.0f
}

/** Focal length in frame px: FOCAL_RATIO 0.42 x the unit's 1600 px frame, so dx/f is a tangent. */
const val FOCAL_PX = 672f

/** The frame every warning's box coordinates are expressed in (the captured panel, 1600x720). */
const val MAP_FRAME_W = 1600f

/** A painted lane is 3.5 m of road: its centre line sits this far from each edge. */
const val LANE_HALF_M = 1.75f

/** Below this a far silhouette is a dot nobody can place; the floor keeps it visible. */
const val MIN_BLOB_PX = 5f

/** Lane width at the far edge, as a fraction of its width at the bumper: the road's perspective. */
const val LANE_TOP_TAPER = 0.55f

/** Far silhouettes shrink to this fraction of their real size: near big, far small. */
const val BLOB_FAR_SCALE = 0.55f

/** One detected object already projected onto the map, ready to draw. */
data class MapBlob(
    val objectClass: ObjectClass,
    val cx: Float,
    val cy: Float,
    val w: Float,
    val h: Float,
    val level: WarnLevel,
    /** Collision or blind spot: gets a ring, never a label. */
    val danger: Boolean,
    /** The calibrated estimate the blob was placed with, metres: the only number the pane prints. */
    val distanceM: Float,
)

/**
 * Project one warning onto the map, or null when the map must not draw it (the owner's rule: no
 * data, no drawing - an object beyond the band or outside the panel is dropped, never pinned to an
 * edge).
 *
 * `d = Warning.displayDistanceM` (estimated in the detector), `y = bottom - d/range * h` so the top edge is
 * exactly the legal safe distance, and the lateral offset `dx_px * d / f` is metres off the camera
 * axis, scaled by the same px per metre as the depth axis.
 * ponytail: linear depth mapping — switch to log/sqrt once objects far out pile up at the top edge.
 */
fun mapBlob(w: Warning, panel: MapPanel, frameW: Float = MAP_FRAME_W): MapBlob? {
    val rangeM = panel.rangeM
    val d = w.displayDistanceM
    if (!d.isFinite() || d < 0f || rangeM <= 0f || d > rangeM || frameW <= 0f) return null
    val pxPerM = panel.pxPerM
    val focalPx = frameW * FOCAL_RATIO
    val cy = panel.bottom - d / rangeM * panel.h
    val lateralM = ((w.left + w.right) / 2f - frameW / 2f) * d / focalPx
    val cx = panel.centreX + lateralM * pxPerM
    if (abs(cx - panel.centreX) > panel.w / 2f) return null
    return MapBlob(
        objectClass = w.objectClass,
        cx = cx,
        cy = cy,
        w = (realWidthM(w.objectClass) * pxPerM).coerceAtLeast(MIN_BLOB_PX),
        h = (realLengthM(w.objectClass) * pxPerM).coerceAtLeast(MIN_BLOB_PX),
        level = w.level,
        danger = w.badge != null,
        distanceM = d,
    )
}

/** The two lane bars on the map: x at the ego row (bottom) and at the far edge (top). */
data class MapLane(
    val leftBottom: Float,
    val leftTop: Float,
    val rightBottom: Float,
    val rightTop: Float,
    val level: LaneLevel,
)

/**
 * The detected lane's two edges on the map. The fit's offset is a fraction of the half frame, so it
 * only becomes metres through the lane's own pixel width: a 3.5 m lane spanning `right-left` px at
 * the bottom row is the ruler. Offsets shift both bars, which is exactly the drift the driver sees.
 * ponytail: bars are straight and run the whole panel — a 360 stitch gives no depth per row to taper
 * them with; calibrate rows -> metres first if that ever matters.
 */
fun mapLane(fit: LaneFit, panel: MapPanel, frameW: Float = MAP_FRAME_W): MapLane? {
    if (!fit.hasPair) return null
    val laneWidthPx = fit.rightAt(fit.bottomY) - fit.leftAt(fit.bottomY)
    if (laneWidthPx <= 1f || frameW <= 0f) return null
    val pxPerM = panel.pxPerM
    val centreM = fit.offset * (frameW / 2f) * (2f * LANE_HALF_M / laneWidthPx)
    val leftX = panel.centreX + (centreM - LANE_HALF_M) * pxPerM
    val rightX = panel.centreX + (centreM + LANE_HALF_M) * pxPerM
    // The far end narrows toward the panel's centre line: one road going away, not two rails.
    val leftTop = panel.centreX + (centreM - LANE_HALF_M * LANE_TOP_TAPER) * pxPerM
    val rightTop = panel.centreX + (centreM + LANE_HALF_M * LANE_TOP_TAPER) * pxPerM
    return MapLane(leftX, leftTop, rightX, rightTop, fit.level)
}

/**
 * Speed-adaptive display horizon for the launcher's top-down ADAS map, in metres.
 * Unlike [legalSafeM] (which floors at 35 m for the detector's far-crop band), city driving
 * at 0..35 km/h needs a tighter zoom (16..24 m) so nearby motorcycles, cars, and pedestrians
 * render large and readable on the center car pane, then smoothly zooms out up to 100 m as
 * speed increases toward highway cruise.
 */
fun displayMapRangeM(speedKmh: Float?, fallbackRangeM: Float = 24f): Float {
    if (speedKmh == null || !speedKmh.isFinite()) return fallbackRangeM.coerceIn(16f, 55f)
    val v = speedKmh.coerceAtLeast(0f)
    return when {
        v <= 15f -> 16f
        v <= 35f -> lerpRange(16f, 24f, (v - 15f) / 20f)
        v <= 60f -> lerpRange(24f, 38f, (v - 35f) / 25f)
        v <= 80f -> lerpRange(38f, 55f, (v - 60f) / 20f)
        v <= 100f -> lerpRange(55f, 75f, (v - 80f) / 20f)
        v <= 130f -> lerpRange(75f, 100f, (v - 100f) / 30f)
        else -> 100f
    }
}

/**
 * Extra silhouette scale boost at low/city speeds so detected traffic reads clearly at a glance
 * (1.45× at ≤ 20 km/h, tapering smoothly down to 1.0× at ≥ 80 km/h).
 */
fun displayBlobBoost(speedKmh: Float?): Float {
    if (speedKmh == null || !speedKmh.isFinite()) return 1.25f
    val v = speedKmh.coerceAtLeast(0f)
    return when {
        v <= 20f -> 1.45f
        v >= 80f -> 1.0f
        else -> lerpRange(1.45f, 1.0f, (v - 20f) / 60f)
    }
}

/**
 * Class-specific readable minimum silhouette width/height in logical dp so a motorcycle or
 * pedestrian never collapses into an unreadable speck on the automotive screen.
 */
fun minDisplayBlobDp(c: ObjectClass): Pair<Float, Float> = when (c) {
    ObjectClass.PEDESTRIAN -> 12f to 12f
    ObjectClass.MOTORCYCLE -> 14f to 24f
    ObjectClass.CAR -> 22f to 40f
    ObjectClass.TRUCK -> 26f to 58f
}

private fun lerpRange(a: Float, b: Float, t: Float): Float = a + (b - a) * t.coerceIn(0f, 1f)
