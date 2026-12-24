package com.magicpro97.za002launcher.domain.camera

@ConsistentCopyVisibility
data class RearCameraTrim private constructor(val panX: Float, val panY: Float, val rollDeg: Float) {
    companion object {
        val ZERO = RearCameraTrim(0f, 0f, 0f)

        fun of(panX: Float, panY: Float, rollDeg: Float): RearCameraTrim = RearCameraTrim(
            clamp(panX, 0.25f), clamp(panY, 0.25f), clamp(rollDeg, 15f),
        )

        private fun clamp(value: Float, limit: Float): Float =
            if (value.isFinite()) value.coerceIn(-limit, limit) else 0f
    }
}
