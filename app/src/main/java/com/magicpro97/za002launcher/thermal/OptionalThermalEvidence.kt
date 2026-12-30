package com.magicpro97.za002launcher.thermal

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// Existing monitor ticks at 1 s, sysfs fallback at 10 s. These are conservative
// freshness bounds for optional IO only, not a temperature or ADAS safety threshold.
internal const val OPTIONAL_THERMAL_MAX_AGE_MS = 3_000L
internal const val OPTIONAL_FALLBACK_MAX_AGE_MS = 15_000L

internal fun optionalThermalKnown(registered: Boolean, hal: Int, fallbackAt: Long?, now: Long): Boolean =
    now >= 0 && ((registered && hal in 1..6) ||
        ((!registered || hal == 0) && fallbackAt != null && fallbackAt in 0..now &&
            now - fallbackAt <= OPTIONAL_FALLBACK_MAX_AGE_MS))

/** Optional IO qualification borrowed from the one existing thermal monitor.
 * No producer, polling, I/O, or impact on the ADAS thermal tier. */
internal class OptionalThermalEvidence {
    internal data class Snapshot(
        val owner: Any?, val tier: ThermalTier?, val at: Long,
        val normalSince: Long? = null, val normalEpoch: Any? = null,
        val fallbackAt: Long? = null,
    ) {
        fun normalAt(now: Long): Boolean = owner != null && tier == ThermalTier.NORMAL &&
            normalEpoch != null && at in 0..now && now - at <= OPTIONAL_THERMAL_MAX_AGE_MS &&
            (fallbackAt == null || (fallbackAt in 0..at && now - fallbackAt <= OPTIONAL_FALLBACK_MAX_AGE_MS))

        /** A HAL NONE read cannot corroborate an affirmative HAL LIGHT observation. */
        fun matchesHal(halStatus: Int): Boolean = if (fallbackAt == null) halStatus == 1 else halStatus == 0

        /** A direct contradiction breaks stable qualification even without a listener event. */
        inline fun corroborateForExport(halStatus: Int?, invalidate: () -> Unit): Boolean {
            if (halStatus != null && matchesHal(halStatus)) return true
            invalidate()
            return false
        }

        fun remainingAt(now: Long): Long {
            if (!normalAt(now)) return 0
            val tickRemaining = OPTIONAL_THERMAL_MAX_AGE_MS - (now - at) + 1
            return fallbackAt?.let { minOf(tickRemaining, OPTIONAL_FALLBACK_MAX_AGE_MS - (now - it) + 1) }
                ?: tickRemaining
        }

        fun admit(stableSince: Long, now: Long, stableMs: Long): Admission? {
            val since = normalSince ?: return null
            val epoch = normalEpoch ?: return null
            val id = owner ?: return null
            if (!normalAt(now) || stableSince <= 0 || stableSince !in since..now ||
                stableMs < 0 || now - stableSince < stableMs) return null
            return Admission(id, epoch, stableSince, stableMs, since)
        }
    }

    /** Capture at launch, never replace with evidence from inside the queued worker. */
    internal data class Admission(
        val owner: Any, val epoch: Any, val stableSince: Long, val stableMs: Long, val normalSince: Long,
    ) {
        fun permits(snapshot: Snapshot, currentStableSince: Long, now: Long): Boolean =
            currentStableSince == stableSince && snapshot.owner === owner && snapshot.normalEpoch === epoch &&
                snapshot.normalSince == normalSince &&
                snapshot.admit(stableSince, now, stableMs) != null
    }

    private val state = MutableStateFlow(Snapshot(null, null, -1))
    val changes = state.asStateFlow()
    fun normalAt(now: Long) = state.value.normalAt(now)

    fun begin(): Owner {
        val owner = Owner(Any())
        state.value = Snapshot(owner.id, null, -1)
        return owner
    }

    inner class Owner internal constructor(internal val id: Any) : AutoCloseable {
        fun publish(tier: ThermalTier?, at: Long, fallbackAt: Long? = null) {
            while (true) {
                val before = state.value
                if (before.owner !== id) return
                val validFallback = fallbackAt == null ||
                    (fallbackAt in 0..at && at - fallbackAt <= OPTIONAL_FALLBACK_MAX_AGE_MS)
                val continuous = before.normalAt(at) && (before.fallbackAt == null) == (fallbackAt == null)
                val next = if (at < before.at || at < 0) Snapshot(id, null, before.at)
                    else if (!validFallback) Snapshot(id, null, at)
                    else if (tier != ThermalTier.NORMAL) Snapshot(id, tier, at, fallbackAt = fallbackAt)
                    else Snapshot(id, tier, at,
                        before.normalSince?.takeIf { continuous } ?: at,
                        before.normalEpoch?.takeIf { continuous } ?: Any(), fallbackAt)
                if (state.compareAndSet(before, next)) return
            }
        }

        override fun close() {
            while (true) {
                val before = state.value
                if (before.owner !== id || state.compareAndSet(before, Snapshot(null, null, -1))) return
            }
        }
    }
}
