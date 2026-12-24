package com.magicpro97.za002launcher.domain.adas

internal data class LaneDrivingSnapshot(
    val gear: String?,
    val speedKmh: Int,
    val left: Boolean,
    val right: Boolean,
    val hazard: Boolean,
    val atMs: Long,
)
