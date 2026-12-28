package com.magicpro97.za002launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.domain.update.UpdateHomeState

/** Same fixed target, static integer progress, no click semantics until real READY. */
@Composable
internal fun UpdateHomeIndicator(state: UpdateHomeState, percent: Int?, modifier: Modifier, onInstall: () -> Unit) {
    if (state == UpdateHomeState.HIDDEN || percent == null || percent !in 0..100) return
    val palette = LocalLauncherPalette.current
    val ready = state == UpdateHomeState.READY
    val tint = if (ready) palette.green else palette.info
    val label = when (state) {
        UpdateHomeState.READY -> stringResource(R.string.update_install_confirmation)
        UpdateHomeState.VERIFYING -> stringResource(R.string.update_verifying)
        else -> stringResource(R.string.update_progress, percent)
    }
    Box(modifier.clip(CircleShape)
        .then(if (ready) Modifier.clickable(role = Role.Button, onClick = onInstall) else Modifier)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(50.dp)) {
            val stroke = 4.dp.toPx()
            val bounds = Size(size.width - stroke, size.height - stroke)
            val origin = Offset(stroke / 2, stroke / 2)
            drawArc(palette.seam, 0f, 360f, false, topLeft = origin, size = bounds, style = Stroke(stroke))
            drawArc(tint, -90f, if (ready) 360f else percent * 3.6f, false,
                topLeft = origin, size = bounds, style = Stroke(stroke))
            if (ready) {
                val center = Offset(size.width / 2, size.height / 2)
                drawLine(tint, center - Offset(0f, 9.dp.toPx()), center + Offset(0f, 8.dp.toPx()), strokeWidth = 3.dp.toPx())
                drawLine(tint, center + Offset(-6.dp.toPx(), 2.dp.toPx()), center + Offset(0f, 8.dp.toPx()), strokeWidth = 3.dp.toPx())
                drawLine(tint, center + Offset(6.dp.toPx(), 2.dp.toPx()), center + Offset(0f, 8.dp.toPx()), strokeWidth = 3.dp.toPx())
            }
        }
        if (!ready) Text("$percent%", color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    }
}
