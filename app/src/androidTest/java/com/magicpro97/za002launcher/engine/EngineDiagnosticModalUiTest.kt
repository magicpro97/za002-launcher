package com.magicpro97.za002launcher.engine

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.domain.engine.EngineStyle
import com.magicpro97.za002launcher.ui.EngineSettingsPanel
import com.magicpro97.za002launcher.ui.Za002Theme
import com.magicpro97.za002launcher.ui.rememberEngineForeground
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Actual modal/layout with synthetic UI state only; never invokes any real audio adapter. */
@RunWith(AndroidJUnit4::class)
class EngineDiagnosticModalUiTest {
    @Test fun approvedCardTargetsAndFooterStayVisibleAndParkOrFocusLossRemovesActions() {
        assumeTrue(BuildConfig.FAKE_SIGNALS && (Build.FINGERPRINT.startsWith("generic") ||
            Build.MODEL.contains("Emulator", ignoreCase = true) || Build.HARDWARE.contains("ranchu")))
        val test = InstrumentationRegistry.getInstrumentation()
        val metrics = test.targetContext.resources.displayMetrics
        assumeTrue(metrics.widthPixels == 1600 && metrics.heightPixels == 720 && metrics.density == 1f)
        val phase = mutableStateOf(DiagnosticPhase.READY)
        val parked = mutableStateOf(true)
        val dark = mutableStateOf(false)
        var losses = 0
        fun label(id: Int) = test.targetContext.getString(id)
        fun find(s: String, clickable: Boolean? = null): AccessibilityNodeInfo? {
            fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.text?.toString() == s && (clickable == null || node.isClickable == clickable)) return node
                for (i in 0 until node.childCount) walk(node.getChild(i) ?: continue)?.let { return it }
                return null
            }
            return test.uiAutomation.rootInActiveWindow?.let(::walk)
        }
        fun disclosedStart(): AccessibilityNodeInfo? {
            val title = label(R.string.engine_diagnostic_title)
            val warning = label(R.string.engine_diagnostic_focus_disclosure)
            fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                val description = node.contentDescription?.toString().orEmpty()
                if (node.isClickable && description.contains(title) && description.contains(warning)) return node
                for (i in 0 until node.childCount) walk(node.getChild(i) ?: continue)?.let { return it }
                return null
            }
            return test.uiAutomation.rootInActiveWindow?.let(::walk)
        }
        fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { Za002Theme(darkTheme = dark.value) {
                if (parked.value) Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                    val gate = rememberEngineForeground(true) { losses++; phase.value = DiagnosticPhase.UNAVAILABLE }
                    EngineSettingsPanel(false, false, "Chưa xác minh chân ga hoặc tải xe.", false,
                        "Chưa đủ bằng chứng về ưu tiên âm thanh.", EngineStyle.SPORT, 20, false, onDismiss = {},
                        diagnosticCard = DiagnosticCardState(if (gate.visible) phase.value else DiagnosticPhase.UNAVAILABLE),
                        diagnosticReadyPark = parked.value)
                }
            } } }
            test.waitForIdleSync()
            val start = bounds(requireNotNull(disclosedStart()))
            assertTrue(start.width() >= 313 && start.height() >= 75)
            val disclosure = bounds(requireNotNull(find(label(R.string.engine_diagnostic_focus_disclosure))))
            assertTrue(disclosure.height() >= 18 && disclosure.bottom <= 720)
            val footer = bounds(requireNotNull(find(label(R.string.engine_diagnostic_footer))))
            assertTrue(footer.height() >= 18 && footer.bottom <= 720)
            scenario.onActivity { dark.value = true; phase.value = DiagnosticPhase.RUNNING }
            test.waitForIdleSync()
            val stop = bounds(requireNotNull(find(label(R.string.engine_diagnostic_stop), true)))
            assertTrue(stop.width() >= 313 && stop.height() >= 75)
            assertNull(disclosedStart())
            assertNull(find(label(R.string.engine_diagnostic_focus_disclosure)))
            scenario.onActivity { phase.value = DiagnosticPhase.CONFIRM }
            test.waitForIdleSync()
            assertTrue(bounds(requireNotNull(find(label(R.string.engine_diagnostic_heard), true))).height() >= 75)
            assertTrue(bounds(requireNotNull(find(label(R.string.engine_diagnostic_unheard), true))).height() >= 75)
            scenario.moveToState(Lifecycle.State.STARTED)
            test.waitForIdleSync()
            scenario.moveToState(Lifecycle.State.RESUMED)
            test.waitForIdleSync()
            scenario.onActivity { assertTrue(losses > 0); phase.value = DiagnosticPhase.READY; parked.value = false }
            test.waitForIdleSync()
            assertNull(disclosedStart())
            assertNull(find(label(R.string.engine_diagnostic_heard), true))
        }
    }
}
