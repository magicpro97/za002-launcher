package com.magicpro97.za002launcher.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.magicpro97.za002launcher.Home

/** Names a pane for `uiautomator dump`, so the measured bounds can be checked against the spec. */
internal fun Modifier.pane(name: String): Modifier = semantics { contentDescription = "pane:$name" }

internal fun Modifier.at(x: Int, y: Int, w: Int, h: Int): Modifier =
    this.offset(x.dp, y.dp).size(w.dp, h.dp)

/** Any drawn glyph in its own box using `drawBehind` (avoids an extra Canvas layout node). */
@Composable
internal fun CarIcon(modifier: Modifier = Modifier, draw: DrawScope.() -> Unit) {
    Box(modifier.drawBehind { draw() })
}

internal fun DrawScope.glyph(
    item: Rail,
    tint: Color,
    cutoutColor: Color = Home.navy,
    accentColor: Color = Color(0xFF38BDF8),
) {
    val s = size.minDimension
    fun bar(x: Float, y: Float, w: Float, h: Float, c: Color = tint) =
        drawRoundRect(c, Offset(x * s, y * s), Size(w * s, h * s), CornerRadius(w * s / 2))

    when (item) {
        Rail.LAUNCHER_SETTINGS -> {
            ring(0.27f, s * 0.10f, tint)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                drawLine(
                    tint,
                    Offset(s / 2 + (Math.cos(a) * 0.33 * s).toFloat(), s / 2 + (Math.sin(a) * 0.33 * s).toFloat()),
                    Offset(s / 2 + (Math.cos(a) * 0.44 * s).toFloat(), s / 2 + (Math.sin(a) * 0.44 * s).toFloat()),
                    s * 0.095f,
                    StrokeCap.Round,
                )
            }
            drawCircle(accentColor, s * 0.08f, Offset(s * 0.5f, s * 0.5f))
        }
        Rail.VOICE -> {
            val stroke = s * 0.085f
            // Microphone capsule
            drawRoundRect(
                tint,
                Offset(s * 0.37f, s * 0.14f),
                Size(s * 0.26f, s * 0.42f),
                CornerRadius(s * 0.13f, s * 0.13f),
            )
            // U-shaped cradle arc
            drawArc(
                tint,
                0f,
                180f,
                false,
                topLeft = Offset(s * 0.24f, s * 0.28f),
                size = Size(s * 0.52f, s * 0.40f),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
            // Stand stem & base
            drawLine(tint, Offset(s * 0.50f, s * 0.68f), Offset(s * 0.50f, s * 0.84f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(s * 0.34f, s * 0.84f), Offset(s * 0.66f, s * 0.84f), stroke, StrokeCap.Round)
        }
        Rail.SOUND -> {
            bar(0.18f, 0.42f, 0.10f, 0.22f)
            bar(0.36f, 0.24f, 0.10f, 0.40f)
            bar(0.54f, 0.32f, 0.10f, 0.24f)
            bar(0.72f, 0.18f, 0.10f, 0.46f)
        }
        Rail.GRID -> {
            bar(0.16f, 0.16f, 0.30f, 0.30f)
            bar(0.54f, 0.16f, 0.30f, 0.30f)
            bar(0.16f, 0.54f, 0.30f, 0.30f)
            bar(0.54f, 0.54f, 0.30f, 0.30f)
        }
        Rail.SWAP_PANE -> {
            val stroke = s * 0.09f
            // Top right-pointing arrow
            drawLine(tint, Offset(s * 0.18f, s * 0.34f), Offset(s * 0.80f, s * 0.34f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(s * 0.62f, s * 0.18f), Offset(s * 0.82f, s * 0.34f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(s * 0.62f, s * 0.50f), Offset(s * 0.82f, s * 0.34f), stroke, StrokeCap.Round)
            // Bottom left-pointing arrow
            drawLine(tint, Offset(s * 0.82f, s * 0.66f), Offset(s * 0.20f, s * 0.66f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(s * 0.38f, s * 0.50f), Offset(s * 0.18f, s * 0.66f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(s * 0.38f, s * 0.82f), Offset(s * 0.18f, s * 0.66f), stroke, StrokeCap.Round)
        }
        Rail.EXPAND_PANE -> {
            val stroke = s * 0.095f
            // Top-right outward expand arrow (↗)
            drawLine(tint, Offset(s * 0.56f, s * 0.44f), Offset(s * 0.80f, s * 0.20f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(s * 0.56f, s * 0.20f), Offset(s * 0.80f, s * 0.20f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(s * 0.80f, s * 0.20f), Offset(s * 0.80f, s * 0.44f), stroke, StrokeCap.Round)
            // Bottom-left outward expand arrow (↙)
            drawLine(tint, Offset(s * 0.44f, s * 0.56f), Offset(s * 0.20f, s * 0.80f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(s * 0.20f, s * 0.56f), Offset(s * 0.20f, s * 0.80f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(s * 0.20f, s * 0.80f), Offset(s * 0.44f, s * 0.80f), stroke, StrokeCap.Round)
        }
        Rail.CLOSE_PANE -> {
            val stroke = s * 0.10f
            drawLine(tint, Offset(s * 0.24f, s * 0.24f), Offset(s * 0.76f, s * 0.76f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(s * 0.76f, s * 0.24f), Offset(s * 0.24f, s * 0.76f), stroke, StrokeCap.Round)
        }
        Rail.MAP -> {
            // Crisp navigation compass arrow on rounded map badge (unmistakable vs Photo Gallery).
            drawRoundRect(
                Color(0xFF1E8E5A), Offset(0.10f * s, 0.10f * s), Size(0.80f * s, 0.80f * s),
                CornerRadius(0.22f * s),
            )
            drawPath(
                Path().apply {
                    moveTo(0.50f * s, 0.20f * s)
                    lineTo(0.75f * s, 0.76f * s)
                    lineTo(0.50f * s, 0.62f * s)
                    lineTo(0.25f * s, 0.76f * s)
                    close()
                },
                Color.White,
            )
        }
        Rail.YOUTUBE -> {
            drawRoundRect(
                Color(0xFFD93B2B), Offset(0.06f * s, 0.24f * s), Size(0.88f * s, 0.52f * s),
                CornerRadius(0.16f * s),
            )
            drawPath(
                Path().apply {
                    moveTo(0.42f * s, 0.38f * s)
                    lineTo(0.64f * s, 0.50f * s)
                    lineTo(0.42f * s, 0.62f * s)
                    close()
                },
                Color.White,
            )
        }
        Rail.CHROME -> {
            val wedges = listOf(Color(0xFFE04A3F), Color(0xFFF2C94C), Color(0xFF3FA84E))
            val r = 0.40f * s
            wedges.forEachIndexed { i, color ->
                drawArc(
                    color, -90f + i * 120f, 120f, false,
                    topLeft = Offset(s / 2 - r, s / 2 - r), size = Size(r * 2, r * 2),
                    style = Stroke(s * 0.20f),
                )
            }
            drawCircle(Color(0xFF2F6FD0), 0.17f * s, Offset(s / 2, s / 2))
        }
        Rail.RADIO -> radioGlyph(tint, cutoutColor)
        Rail.VOLUME_UP, Rail.VOLUME_DOWN -> {
            drawPath(
                Path().apply {
                    moveTo(0.16f * s, 0.36f * s)
                    lineTo(0.34f * s, 0.36f * s)
                    lineTo(0.54f * s, 0.16f * s)
                    lineTo(0.54f * s, 0.84f * s)
                    lineTo(0.34f * s, 0.64f * s)
                    lineTo(0.16f * s, 0.64f * s)
                    close()
                },
                tint,
            )
            drawLine(tint, Offset(0.64f * s, 0.5f * s), Offset(0.86f * s, 0.5f * s), s * 0.10f)
            if (item == Rail.VOLUME_UP) {
                drawLine(tint, Offset(0.75f * s, 0.39f * s), Offset(0.75f * s, 0.61f * s), s * 0.10f)
            }
        }
    }
}

internal fun DrawScope.radioGlyph(tint: Color, cutoutColor: Color = Home.navy) {
    val s = size.minDimension
    drawRoundRect(tint, Offset(0.12f * s, 0.30f * s), Size(0.76f * s, 0.52f * s), CornerRadius(0.10f * s))
    drawLine(tint, Offset(0.24f * s, 0.32f * s), Offset(0.62f * s, 0.05f * s), s * 0.09f)
    drawCircle(cutoutColor, 0.14f * s, Offset(0.31f * s, 0.62f * s))
    drawCircle(tint, 0.05f * s, Offset(0.31f * s, 0.62f * s))
    drawRoundRect(
        cutoutColor, Offset(0.49f * s, 0.38f * s), Size(0.33f * s, 0.20f * s), CornerRadius(0.04f * s),
    )
}

internal fun DrawScope.musicTileGlyph() {
    val s = size.minDimension
    drawCircle(Color(0xFFE0245E), 0.47f * s, Offset(size.width / 2, size.height / 2))
    drawRoundRect(
        Color.White, Offset(0.56f * s, 0.22f * s), Size(0.07f * s, 0.36f * s), CornerRadius(2f),
    )
    drawRoundRect(
        Color.White, Offset(0.41f * s, 0.22f * s), Size(0.22f * s, 0.07f * s), CornerRadius(2f),
    )
    drawCircle(Color.White, 0.10f * s, Offset(0.48f * s, 0.63f * s))
}

internal fun DrawScope.ring(radius: Float, stroke: Float, color: Color) =
    drawCircle(
        color, radius * size.minDimension,
        Offset(size.width / 2, size.height / 2), style = Stroke(stroke),
    )

internal fun DrawScope.arc(radius: Float, start: Float, sweep: Float, stroke: Float, color: Color) {
    val r = radius * size.minDimension
    drawArc(
        color, start, sweep, false,
        topLeft = Offset(size.width / 2 - r, size.height / 2 - r), size = Size(r * 2, r * 2),
        style = Stroke(stroke),
    )
}

internal fun DrawScope.chevron(right: Boolean, color: Color) {
    val w = size.width
    val h = size.height
    val path = Path().apply {
        if (right) {
            moveTo(w * 0.30f, h * 0.15f); lineTo(w * 0.72f, h * 0.5f); lineTo(w * 0.30f, h * 0.85f)
        } else {
            moveTo(w * 0.70f, h * 0.15f); lineTo(w * 0.28f, h * 0.5f); lineTo(w * 0.70f, h * 0.85f)
        }
    }
    drawPath(path, color, style = Stroke(w * 0.18f))
}

internal fun DrawScope.signalGlyph(color: Color) {
    val w = size.width
    val h = size.height
    for (i in 0 until 4) {
        val bw = w * 0.16f
        val bh = h * (0.35f + i * 0.22f)
        drawRoundRect(
            if (i < 2) color else color.copy(alpha = 0.35f),
            Offset(i * w * 0.27f, h - bh), Size(bw, bh), CornerRadius(bw / 2),
        )
    }
}

internal fun DrawScope.wifiGlyph(color: Color) {
    val r = size.width * 0.46f
    for (i in 0 until 3) {
        val k = 1f - i * 0.28f
        drawArc(
            color, 200f, 140f, false,
            topLeft = Offset(size.width / 2 - r * k, size.height - r * 1.6f * k),
            size = Size(r * 2 * k, r * 2 * k),
            style = Stroke(size.minDimension * 0.10f),
        )
    }
    drawCircle(color, size.minDimension * 0.08f, Offset(size.width / 2, size.height * 0.88f))
}

internal fun DrawScope.parkingGlyph(color: Color) {
    ring(0.44f, size.minDimension * 0.09f, color)
    drawRoundRect(
        color, Offset(size.width * 0.40f, size.height * 0.26f),
        Size(size.width * 0.10f, size.height * 0.48f), CornerRadius(2f),
    )
    arc(0.20f, 250f, 220f, size.minDimension * 0.09f, color)
    drawRoundRect(
        color, Offset(size.width * 0.44f, size.height * 0.26f),
        Size(size.width * 0.20f, size.height * 0.10f), CornerRadius(2f),
    )
    drawRoundRect(
        color, Offset(size.width * 0.44f, size.height * 0.45f),
        Size(size.width * 0.20f, size.height * 0.10f), CornerRadius(2f),
    )
}

/**
 * Top-down automotive door ajar telltale (`b6 & 0x0F` from VF3 CAN) that clearly distinguishes
 * left door open (`doorMask & 0x05`) vs right door open (`doorMask & 0x0A`) vs both open.
 */
internal fun DrawScope.doorGlyph(
    doorMask: Int,
    idleColor: Color,
    alertColor: Color,
    cutoutColor: Color = Home.navy,
) {
    val leftOpen = (doorMask and 0x05) != 0
    val rightOpen = (doorMask and 0x0A) != 0
    val anyOpen = leftOpen || rightOpen
    val bodyColor = if (anyOpen) alertColor.copy(alpha = 0.88f) else idleColor
    val w = size.width
    val h = size.height
    val stroke = size.minDimension * 0.085f

    // Top-down car body silhouette (nose at top)
    val bodyL = w * 0.30f
    val bodyR = w * 0.70f
    val bodyTop = h * 0.10f
    val bodyH = h * 0.80f
    drawRoundRect(
        bodyColor,
        Offset(bodyL, bodyTop),
        Size(bodyR - bodyL, bodyH),
        CornerRadius(w * 0.14f, w * 0.14f),
    )
    // Front windshield & rear glass cutouts for instant top-down orientation
    drawRoundRect(
        cutoutColor,
        Offset(w * 0.36f, h * 0.24f),
        Size(w * 0.28f, h * 0.14f),
        CornerRadius(2f, 2f),
    )
    drawRoundRect(
        cutoutColor,
        Offset(w * 0.37f, h * 0.66f),
        Size(w * 0.26f, h * 0.11f),
        CornerRadius(2f, 2f),
    )

    // Left door wing (swung outward to the left in bright red when open)
    if (leftOpen) {
        val leftDoor = Path().apply {
            moveTo(bodyL, h * 0.34f)
            lineTo(w * 0.05f, h * 0.56f)
            lineTo(w * 0.12f, h * 0.64f)
            lineTo(bodyL, h * 0.49f)
            close()
        }
        drawPath(leftDoor, alertColor)
        drawLine(alertColor, Offset(bodyL, h * 0.34f), Offset(w * 0.06f, h * 0.57f), stroke, StrokeCap.Round)
    } else {
        drawLine(idleColor.copy(alpha = 0.55f), Offset(bodyL - stroke * 0.5f, h * 0.35f), Offset(bodyL - stroke * 0.5f, h * 0.58f), stroke * 0.55f, StrokeCap.Round)
    }

    // Right door wing (swung outward to the right in bright red when open)
    if (rightOpen) {
        val rightDoor = Path().apply {
            moveTo(bodyR, h * 0.34f)
            lineTo(w * 0.95f, h * 0.56f)
            lineTo(w * 0.88f, h * 0.64f)
            lineTo(bodyR, h * 0.49f)
            close()
        }
        drawPath(rightDoor, alertColor)
        drawLine(alertColor, Offset(bodyR, h * 0.34f), Offset(w * 0.94f, h * 0.57f), stroke, StrokeCap.Round)
    } else {
        drawLine(idleColor.copy(alpha = 0.55f), Offset(bodyR + stroke * 0.5f, h * 0.35f), Offset(bodyR + stroke * 0.5f, h * 0.58f), stroke * 0.55f, StrokeCap.Round)
    }
}

internal fun DrawScope.seatbeltGlyph(color: Color) = withTransform({
    translate(0f, size.height * 0.05f)
}) {
    drawCircle(color, size.minDimension * 0.14f, Offset(size.width * 0.50f, size.height * 0.20f))
    drawRoundRect(
        color, Offset(size.width * 0.34f, size.height * 0.38f),
        Size(size.width * 0.34f, size.height * 0.42f), CornerRadius(6f),
    )
    drawLine(
        color, Offset(size.width * 0.34f, size.height * 0.40f),
        Offset(size.width * 0.72f, size.height * 0.82f), size.minDimension * 0.10f,
    )
}

internal fun DrawScope.fanGlyph(color: Color) = withTransform({
    translate(0f, size.minDimension * 0.06f)
}) {
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val s = size.minDimension
    drawCircle(color, s * 0.10f, Offset(cx, cy))
    for (i in 0 until 3) {
        val a = Math.toRadians(-90.0 + i * 120.0)
        drawCircle(
            color, s * 0.13f,
            Offset(cx + (Math.cos(a) * 0.24 * s).toFloat(), cy + (Math.sin(a) * 0.24 * s).toFloat()),
        )
    }
}

internal fun DrawScope.snowGlyph(color: Color) {
    val cx = size.width / 2
    val cy = size.height / 2
    val r = size.minDimension * 0.40f
    drawCircle(color, size.minDimension * 0.46f, Offset(cx, cy), style = Stroke(size.minDimension * 0.06f))
    for (i in 0 until 3) {
        val a = Math.toRadians(i * 60.0)
        drawLine(
            color,
            Offset(cx - (Math.cos(a) * r).toFloat(), cy - (Math.sin(a) * r).toFloat()),
            Offset(cx + (Math.cos(a) * r).toFloat(), cy + (Math.sin(a) * r).toFloat()),
            size.minDimension * 0.08f,
        )
    }
}

internal fun DrawScope.batteryGlyph(outline: Color, fill: Color, levelPercent: Int? = null) {
    val bodyW = size.width * 0.86f
    val bodyH = size.height * 0.80f
    val strokeW = size.height * 0.08f
    drawRoundRect(
        outline, Offset(0f, size.height * 0.10f), Size(bodyW, bodyH),
        CornerRadius(3f), style = Stroke(strokeW),
    )
    val frac = (levelPercent?.coerceIn(0, 100)?.div(100f)) ?: 0.65f
    val maxFillW = bodyW - strokeW * 2.2f
    val fillW = (maxFillW * frac).coerceAtLeast(if ((levelPercent ?: 1) > 0) strokeW else 0f)
    if (fillW > 0f) {
        drawRoundRect(
            fill,
            Offset(strokeW * 1.1f, size.height * 0.20f),
            Size(fillW, size.height * 0.60f),
            CornerRadius(2f),
        )
    }
    drawRoundRect(
        outline, Offset(size.width * 0.89f, size.height * 0.36f),
        Size(size.width * 0.11f, size.height * 0.28f), CornerRadius(2f),
    )
}

/** ISO 2575 turn indicator arrow (left or right). */
internal fun DrawScope.turnSignalGlyph(right: Boolean, color: Color) {
    val w = size.width
    val h = size.height
    val path = Path().apply {
        if (right) {
            moveTo(w * 0.12f, h * 0.34f)
            lineTo(w * 0.50f, h * 0.34f)
            lineTo(w * 0.50f, h * 0.14f)
            lineTo(w * 0.90f, h * 0.50f)
            lineTo(w * 0.50f, h * 0.86f)
            lineTo(w * 0.50f, h * 0.66f)
            lineTo(w * 0.12f, h * 0.66f)
            close()
        } else {
            moveTo(w * 0.88f, h * 0.34f)
            lineTo(w * 0.50f, h * 0.34f)
            lineTo(w * 0.50f, h * 0.14f)
            lineTo(w * 0.10f, h * 0.50f)
            lineTo(w * 0.50f, h * 0.86f)
            lineTo(w * 0.50f, h * 0.66f)
            lineTo(w * 0.88f, h * 0.66f)
            close()
        }
    }
    drawPath(path, color)
}

/** ISO 2575 high-beam headlamp telltale (D-shaped lamp + 4 horizontal rays). */
internal fun DrawScope.highBeamGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = size.minDimension * 0.085f
    // D-shaped headlamp housing on right
    drawArc(
        color, -90f, 180f, false,
        topLeft = Offset(w * 0.42f, h * 0.22f),
        size = Size(w * 0.48f, h * 0.56f),
        style = Stroke(stroke, cap = StrokeCap.Round),
    )
    drawLine(color, Offset(w * 0.66f, h * 0.22f), Offset(w * 0.52f, h * 0.22f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.66f, h * 0.78f), Offset(w * 0.52f, h * 0.78f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.52f, h * 0.22f), Offset(w * 0.52f, h * 0.78f), stroke, StrokeCap.Round)
    // 4 straight horizontal rays to the left
    for (i in 0 until 4) {
        val y = h * (0.26f + i * 0.16f)
        drawLine(color, Offset(w * 0.10f, y), Offset(w * 0.40f, y), stroke, StrokeCap.Round)
    }
}

/** ISO 2575 low-beam headlamp telltale (D-shaped lamp + 3 downward angled rays). */
internal fun DrawScope.lowBeamGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = size.minDimension * 0.085f
    drawArc(
        color, -90f, 180f, false,
        topLeft = Offset(w * 0.42f, h * 0.22f),
        size = Size(w * 0.48f, h * 0.56f),
        style = Stroke(stroke, cap = StrokeCap.Round),
    )
    drawLine(color, Offset(w * 0.66f, h * 0.22f), Offset(w * 0.52f, h * 0.22f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.66f, h * 0.78f), Offset(w * 0.52f, h * 0.78f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.52f, h * 0.22f), Offset(w * 0.52f, h * 0.78f), stroke, StrokeCap.Round)
    for (i in 0 until 3) {
        val y = h * (0.30f + i * 0.19f)
        drawLine(color, Offset(w * 0.40f, y), Offset(w * 0.12f, y + h * 0.14f), stroke, StrokeCap.Round)
    }
}

/** ISO 2575 front fog lamp telltale (D-lamp + angled rays crossed by vertical wavy fog line). */
internal fun DrawScope.fogLightGlyph(color: Color) {
    lowBeamGlyph(color)
    val w = size.width
    val h = size.height
    val stroke = size.minDimension * 0.075f
    val wave = Path().apply {
        moveTo(w * 0.28f, h * 0.20f)
        cubicTo(w * 0.18f, h * 0.36f, w * 0.36f, h * 0.52f, w * 0.24f, h * 0.68f)
        cubicTo(w * 0.18f, h * 0.76f, w * 0.26f, h * 0.84f, w * 0.30f, h * 0.88f)
    }
    drawPath(wave, color, style = Stroke(stroke, cap = StrokeCap.Round))
}

/** ISO 2575 open tailgate / trunk warning telltale (side car silhouette with raised rear hatch). */
internal fun DrawScope.trunkOpenGlyph(color: Color, cutoutColor: Color = Home.navy) {
    val w = size.width
    val h = size.height
    val stroke = size.minDimension * 0.085f
    // Lower body
    drawRoundRect(
        color,
        Offset(w * 0.12f, h * 0.48f),
        Size(w * 0.74f, h * 0.26f),
        CornerRadius(4f),
    )
    // Cabin roof (front-left)
    val roof = Path().apply {
        moveTo(w * 0.22f, h * 0.48f)
        lineTo(w * 0.34f, h * 0.28f)
        lineTo(w * 0.66f, h * 0.28f)
        lineTo(w * 0.68f, h * 0.48f)
        close()
    }
    drawPath(roof, color)
    // Raised rear hatch line
    drawLine(color, Offset(w * 0.66f, h * 0.28f), Offset(w * 0.90f, h * 0.14f), stroke, StrokeCap.Round)
    // Wheels
    drawCircle(cutoutColor, size.minDimension * 0.11f, Offset(w * 0.30f, h * 0.76f))
    drawCircle(cutoutColor, size.minDimension * 0.11f, Offset(w * 0.70f, h * 0.76f))
    drawCircle(color, size.minDimension * 0.08f, Offset(w * 0.30f, h * 0.76f))
    drawCircle(color, size.minDimension * 0.08f, Offset(w * 0.70f, h * 0.76f))
}

/**
 * VinFast VF3 7-step climate temperature dial (`b9` in `TMAS_T500_VF3_ODO_v1_5.apk`):
 * 1..3 = Cool Lv3..Lv1 (ice blue), 4 = Normal (neutral), 5..7 = Hot Lv1..Lv3 (warm red/amber).
 */
internal fun DrawScope.climateTempLevelGlyph(
    level: Int?,
    fallbackColor: Color,
    isNight: Boolean = true,
) {
    val tint = if (isNight) {
        when (level) {
            1 -> Color(0xFF38BDF8)
            2 -> Color(0xFF60A5FA)
            3 -> Color(0xFF93C5FD)
            4 -> fallbackColor
            5 -> Color(0xFFFBBF24)
            6 -> Color(0xFFFB923C)
            7 -> Home.red
            else -> fallbackColor
        }
    } else {
        when (level) {
            1 -> Color(0xFF0369A1)
            2 -> Color(0xFF1D4ED8)
            3 -> Color(0xFF2563EB)
            4 -> fallbackColor
            5 -> Color(0xFFB45309)
            6 -> Color(0xFFC2410C)
            7 -> Color(0xFFC81E2B)
            else -> fallbackColor
        }
    }
    val cx = size.width * 0.5f
    val cy = size.height * 0.42f
    val r = size.minDimension * 0.26f
    val stroke = size.minDimension * 0.07f
    if (level == null || level <= 3) {
        // Snowflake for cool / default
        for (i in 0 until 3) {
            val a = Math.toRadians(i * 60.0)
            drawLine(
                tint,
                Offset(cx - (Math.cos(a) * r).toFloat(), cy - (Math.sin(a) * r).toFloat()),
                Offset(cx + (Math.cos(a) * r).toFloat(), cy + (Math.sin(a) * r).toFloat()),
                stroke, StrokeCap.Round,
            )
        }
    } else if (level == 4) {
        // Neutral circle indicator
        drawCircle(tint, r * 0.78f, Offset(cx, cy), style = Stroke(stroke))
        drawCircle(tint, r * 0.25f, Offset(cx, cy))
    } else {
        // Sun/heat rays for warm levels 5..7
        drawCircle(tint, r * 0.48f, Offset(cx, cy))
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            drawLine(
                tint,
                Offset(cx + (Math.cos(a) * r * 0.68f).toFloat(), cy + (Math.sin(a) * r * 0.68f).toFloat()),
                Offset(cx + (Math.cos(a) * r * 1.05f).toFloat(), cy + (Math.sin(a) * r * 1.05f).toFloat()),
                stroke * 0.85f, StrokeCap.Round,
            )
        }
    }
    // 3 intensity dots at bottom (shows Lv1 / Lv2 / Lv3 strength cleanly at a glance)
    val bars = when (level) {
        1, 7 -> 3
        2, 6 -> 2
        3, 5 -> 1
        else -> 0
    }
    if (bars > 0) {
        val dotY = size.height * 0.86f
        val dotR = size.minDimension * 0.065f
        val spacing = size.width * 0.24f
        val startX = cx - spacing
        for (i in 0 until 3) {
            drawCircle(
                if (i < bars) tint else tint.copy(alpha = 0.25f),
                dotR,
                Offset(startX + i * spacing, dotY),
            )
        }
    }
}

/**
 * EV battery energy bar (0..100% SOC) for the cluster strip below the gear indicator.
 * Replaces the previous `b15` center-zero bar because `b15` in `TMAS_T500_VF3_ODO_v1_5.apk`
 * (`glineLimitPower`) reports 100% power limit at standstill, which falsely painted full red.
 */
internal fun DrawScope.batteryEnergyBarGlyph(
    batteryPercent: Int?,
    greenColor: Color,
    trackColor: Color,
    amberColor: Color = Color(0xFFF59E0B),
    dangerColor: Color = Home.red,
    tickColor: Color = Color.White.copy(alpha = 0.22f),
) {
    val w = size.width
    val h = size.height
    val radius = CornerRadius(h / 2f, h / 2f)
    drawRoundRect(trackColor, Offset.Zero, Size(w, h), radius)
    if (batteryPercent != null) {
        val clamped = batteryPercent.coerceIn(0, 100)
        val fillW = w * (clamped / 100f)
        if (fillW > 0f) {
            val fillColor = when {
                clamped <= 20 -> dangerColor
                clamped <= 35 -> amberColor
                else -> greenColor
            }
            drawRoundRect(fillColor, Offset.Zero, Size(fillW, h), radius)
        }
    }
    // Subtle 25% / 50% / 75% scale ticks
    for (q in 1..3) {
        drawRect(tickColor, Offset(w * (q * 0.25f) - 0.5f, 0f), Size(1f, h))
    }
}

internal fun DrawScope.thermoGlyph(color: Color) {
    drawRoundRect(
        color, Offset(size.width * 0.42f, size.height * 0.06f),
        Size(size.width * 0.16f, size.height * 0.62f), CornerRadius(6f),
    )
    drawCircle(color, size.minDimension * 0.17f, Offset(size.width * 0.50f, size.height * 0.80f))
}

internal fun DrawScope.dropGlyph(color: Color) {
    drawCircle(color, size.minDimension * 0.26f, Offset(size.width * 0.5f, size.height * 0.66f))
    drawPath(
        Path().apply {
            moveTo(size.width * 0.24f, size.height * 0.62f)
            lineTo(size.width * 0.50f, size.height * 0.10f)
            lineTo(size.width * 0.76f, size.height * 0.62f)
            close()
        },
        color,
    )
}

internal fun DrawScope.windGlyph(color: Color) {
    for (i in 0 until 3) {
        val y = size.height * (0.28f + i * 0.22f)
        val x = size.width * (0.50f + i * 0.10f)
        drawLine(
            color, Offset(size.width * 0.10f, y), Offset(x + size.width * 0.12f, y), size.height * 0.10f,
        )
        drawArc(
            color, 270f, 180f, false,
            topLeft = Offset(x, y - size.height * 0.14f),
            size = Size(size.height * 0.28f, size.height * 0.28f),
            style = Stroke(size.height * 0.10f),
        )
    }
}

internal fun DrawScope.sunCloudGlyph(sun: Color, cloud: Color) {
    drawCircle(sun, size.minDimension * 0.26f, Offset(size.width * 0.34f, size.height * 0.34f))
    drawRoundRect(
        cloud, Offset(size.width * 0.18f, size.height * 0.52f),
        Size(size.width * 0.72f, size.height * 0.34f), CornerRadius(size.height * 0.17f),
    )
}

internal fun DrawScope.prevGlyph(color: Color) {
    drawRoundRect(
        color, Offset(0f, size.height * 0.10f), Size(size.width * 0.12f, size.height * 0.80f), CornerRadius(2f),
    )
    drawPath(
        Path().apply {
            moveTo(size.width * 0.92f, size.height * 0.10f)
            lineTo(size.width * 0.20f, size.height * 0.50f)
            lineTo(size.width * 0.92f, size.height * 0.90f)
            close()
        },
        color,
    )
}

internal fun DrawScope.playGlyph(color: Color) {
    drawPath(
        Path().apply {
            moveTo(size.width * 0.24f, size.height * 0.08f)
            lineTo(size.width * 0.86f, size.height * 0.50f)
            lineTo(size.width * 0.24f, size.height * 0.92f)
            close()
        },
        color,
    )
}

internal fun DrawScope.pauseGlyph(color: Color) {
    val barW = size.width * 0.24f
    val barH = size.height * 0.78f
    val top = size.height * 0.11f
    drawRoundRect(color, Offset(size.width * 0.20f, top), Size(barW, barH), CornerRadius(3f))
    drawRoundRect(color, Offset(size.width * 0.56f, top), Size(barW, barH), CornerRadius(3f))
}

internal fun DrawScope.nextGlyph(color: Color) {
    drawRoundRect(
        color, Offset(size.width * 0.88f, size.height * 0.10f),
        Size(size.width * 0.12f, size.height * 0.80f), CornerRadius(2f),
    )
    drawPath(
        Path().apply {
            moveTo(size.width * 0.08f, size.height * 0.10f)
            lineTo(size.width * 0.80f, size.height * 0.50f)
            lineTo(size.width * 0.08f, size.height * 0.90f)
            close()
        },
        color,
    )
}

/** Crisp automotive notification bell glyph for the StatusStrip Activity Center trigger. */
internal fun DrawScope.bellGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = size.minDimension * 0.09f
    // Top hanger knob
    drawCircle(color, size.minDimension * 0.08f, Offset(w * 0.50f, h * 0.14f))
    // Bell dome body
    val dome = Path().apply {
        moveTo(w * 0.24f, h * 0.68f)
        cubicTo(w * 0.24f, h * 0.30f, w * 0.34f, h * 0.20f, w * 0.50f, h * 0.20f)
        cubicTo(w * 0.66f, h * 0.20f, w * 0.76f, h * 0.30f, w * 0.76f, h * 0.68f)
        lineTo(w * 0.84f, h * 0.74f)
        lineTo(w * 0.16f, h * 0.74f)
        close()
    }
    drawPath(dome, color)
    // Clapper arc at bottom
    drawLine(color, Offset(w * 0.42f, h * 0.84f), Offset(w * 0.58f, h * 0.84f), stroke, StrokeCap.Round)
}

/** Crisp close / dismiss cross (`×`) glyph. */
internal fun DrawScope.closeCrossGlyph(color: Color) {
    val s = size.minDimension
    val stroke = s * 0.11f
    drawLine(color, Offset(s * 0.26f, s * 0.26f), Offset(s * 0.74f, s * 0.74f), stroke, StrokeCap.Round)
    drawLine(color, Offset(s * 0.74f, s * 0.26f), Offset(s * 0.26f, s * 0.74f), stroke, StrokeCap.Round)
}

/** Camera frame glyph for Quick Screenshot button. */
internal fun DrawScope.screenshotGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = size.minDimension * 0.09f
    drawRoundRect(
        color,
        Offset(w * 0.12f, h * 0.24f),
        Size(w * 0.76f, h * 0.56f),
        CornerRadius(w * 0.12f),
        style = Stroke(stroke),
    )
    drawRoundRect(
        color,
        Offset(w * 0.36f, h * 0.14f),
        Size(w * 0.28f, h * 0.10f),
        CornerRadius(w * 0.05f),
    )
    drawCircle(color, size.minDimension * 0.15f, Offset(w * 0.50f, h * 0.52f), style = Stroke(stroke))
}

/** Record / Stop glyph for Quick Screen Record button. */
internal fun DrawScope.recordGlyph(color: Color, recording: Boolean) {
    val s = size.minDimension
    val stroke = s * 0.085f
    drawCircle(color, s * 0.42f, Offset(size.width / 2f, size.height / 2f), style = Stroke(stroke))
    if (recording) {
        val side = s * 0.34f
        drawRoundRect(
            color,
            Offset((size.width - side) / 2f, (size.height - side) / 2f),
            Size(side, side),
            CornerRadius(s * 0.06f),
        )
    } else {
        drawCircle(color, s * 0.22f, Offset(size.width / 2f, size.height / 2f))
    }
}

/** Compact top-down car silhouette with 4 color-coded wheel blocks for the TPMS widget. */
internal fun DrawScope.tpmsCarGlyph(
    bodyColor: Color,
    glassColor: Color,
    flColor: Color,
    frColor: Color,
    rlColor: Color,
    rrColor: Color,
) {
    val w = size.width
    val h = size.height
    // 4 wheels at corners
    val wheelW = w * 0.14f
    val wheelH = h * 0.19f
    val wheelR = CornerRadius(wheelW * 0.45f)
    drawRoundRect(flColor, Offset(w * 0.06f, h * 0.17f), Size(wheelW, wheelH), wheelR)
    drawRoundRect(frColor, Offset(w * 0.80f, h * 0.17f), Size(wheelW, wheelH), wheelR)
    drawRoundRect(rlColor, Offset(w * 0.06f, h * 0.64f), Size(wheelW, wheelH), wheelR)
    drawRoundRect(rrColor, Offset(w * 0.80f, h * 0.64f), Size(wheelW, wheelH), wheelR)

    // Car body shell
    drawRoundRect(
        bodyColor,
        Offset(w * 0.22f, h * 0.06f),
        Size(w * 0.56f, h * 0.88f),
        CornerRadius(w * 0.22f),
    )
    // Windshield & rear window cutouts
    drawRoundRect(
        glassColor,
        Offset(w * 0.30f, h * 0.21f),
        Size(w * 0.40f, h * 0.16f),
        CornerRadius(w * 0.08f),
    )
    drawRoundRect(
        glassColor,
        Offset(w * 0.31f, h * 0.65f),
        Size(w * 0.38f, h * 0.13f),
        CornerRadius(w * 0.06f),
    )
}
