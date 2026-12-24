package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.camera.NormalizedRoi
/** Percent trimmed from each edge of an upright Home camera tile, before aspect-ratio crop. */
data class QuadTileInset(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
) {
    init {
        require(listOf(left, top, right, bottom).all { it in 0..MAX_PERCENT })
    }

    internal fun crop(roi: NormalizedRoi): NormalizedRoi = NormalizedRoi(
        left = roi.left + roi.width * (left / 100f),
        top = roi.top + roi.height * (top / 100f),
        right = roi.right - roi.width * (right / 100f),
        bottom = roi.bottom - roi.height * (bottom / 100f),
    )

    internal fun encode(): String = "$left:$top:$right:$bottom"

    companion object {
        const val MAX_PERCENT = 25
        val NONE = QuadTileInset()

        internal fun decode(value: String): QuadTileInset? {
            val parts = value.split(':', limit = 5)
            if (parts.size != 4) return null
            val edges = parts.map { it.toIntOrNull()?.takeIf { n -> n in 0..MAX_PERCENT } ?: return null }
            return QuadTileInset(edges[0], edges[1], edges[2], edges[3])
        }
    }
}
