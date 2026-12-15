package com.magicpro97.za002launcher.data

enum class NightMode { AUTO, DAY, NIGHT }

private const val NIGHT_START_HOUR = 18
private const val DAY_START_HOUR = 6

internal fun NightMode.isNightAt(hour: Int): Boolean = when (this) {
    NightMode.AUTO -> hour >= NIGHT_START_HOUR || hour < DAY_START_HOUR
    NightMode.DAY -> false
    NightMode.NIGHT -> true
}

internal fun parseNightMode(raw: Any?): NightMode? = NightMode.entries.firstOrNull { it.name == raw }
