package com.magicpro97.za002launcher.domain.engine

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

/** Synthetic preview is not a pedal or load observation. */
internal data class SyntheticPreviewTarget(val envelope: Double, val gainPercent: Int, val style: EngineStyle)
