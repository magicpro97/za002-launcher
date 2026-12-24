package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.AUTOCAN_PACKAGE
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.di.applicationLog
import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-local bridge carrying vehicle values scraped by [CanAccessibilityService] from AutoCan
 * or SystemUI surfaces on firmware builds where `XZM_VF3_Decoder` never pushes AIDL `AIR` frames.
 * One Hilt `@Singleton`: the service publishes into it, [CarSignals] reads it.
 */
@Singleton
class CanAccessibilityBridge @Inject constructor() {
    private val _climate = MutableStateFlow<ClimateState?>(null)
    val climate: StateFlow<ClimateState?> = _climate.asStateFlow()

    private val _battery = MutableStateFlow<Int?>(null)
    val battery: StateFlow<Int?> = _battery.asStateFlow()

    fun publish(climate: ClimateState?, battery: Int?) {
        if (climate != null && !climate.isEmpty()) _climate.value = climate
        if (battery != null && battery in 0..100) _battery.value = battery
    }
}

internal data class AccessibilityCanReading(
    val climate: ClimateState?,
    val battery: Int?,
)

private val TEMP_REGEX = Regex("""(?i)\b(LO|HI|(?:1[5-9]|2[0-9]|3[0-2])(?:[.,][05])?)\s*(?:°\s*C?|℃)?\b""")
private val PERCENT_REGEX = Regex("""\b(100|[1-9]?[0-9])\s*%""")
private val FAN_REGEX = Regex("""(?i)(?:fan|wind|quạt|gió)\s*[:=]?\s*([0-7])\b""")

/**
 * Pure parser for text nodes collected from `com.hcn.autocan` (CanAirWindowDisp / CarInfo) or
 * `com.android.systemui` (NavigationBarView AC bar). Returns null fields whenever a reading is
 * ambiguous or absent so no value is ever fabricated.
 */
internal fun parseAccessibilityCan(texts: List<String>): AccessibilityCanReading {
    val clean = texts.map { it.trim() }.filter { it.isNotEmpty() }
    if (clean.isEmpty()) return AccessibilityCanReading(null, null)

    val temps = ArrayList<String>(2)
    var acOn: Boolean? = null
    var fanLevel: Int? = null
    var battery: Int? = null

    for (raw in clean) {
        val upper = raw.uppercase()
        when {
            upper == "A/C ON" || upper == "AC ON" || upper.contains("AIRCONDITION-READY") -> acOn = true
            upper == "A/C OFF" || upper == "AC OFF" -> acOn = false
        }
        if (fanLevel == null) {
            FAN_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { fanLevel = it }
        }
        if (battery == null && (upper.contains("BAT") || upper.contains("PIN") || upper.contains("SOC") || raw.endsWith("%"))) {
            PERCENT_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?.takeIf { it in 0..100 }
                ?.let { battery = it }
        }
        if (temps.size < 2 && (raw.contains('°') || raw.contains('℃') || upper == "LO" || upper == "HI" || raw.matches(Regex("""(?:1[5-9]|2[0-9]|3[0-2])[.,][05]""")))) {
            TEMP_REGEX.find(raw)?.groupValues?.getOrNull(1)?.let { token ->
                temps += token.uppercase().replace(',', '.')
            }
        }
    }

    val climate = ClimateState(
        acOn = acOn,
        leftTemp = temps.getOrNull(0),
        rightTemp = temps.getOrNull(1) ?: temps.getOrNull(0),
        fanLevel = fanLevel,
    ).takeUnless { it.isEmpty() }

    return AccessibilityCanReading(climate = climate, battery = battery)
}

/**
 * Opt-in AccessibilityService reading climate / battery text directly from `com.hcn.autocan` and
 * `com.android.systemui` when AutoCan's VF3 decoder (`13811`) does not emit AIDL `AIR` frames.
 * Throttled to >= 300 ms and strictly read-only so 8–10h/day operation costs negligible CPU.
 */
@AndroidEntryPoint
class CanAccessibilityService : AccessibilityService() {

    @Inject internal lateinit var bridge: CanAccessibilityBridge

    private var lastScanMs = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != AUTOCAN_PACKAGE && pkg != SYSTEMUI_PACKAGE) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastScanMs < MIN_SCAN_INTERVAL_MS) return
        lastScanMs = now

        val root = rootInActiveWindow ?: event.source ?: return
        val texts = ArrayList<String>(32)
        try {
            collectTexts(root, texts, maxNodes = 96)
        } finally {
            @Suppress("DEPRECATION")
            try { root.recycle() } catch (_: Throwable) {}
        }
        val reading = parseAccessibilityCan(texts)
        if (reading.climate != null || reading.battery != null) {
            bridge.publish(reading.climate, reading.battery)
            this.applicationLog().writeProbe(
                "can a11y pkg=$pkg climate=${reading.climate} bat=${reading.battery}",
            )
        }
    }

    override fun onInterrupt() = Unit

    private fun collectTexts(node: AccessibilityNodeInfo, out: MutableList<String>, maxNodes: Int) {
        if (out.size >= maxNodes) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { out += it }
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { out += it }
        val count = node.childCount
        for (i in 0 until count) {
            if (out.size >= maxNodes) return
            val child = node.getChild(i) ?: continue
            try {
                collectTexts(child, out, maxNodes)
            } finally {
                @Suppress("DEPRECATION")
                try { child.recycle() } catch (_: Throwable) {}
            }
        }
    }

    private companion object {
        const val SYSTEMUI_PACKAGE = "com.android.systemui"
        const val MIN_SCAN_INTERVAL_MS = 300L
    }
}
