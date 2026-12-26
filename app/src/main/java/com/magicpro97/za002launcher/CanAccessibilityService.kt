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

    /** True when the reading is new, so the caller logs a change and not every scan. */
    fun publish(climate: ClimateState): Boolean {
        if (climate.isEmpty() || climate == _climate.value) return false
        _climate.value = climate
        return true
    }
}

private val TEMP_REGEX = Regex("""(?i)\b(LO|HI|(?:1[5-9]|2[0-9]|3[0-2])(?:[.,][05])?)\s*(?:°\s*C?|℃)?\b""")
private val FAN_REGEX = Regex("""(?i)(?:fan|wind|quạt|gió)\s*[:=]?\s*([0-7])\b""")

/**
 * Pure parser for text nodes collected from `com.hcn.autocan` (CanAirWindowDisp / CarInfo) or
 * `com.android.systemui` (NavigationBarView AC bar). Returns null fields whenever a reading is
 * ambiguous or absent so no value is ever fabricated. Never the battery: a "%" on screen can be anything,
 * this launcher's own tile included, and nothing says when it stops being true.
 */
internal fun parseAccessibilityCan(texts: List<String>): ClimateState? {
    val clean = texts.map { it.trim() }.filter { it.isNotEmpty() }
    if (clean.isEmpty()) return null

    val temps = ArrayList<String>(2)
    var acOn: Boolean? = null
    var fanLevel: Int? = null

    for (raw in clean) {
        val upper = raw.uppercase()
        when {
            upper == "A/C ON" || upper == "AC ON" || upper.contains("AIRCONDITION-READY") -> acOn = true
            upper == "A/C OFF" || upper == "AC OFF" -> acOn = false
        }
        if (fanLevel == null) {
            FAN_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { fanLevel = it }
        }
        if (temps.size < 2 && (raw.contains('°') || raw.contains('℃') || upper == "LO" || upper == "HI" || raw.matches(Regex("""(?:1[5-9]|2[0-9]|3[0-2])[.,][05]""")))) {
            TEMP_REGEX.find(raw)?.groupValues?.getOrNull(1)?.let { token ->
                temps += token.uppercase().replace(',', '.')
            }
        }
    }

    return ClimateState(
        acOn = acOn,
        leftTemp = temps.getOrNull(0),
        rightTemp = temps.getOrNull(1) ?: temps.getOrNull(0),
        fanLevel = fanLevel,
    ).takeUnless { it.isEmpty() }
}

/**
 * Opt-in AccessibilityService reading climate text directly from `com.hcn.autocan` and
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
        val climate = parseAccessibilityCan(texts) ?: return
        if (bridge.publish(climate)) this.applicationLog().writeProbe("can a11y pkg=$pkg climate=$climate")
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
