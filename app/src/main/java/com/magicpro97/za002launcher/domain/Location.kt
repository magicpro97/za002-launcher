package com.magicpro97.za002launcher.domain

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot

/** A fix, bare. Kept out of android.location so the shape helpers stay testable on the JVM. */
internal data class LatLng(val lat: Double, val lon: Double)

/** One posted limit in km/h, with the provider that answered. */
internal data class SpeedLimit(val maxSpeed: Int, val source: String)

/** Flat-earth distance in metres; fine at the few kilometres this decides on. */
internal fun metersBetween(a: LatLng, b: LatLng): Double {
    val dLat = (b.lat - a.lat) * 111_320.0
    val dLon = (b.lon - a.lon) * 111_320.0 * cos(Math.toRadians(a.lat))
    return hypot(dLat, dLon)
}

/** One cache cell: 0.0005° ≈ 53 m at Đà Nẵng's longitude and 55 m of latitude (separates parallel urban roads). */
internal const val ADDRESS_CELL_DEG = 0.0005

/** The cache cell a fix falls in. Pure, so the grid is pinned by a test instead of by driving. */
internal fun gridCell(lat: Double, lon: Double): String =
    "${floor(lat / ADDRESS_CELL_DEG).toInt()}_${floor(lon / ADDRESS_CELL_DEG).toInt()}"

/**
 * The stock card's own conversion, BaseCarStatusCard.setSpeed: m/s to km/h truncated to int, then
 * mph when [mph], then the [correctionPercent] (`speed_correction_value`), never below 0.
 */
internal fun displaySpeed(metersPerSecond: Float, mph: Boolean, correctionPercent: Int): Int {
    var speed = (metersPerSecond * 3.6f).toInt()
    if (mph) speed = (speed * 0.6213711f).toInt()
    val adjusted = if (correctionPercent == 0) speed else (speed * (1f + correctionPercent / 100f)).toInt()
    return adjusted.coerceAtLeast(0)
}
