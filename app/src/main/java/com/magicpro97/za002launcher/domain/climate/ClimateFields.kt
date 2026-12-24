package com.magicpro97.za002launcher.domain.climate

/**
 * Source order for one climate field: a pushed value beats a polled getter. Settings.System and the
 * MCU service carry speed, gear and battery only - never a climate field - so they rank no climate
 * value. A lower rank never overwrites a higher one for the same field.
 */
internal const val RANK_PUSH = 0
internal const val RANK_POLL = 1

/** The climate fields the car pane prints; a vendor method name or pushed key picks one. */
internal enum class CanField { AC, FAN, FLOW, LEFT, RIGHT }

/**
 * The vendor's own spellings, lower-cased with `_ - / .` dropped, matched by `contains` so a whole
 * method name (`getLeftTemp`) or key (`car_ac_on`) is recognised without a word boundary. Longest
 * names first: `wind_level` must land on FAN before `flow` sees anything.
 */
private val CAN_FIELD_NAMES = linkedMapOf(
    CanField.LEFT to listOf("lefttemp"),
    CanField.RIGHT to listOf("righttemp"),
    CanField.FAN to listOf("windlevel", "fanlevel", "fan"),
    CanField.FLOW to listOf("windmode", "windflow", "airflow", "flow"),
    CanField.AC to listOf("acstate", "acpower", "acswitch", "aircon", "ac"),
)

/** Which climate field a name names, or null when it is not a climate key at all. */
internal fun canField(name: String): CanField? {
    val normalized = name.lowercase().filter { it.isLetterOrDigit() }
    return CAN_FIELD_NAMES.entries
        .firstOrNull { (_, words) -> words.any { normalized.contains(it) } }?.key
}

/** One field read: the same state with that field set, or the state unchanged when unparsable. */
internal fun applyCanField(state: ClimateState, field: CanField, value: String): ClimateState {
    val v = value.trim()
    return when (field) {
        CanField.AC -> state.copy(
            acOn = when (v.lowercase()) {
                "1", "true", "on", "open" -> true
                "0", "false", "off", "close" -> false
                else -> return state
            },
        )
        CanField.FAN -> state.copy(fanLevel = v.toIntOrNull() ?: return state)
        CanField.FLOW -> state.copy(airFlow = v.toIntOrNull() ?: return state)
        CanField.LEFT -> state.copy(leftTemp = tempValue(v) ?: return state)
        CanField.RIGHT -> state.copy(rightTemp = tempValue(v) ?: return state)
    }
}

/** A temperature as the pane prints it: one decimal when it is a number, the text alone otherwise. */
private fun tempValue(v: String): String? = v.toDoubleOrNull()
    ?.let { String.format(java.util.Locale.US, "%.1f", it) }
    ?: v.takeIf { it.isNotEmpty() }?.take(64)
