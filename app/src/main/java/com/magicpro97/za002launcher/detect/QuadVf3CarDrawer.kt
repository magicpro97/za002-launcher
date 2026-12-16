package com.magicpro97.za002launcher.detect

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.roundToInt

/**
 * Reusable zero-allocation paint & rect holder for [drawTopDownVf3Car].
 * Shared 1:1 between Android Canvas (`FullScreen360OverlayView`) and Compose (`CarCenteredQuadViewport`).
 */
internal class Vf3CarPaintSet {
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    val tmp = RectF()
}

/**
 * Draws the sleek, transparent-background top-down VinFast VF3 car inside [rect] (`W/H ≈ 0.53`),
 * synchronized to the user's Settings `carColor` (`bodyArgb`) with optional animated turn signals.
 *
 * Uses a subtle ground drop shadow + double-contrast outline (dark outer rim + subtle light inner
 * highlight) so both dark (`BLACK`) and light (`WHITE`/`YELLOW`) body colors stay crisp against
 * bright sunlight asphalt or dark night cameras without any opaque background box.
 */
internal fun drawTopDownVf3Car(
    canvas: Canvas,
    rect: RegionRect,
    bodyArgb: Int,
    leftSignal: Boolean,
    rightSignal: Boolean,
    blinkAlpha: Float,
    density: Float,
    paints: Vf3CarPaintSet,
) {
    val cw = rect.width
    val ch = rect.height
    if (cw <= 1f || ch <= 1f) return
    val left = rect.left
    val top = rect.top
    val right = rect.right
    val bottom = rect.bottom
    val d = density.coerceAtLeast(0.5f)
    val fill = paints.fill
    val stroke = paints.stroke
    val tmp = paints.tmp

    val bodyRadius = cw * 0.24f

    // 1. Tight translucent ground drop shadow directly beneath the chassis (no box backdrop).
    val shadowPad = (3.5f * d).coerceIn(2f, cw * 0.08f)
    fill.color = 0x72000000
    tmp.set(left - shadowPad, top - shadowPad * 0.7f, right + shadowPad, bottom + shadowPad)
    canvas.drawRoundRect(tmp, bodyRadius + shadowPad * 0.6f, bodyRadius + shadowPad * 0.6f, fill)

    // 2. Four wheels protruding slightly from the wheel arches.
    val wheelW = (cw * 0.085f).coerceIn(2.5f, 8f * d)
    val wheelH = ch * 0.185f
    val wheelR = (wheelW * 0.45f).coerceAtLeast(1.5f)
    fill.color = 0xFF0A0D14.toInt()
    val frontWheelTop = top + ch * 0.135f
    val rearWheelTop = top + ch * 0.675f
    tmp.set(left - wheelW + 1.2f, frontWheelTop, left + 1.2f, frontWheelTop + wheelH)
    canvas.drawRoundRect(tmp, wheelR, wheelR, fill)
    tmp.set(right - 1.2f, frontWheelTop, right + wheelW - 1.2f, frontWheelTop + wheelH)
    canvas.drawRoundRect(tmp, wheelR, wheelR, fill)
    tmp.set(left - wheelW + 1.2f, rearWheelTop, left + 1.2f, rearWheelTop + wheelH)
    canvas.drawRoundRect(tmp, wheelR, wheelR, fill)
    tmp.set(right - 1.2f, rearWheelTop, right + wheelW - 1.2f, rearWheelTop + wheelH)
    canvas.drawRoundRect(tmp, wheelR, wheelR, fill)

    // 3. Boxy VF3 side mirrors flanking the A-pillar.
    val mirrorW = (cw * 0.11f).coerceIn(3f, 10f * d)
    val mirrorH = (ch * 0.048f).coerceIn(2.5f, 8f * d)
    val mirrorTop = top + ch * 0.275f
    val mirrorR = mirrorH * 0.35f
    fill.color = bodyArgb
    stroke.color = 0xCC0A101C.toInt()
    stroke.strokeWidth = (1.1f * d).coerceIn(1f, 2.2f)
    tmp.set(left - mirrorW + 1f, mirrorTop, left + 1f, mirrorTop + mirrorH)
    canvas.drawRoundRect(tmp, mirrorR, mirrorR, fill)
    canvas.drawRoundRect(tmp, mirrorR, mirrorR, stroke)
    tmp.set(right - 1f, mirrorTop, right + mirrorW - 1f, mirrorTop + mirrorH)
    canvas.drawRoundRect(tmp, mirrorR, mirrorR, fill)
    canvas.drawRoundRect(tmp, mirrorR, mirrorR, stroke)

    // 4. VF3 boxy top-down body with double-contrast rim (dark outer + light inner highlight).
    tmp.set(left, top, right, bottom)
    fill.color = bodyArgb
    canvas.drawRoundRect(tmp, bodyRadius, bodyRadius, fill)

    stroke.color = 0xCC09101D.toInt()
    stroke.strokeWidth = (1.6f * d).coerceIn(1.2f, 3f)
    canvas.drawRoundRect(tmp, bodyRadius, bodyRadius, stroke)

    val hiInset = stroke.strokeWidth
    tmp.set(left + hiInset, top + hiInset, right - hiInset, bottom - hiInset)
    stroke.color = 0x55FFFFFF
    stroke.strokeWidth = (0.9f * d).coerceIn(0.8f, 1.8f)
    canvas.drawRoundRect(tmp, (bodyRadius - hiInset).coerceAtLeast(2f), (bodyRadius - hiInset).coerceAtLeast(2f), stroke)

    // 5. Windshield + dark cabin glass + roof panel tinted in body color.
    val glassInset = cw * 0.14f
    val glassRadius = cw * 0.13f
    tmp.set(left + glassInset, top + ch * 0.21f, right - glassInset, top + ch * 0.77f)
    fill.color = 0xE2101A2C.toInt()
    canvas.drawRoundRect(tmp, glassRadius, glassRadius, fill)

    val roofInset = cw * 0.21f
    val roofRadius = cw * 0.085f
    tmp.set(left + roofInset, top + ch * 0.35f, right - roofInset, top + ch * 0.66f)
    fill.color = withAlpha(bodyArgb, 0.80f)
    canvas.drawRoundRect(tmp, roofRadius, roofRadius, fill)

    // 6. Front white LED headlights (top) and rear red taillights (bottom).
    val lampW = cw * 0.25f
    val lampH = (ch * 0.032f).coerceIn(2.2f, 5.5f * d)
    val lampR = lampH * 0.5f
    val lampYTop = top + (1.6f * d).coerceAtMost(ch * 0.025f)
    val lampYBot = bottom - lampH - (1.6f * d).coerceAtMost(ch * 0.025f)
    fill.color = 0xFFF8FAFC.toInt()
    tmp.set(left + cw * 0.09f, lampYTop, left + cw * 0.09f + lampW, lampYTop + lampH)
    canvas.drawRoundRect(tmp, lampR, lampR, fill)
    tmp.set(right - cw * 0.09f - lampW, lampYTop, right - cw * 0.09f, lampYTop + lampH)
    canvas.drawRoundRect(tmp, lampR, lampR, fill)

    fill.color = 0xFFEF4444.toInt()
    tmp.set(left + cw * 0.09f, lampYBot, left + cw * 0.09f + lampW, lampYBot + lampH)
    canvas.drawRoundRect(tmp, lampR, lampR, fill)
    tmp.set(right - cw * 0.09f - lampW, lampYBot, right - cw * 0.09f, lampYBot + lampH)
    canvas.drawRoundRect(tmp, lampR, lampR, fill)

    // 7. Synchronized animated amber turn-signal glow strips on left/right flanks.
    val clampedBlink = blinkAlpha.coerceIn(0f, 1f)
    if (clampedBlink > 0f && (leftSignal || rightSignal)) {
        val amber = withAlpha(0xFFFFB020.toInt(), clampedBlink)
        fill.color = amber
        val stripW = (cw * 0.075f).coerceIn(3f, 6f * d)
        val stripGap = (3.5f * d).coerceIn(2.5f, 6f * d)
        val dotR = (cw * 0.06f).coerceIn(2.8f, 5.5f * d)
        if (leftSignal) {
            tmp.set(left - stripGap - stripW, top + ch * 0.10f, left - stripGap, bottom - ch * 0.10f)
            canvas.drawRoundRect(tmp, stripW * 0.5f, stripW * 0.5f, fill)
            canvas.drawCircle(left + 1.5f * d, top + ch * 0.06f, dotR, fill)
            canvas.drawCircle(left + 1.5f * d, bottom - ch * 0.06f, dotR, fill)
        }
        if (rightSignal) {
            tmp.set(right + stripGap, top + ch * 0.10f, right + stripGap + stripW, bottom - ch * 0.10f)
            canvas.drawRoundRect(tmp, stripW * 0.5f, stripW * 0.5f, fill)
            canvas.drawCircle(right - 1.5f * d, top + ch * 0.06f, dotR, fill)
            canvas.drawCircle(right - 1.5f * d, bottom - ch * 0.06f, dotR, fill)
        }
    }
}

private fun withAlpha(argb: Int, alphaFraction: Float): Int {
    val a = (Color.alpha(argb) * alphaFraction).roundToInt().coerceIn(0, 255)
    return (argb and 0x00FFFFFF) or (a shl 24)
}
