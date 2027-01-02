package com.magicpro97.za002launcher.domain.engine

internal data class EngineRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun valid() = left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() &&
        right > left && bottom > top
}

/** Exact reviewed 1600x720 mdpi overlay, never participates in Row sizing/reflow. */
internal fun engineHeaderFits(rootWidth: Int, rootHeight: Int, density: Float, header: EngineRect?,
    leftEdge: Float?, rightEdge: Float?, obscured: Boolean, bubble: EngineRect?): Boolean =
    !obscured && rootWidth == 1600 && rootHeight == 720 && density == 1f &&
        header == EngineRect(1040f, 0f, 1504f, 64f) &&
        leftEdge != null && leftEdge.isFinite() && leftEdge in 1048f..1210f &&
        rightEdge != null && rightEdge.isFinite() && rightEdge in 1290f..1496f &&
        (bubble == null || (bubble.valid() && !(bubble.left < 1290 && bubble.right > 1210 &&
            bubble.top < 72 && bubble.bottom > 0)))

internal data class EnginePreferences(val driveEnabled: Boolean = false, val previewConsented: Boolean = false)
internal enum class EnginePreferenceAction { ToggleDrive, ConsentPreview }

internal fun enginePreferenceAfter(value: EnginePreferences, action: EnginePreferenceAction, qualified: Boolean): EnginePreferences? =
    if (!qualified) null else when (action) {
        EnginePreferenceAction.ToggleDrive -> value.copy(driveEnabled = !value.driveEnabled)
        EnginePreferenceAction.ConsentPreview -> value.copy(previewConsented = true)
    }

/** No generic Android idle/focus result can fabricate this grant. */
internal data class EngineAudioRouteGrant(
    val provider: Any, val epoch: Long, val atMs: Long, val documentedCabinRoute: Boolean,
    val nonPreemptivePriority: Boolean, val warningPrecedenceVerified: Boolean,
) {
    fun qualified(now: Long) = epoch > 0 && atMs in 0..now && now - atMs < EnginePolicy.MAX_AGE_MS &&
        documentedCabinRoute && nonPreemptivePriority && warningPrecedenceVerified
}

/** Adapter seam for actual read-only AAOS CarPropertyValue metadata. No android.car dependency here. */
internal data class AaosPedalPropertySample(
    val propertyId: Int, val areaId: Int, val available: Boolean, val timestampNanos: Long,
    val percent: Float,
)

internal fun qualifyAaosPedal(evidence: EngineSourceEvidence, sample: AaosPedalPropertySample, nowMs: Long): EngineInput? {
    if (evidence.semantic != EngineSourceSemantic.AAOS_PEDAL_PERCENT ||
        sample.propertyId != 291504911 || sample.areaId != 0 || sample.timestampNanos < 0) return null
    return EngineSourceRegistry.qualify(evidence, EngineSourceSample(evidence.semantic, evidence.provider,
        evidence.epoch, sample.timestampNanos / 1_000_000L, sample.percent.toDouble(), sample.available), nowMs)
}
