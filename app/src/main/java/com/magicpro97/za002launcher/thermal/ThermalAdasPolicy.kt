package com.magicpro97.za002launcher.thermal

enum class ThermalTier { NORMAL, REDUCED, SUSPENDED }

internal fun ThermalTier.inferenceGapMs(normalMs: Long): Long = when (this) {
    ThermalTier.NORMAL -> normalMs
    ThermalTier.REDUCED -> maxOf(500L, 2 * normalMs)
    ThermalTier.SUSPENDED -> Long.MAX_VALUE
}

internal class ThermalAdasPolicy {
    var tier = ThermalTier.NORMAL
        private set
    private var coolingSince: Long? = null

    fun update(requested: ThermalTier, now: Long): ThermalTier {
        if (requested >= tier) {
            tier = requested
            coolingSince = null
        } else {
            val start = coolingSince ?: now.also { coolingSince = it }
            if (now - start >= 60_000L) {
                tier = ThermalTier.entries[tier.ordinal - 1]
                coolingSince = null
            }
        }
        return tier
    }
}

internal fun thermalZoneTier(
    type: String, temperature: Int, passive: Int?, hot: Int?, previous: ThermalTier,
): ThermalTier? {
    if (!Regex("^(cpu|soc)([-_a-z0-9]*)$").matches(type.lowercase())) return null
    // Linux thermal sysfs expresses temperatures in millidegrees Celsius.
    if (passive == null || hot == null || temperature !in -20_000..150_000 || passive !in 40_000..125_000 ||
        hot !in 40_000..135_000 || hot <= passive
    ) return null
    return when {
        temperature >= hot - if (previous == ThermalTier.SUSPENDED) 5_000 else 0 -> ThermalTier.SUSPENDED
        temperature >= passive - if (previous >= ThermalTier.REDUCED) 5_000 else 0 -> ThermalTier.REDUCED
        else -> ThermalTier.NORMAL
    }
}
