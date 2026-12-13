package com.hcn.autocan.sim

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hcn.autocan.service.Sim
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Control panel for the AutoCan stand-in. Every edit writes the shared [Sim] state and pushes it to
 * the launcher's registered callback at once; "Push" replays the current state. No XML.
 */
class SimActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SimScreen() } }
    }
}

@Composable
private fun SimScreen() {
    var acOn by remember { mutableStateOf(Sim.acOn) }
    var fan by remember { mutableIntStateOf(Sim.fan) }
    var windMode by remember { mutableIntStateOf(Sim.windMode) }
    var left by remember { mutableFloatStateOf(Sim.leftTemp) }
    var right by remember { mutableFloatStateOf(Sim.rightTemp) }

    fun apply() {
        Sim.acOn = acOn
        Sim.fan = fan
        Sim.windMode = windMode
        Sim.leftTemp = left
        Sim.rightTemp = right
        Sim.push()
    }

    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("AutoCan simulator", fontSize = 20.sp, fontWeight = FontWeight.Bold)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("AC power (powerFlag)", Modifier.weight(1f), fontSize = 16.sp)
            Switch(checked = acOn, onCheckedChange = { acOn = it; apply() })
        }

        LabeledSlider("Fan 1..7 (wind_level)", fan.toFloat(), 1f..7f, steps = 5, text = "$fan") {
            fan = it.roundToInt(); apply()
        }
        LabeledSlider("Gió 0..7 (windMode)", windMode.toFloat(), 0f..7f, steps = 6, text = "$windMode") {
            windMode = it.roundToInt(); apply()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            LabeledSlider("Temp L 16..32", left, 16f..32f, steps = 31, text = fmt(left), modifier = Modifier.weight(1f)) {
                left = half(it); apply()
            }
            LabeledSlider("Temp R 16..32", right, 16f..32f, steps = 31, text = fmt(right), modifier = Modifier.weight(1f)) {
                right = half(it); apply()
            }
        }

        Button(onClick = { apply() }, modifier = Modifier.fillMaxWidth()) { Text("Push") }

        Text(
            "Callback: ${if (Sim.callback != null) "registered" else "not registered"}",
            fontSize = 14.sp,
        )
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    text: String,
    modifier: Modifier = Modifier,
    onChange: (Float) -> Unit,
) {
    Column(modifier) {
        Text("$label = $text", fontSize = 16.sp)
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}

private fun fmt(v: Float): String = String.format(Locale.US, "%.1f", v)

/** Snap to the 0.5 °C step the vendor uses. */
private fun half(v: Float): Float = (v * 2f).roundToInt() / 2f
