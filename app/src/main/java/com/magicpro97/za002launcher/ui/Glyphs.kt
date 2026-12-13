package com.magicpro97.za002launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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

/** Any drawn glyph in its own box; a plain Box+Canvas without touch handling. */
@Composable
internal fun CarIcon(modifier: Modifier = Modifier, draw: DrawScope.() -> Unit) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) { draw() }
    }
}

internal fun DrawScope.glyph(item: Rail, tint: Color) {
    val s = size.minDimension
    fun bar(x: Float, y: Float, w: Float, h: Float, c: Color = tint) =
        drawRoundRect(c, Offset(x * s, y * s), Size(w * s, h * s), CornerRadius(w * s / 2))

    when (item) {
        Rail.SOUND -> {
            bar(0.18f, 0.42f, 0.10f, 0.22f)
            bar(0.36f, 0.24f, 0.10f, 0.40f)
            bar(0.54f, 0.32f, 0.10f, 0.24f)
            bar(0.72f, 0.18f, 0.10f, 0.46f)
        }
        Rail.SETTINGS -> {
            ring(0.28f, s * 0.11f, tint)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                drawLine(
                    tint,
                    Offset(s / 2 + (Math.cos(a) * 0.34 * s).toFloat(), s / 2 + (Math.sin(a) * 0.34 * s).toFloat()),
                    Offset(s / 2 + (Math.cos(a) * 0.44 * s).toFloat(), s / 2 + (Math.sin(a) * 0.44 * s).toFloat()),
                    s * 0.10f,
                )
            }
        }
        Rail.GRID -> {
            bar(0.16f, 0.16f, 0.30f, 0.30f)
            bar(0.54f, 0.16f, 0.30f, 0.30f)
            bar(0.16f, 0.54f, 0.30f, 0.30f)
            bar(0.54f, 0.54f, 0.30f, 0.30f)
        }
        Rail.MAP -> {
            drawRoundRect(
                Color(0xFF2E6F52), Offset(0.10f * s, 0.14f * s), Size(0.80f * s, 0.72f * s),
                CornerRadius(0.10f * s),
            )
            drawPath(
                Path().apply {
                    moveTo(0.20f * s, 0.72f * s)
                    lineTo(0.42f * s, 0.34f * s)
                    lineTo(0.62f * s, 0.72f * s)
                    close()
                },
                Color(0xFF9FD3AE),
            )
            drawCircle(Color(0xFFF2C94C), 0.05f * s, Offset(0.68f * s, 0.30f * s))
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
        Rail.RADIO -> radioGlyph(tint)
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

internal fun DrawScope.radioGlyph(tint: Color) {
    val s = size.minDimension
    drawRoundRect(tint, Offset(0.12f * s, 0.30f * s), Size(0.76f * s, 0.52f * s), CornerRadius(0.10f * s))
    drawLine(tint, Offset(0.24f * s, 0.32f * s), Offset(0.62f * s, 0.05f * s), s * 0.09f)
    drawCircle(Home.navy, 0.14f * s, Offset(0.31f * s, 0.62f * s))
    drawCircle(tint, 0.05f * s, Offset(0.31f * s, 0.62f * s))
    drawRoundRect(
        Home.navy, Offset(0.49f * s, 0.38f * s), Size(0.33f * s, 0.20f * s), CornerRadius(0.04f * s),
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

internal fun DrawScope.doorGlyph(color: Color) = withTransform({
    translate(size.width * 0.0625f, size.height * 0.10f)
}) {
    drawRoundRect(
        color, Offset(size.width * 0.14f, size.height * 0.30f),
        Size(size.width * 0.72f, size.height * 0.42f), CornerRadius(4f),
    )
    drawRoundRect(
        Home.navy, Offset(size.width * 0.22f, size.height * 0.36f),
        Size(size.width * 0.22f, size.height * 0.16f), CornerRadius(2f),
    )
    drawRoundRect(
        Home.navy, Offset(size.width * 0.52f, size.height * 0.36f),
        Size(size.width * 0.22f, size.height * 0.16f), CornerRadius(2f),
    )
    drawLine(
        color, Offset(size.width * 0.14f, size.height * 0.34f),
        Offset(size.width * 0.02f, size.height * 0.14f), size.minDimension * 0.09f,
    )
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

internal fun DrawScope.batteryGlyph(outline: Color, fill: Color) {
    drawRoundRect(
        outline, Offset(0f, size.height * 0.10f), Size(size.width * 0.88f, size.height * 0.80f),
        CornerRadius(3f), style = Stroke(size.height * 0.08f),
    )
    drawRoundRect(
        fill, Offset(size.width * 0.05f, size.height * 0.20f), Size(size.width * 0.60f, size.height * 0.60f),
        CornerRadius(2f),
    )
    drawRoundRect(
        outline, Offset(size.width * 0.90f, size.height * 0.38f),
        Size(size.width * 0.10f, size.height * 0.24f), CornerRadius(2f),
    )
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
