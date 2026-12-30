package com.magicpro97.za002launcher.domain.engine

import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.PARK_READY_MAX_AGE_MS
import com.magicpro97.za002launcher.thermal.OptionalThermalEvidence
import com.magicpro97.za002launcher.thermal.ThermalTier
import kotlin.math.PI
import kotlin.math.sin

internal enum class EngineSourceSemantic(val kind: InputKind?) {
    AAOS_PEDAL_PERCENT(InputKind.PEDAL), OEM_PEDAL_PERCENT(InputKind.PEDAL), OEM_TRACTION_LOAD_PERCENT(InputKind.LOAD),
    BATTERY_SOC_PERCENT(null), UNCLASSIFIED_PERCENT(null), VEHICLE_SPEED(null),
}

/** Contract of a separately audited read-only adapter; merely declaring it does not prove access. */
internal data class EngineSourceEvidence(val semantic: EngineSourceSemantic, val provider: Any, val epoch: Long,
    val documented: Boolean, val readOnly: Boolean, val existingAccess: Boolean)

internal data class EngineSourceSample(val semantic: EngineSourceSemantic, val provider: Any, val epoch: Long,
    val atMs: Long, val percent: Double, val available: Boolean)

internal object EngineSourceRegistry {
    fun qualify(e: EngineSourceEvidence, s: EngineSourceSample, now: Long): EngineInput? {
        val kind = e.semantic.kind ?: return null
        if (!e.documented || !e.readOnly || !e.existingAccess || !s.available || e.semantic != s.semantic ||
            e.provider !== s.provider || e.epoch <= 0 || e.epoch != s.epoch || s.atMs !in 0..now ||
            now - s.atMs >= EnginePolicy.MAX_AGE_MS || !s.percent.isFinite() || s.percent !in 0.0..100.0) return null
        return EngineInput(kind, s.percent / 100.0, s.atMs, s.epoch, verified = true)
    }
}

/** Provider epochs must be affirmative current leases; unknown is zero. No producer is bound yet. */
internal data class PreviewReadiness(
    val nowMs: Long, val driving: DrivingSample?, val reversing: Boolean, val reverseGeneration: Long,
    val settingsEpoch: Long, val previewConsentEpoch: Long, val resourceEpoch: Long,
    val memoryTier: ThermalTier?, val memorySampleAtMs: Long, val thermal: OptionalThermalEvidence.Snapshot,
    val audioPriorityEpoch: Long, val oemPriorityClear: Boolean, val gainPercent: Int, val style: EngineStyle,
) {
    fun parkedReady() = driving?.let {
        nowMs >= 0 && it.atMs in 0..nowMs && nowMs - it.atMs < PARK_READY_MAX_AGE_MS &&
            !reversing && it.gear == "P" && it.parkedConfirmed && it.speedKmh == 0 &&
            it.parkGeneration > 0 && it.parkReadyObserved && it.readyParkGeneration > 0
    } == true
    fun qualified() = parkedReady() && reverseGeneration >= 0 && settingsEpoch > 0 && previewConsentEpoch > 0 &&
        resourceEpoch > 0 && memoryTier == ThermalTier.NORMAL && memorySampleAtMs in 1..nowMs &&
        nowMs - memorySampleAtMs < 35_000 && audioPriorityEpoch > 0 && oemPriorityClear && gainPercent in 1..20
}

/** Synthetic preview is not a pedal or load observation. */
internal data class SyntheticPreviewTarget(val envelope: Double, val gainPercent: Int, val style: EngineStyle)

/** Serialized worker contract; caller ends sink immediately on null. Never schedules playback itself. */
internal class EnginePreviewLease private constructor(private val start: PreviewReadiness,
    private val thermal: OptionalThermalEvidence.Admission) : AutoCloseable {
    private var lastNow = start.nowMs
    private var closed = false
    fun next(c: PreviewReadiness): SyntheticPreviewTarget? {
        if (closed) return null
        if (c.nowMs < lastNow || c.nowMs - start.nowMs >= EnginePolicy.PREVIEW_MS || !c.qualified() ||
            c.driving?.parkGeneration != start.driving?.parkGeneration ||
            c.driving?.readyParkGeneration != start.driving?.readyParkGeneration ||
            c.reverseGeneration != start.reverseGeneration || c.settingsEpoch != start.settingsEpoch ||
            c.previewConsentEpoch != start.previewConsentEpoch || c.resourceEpoch != start.resourceEpoch ||
            c.audioPriorityEpoch != start.audioPriorityEpoch || c.gainPercent != start.gainPercent ||
            c.style != start.style || !thermal.permits(c.thermal, thermal.stableSince, c.nowMs)) {
            close(); return null
        }
        lastNow = c.nowMs
        val t = (c.nowMs - start.nowMs).toDouble() / EnginePolicy.PREVIEW_MS
        return SyntheticPreviewTarget(sin(PI * t).coerceIn(0.0, 1.0), start.gainPercent, start.style)
    }
    override fun close() { closed = true }
    companion object {
        fun start(c: PreviewReadiness, tapAtMs: Long): EnginePreviewLease? {
            if (tapAtMs != c.nowMs || !c.qualified()) return null
            val since = c.thermal.normalSince ?: return null
            return EnginePreviewLease(c, c.thermal.admit(since, c.nowMs, 60_000) ?: return null)
        }
    }
}
