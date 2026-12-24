package com.magicpro97.za002launcher.domain.climate

import java.util.Locale

/** What the car pane prints for climate; null means no verified reading, so the pane shows a dash. */
data class ClimateState(
    val acOn: Boolean? = null,
    val leftTemp: String? = null,
    val rightTemp: String? = null,
    val fanLevel: Int? = null,
    val airFlow: Int? = null,
) {
    fun isEmpty(): Boolean =
        acOn == null && leftTemp == null && rightTemp == null && fanLevel == null && airFlow == null

    fun mergeWith(incoming: ClimateState): ClimateState = ClimateState(
        acOn = incoming.acOn ?: acOn,
        leftTemp = incoming.leftTemp ?: leftTemp,
        rightTemp = incoming.rightTemp ?: rightTemp,
        fanLevel = incoming.fanLevel ?: fanLevel,
        airFlow = incoming.airFlow ?: airFlow,
    )
}

/**
 * One frame as one string, so the cached frame is a single pref and the round trip is testable off
 * device. `?` is "no verified reading" - the same dash the pane prints.
 */
internal fun encodeClimate(s: ClimateState): String =
    listOf(s.acOn?.toString(), s.leftTemp, s.rightTemp, s.fanLevel?.toString(), s.airFlow?.toString())
        .joinToString("|") { it ?: "?" }

/** A cached frame, or an empty one when nothing was ever pushed or the string is not five fields. */
internal fun decodeClimate(v: String?): ClimateState {
    val f = v?.split("|") ?: return ClimateState()
    if (f.size != 5) return ClimateState()
    fun int(i: Int) = f[i].takeIf { it != "?" }?.toIntOrNull()
    fun str(i: Int) = f[i].takeIf { it != "?" }
    return ClimateState(f[0].toBooleanStrictOrNull(), str(1), str(2), int(3), int(4))
}

internal fun tempText(num: String?, value: Float): String? =
    num?.trim()?.takeIf { it.isNotEmpty() } ?: value.takeIf { it > 0f }?.let { String.format(Locale.US, "%.1f", it) }
