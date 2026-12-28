package com.magicpro97.za002launcher.logsync

import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.ui.DiagnosticLogSyncPanel
import com.magicpro97.za002launcher.ui.Za002Theme
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated fake-signals emulator fixture only; no provider, grant, vehicle or cloud operation. */
@RunWith(AndroidJUnit4::class)
class DiagnosticLogSyncUiTest {
    @Test fun parkedSettingsTargetsAndPausedRevokeRemainAccessibleInBothThemes() {
        assumeTrue(BuildConfig.FAKE_SIGNALS && (Build.FINGERPRINT.startsWith("generic") ||
            Build.MODEL.contains("Emulator", ignoreCase = true) || Build.HARDWARE.contains("ranchu")))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val automation = instrumentation.uiAutomation
        val density = context.resources.displayMetrics.density
        assumeTrue(context.resources.displayMetrics.widthPixels / density >= 1140)
        val state = mutableStateOf(DiagnosticSyncUi(pickerAvailable = true))
        val parked = mutableStateOf(true)
        val night = mutableStateOf(false)
        fun find(label: String): AccessibilityNodeInfo? {
            fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
                for (i in 0 until node.childCount) search(node.getChild(i) ?: continue)?.let { return it }
                return null
            }
            val deadline = SystemClock.elapsedRealtime() + 5000
            do {
                automation.rootInActiveWindow?.let(::search)?.let { return it }
                SystemClock.sleep(80)
            } while (SystemClock.elapsedRealtime() < deadline)
            return null
        }
        fun button(label: Int): AccessibilityNodeInfo {
            val node = requireNotNull(find(context.getString(label)))
            var candidate = node
            repeat(4) {
                if (candidate.isClickable || !candidate.isEnabled || candidate.parent == null) return candidate
                candidate = candidate.parent
            }
            return node
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { screen ->
                screen.setContent {
                    Za002Theme(darkTheme = night.value) {
                        DiagnosticLogSyncPanel(state.value, parked.value, {}, {}, {}, {})
                    }
                }
            }
            val enable = button(R.string.log_sync_enable)
            val bounds = Rect().also(enable::getBoundsInScreen)
            assertTrue("Approved primary target >=64dp", bounds.height() / density >= 63)
            assertTrue(enable.isEnabled)
            scenario.onActivity {
                night.value = true
                state.value = DiagnosticSyncUi(enabled = true, paused = true, hasDestination = true, pickerAvailable = true)
            }
            assertNotNull(find(context.getString(R.string.log_sync_paused)))
            assertTrue(button(R.string.log_sync_disable).isEnabled)
            scenario.onActivity { parked.value = false }
            // Accessibility state can update after composition; re-read once the window settles.
            instrumentation.waitForIdleSync()
            assertFalse(button(R.string.log_sync_reselect).isEnabled)
            scenario.onActivity {
                parked.value = true
                state.value = DiagnosticSyncUi(enabled = true, paused = true, hasDestination = true,
                    resumeAvailable = true, mutationUnconfirmed = true, pickerAvailable = false)
            }
            assertTrue(button(R.string.log_sync_resume).isEnabled)
            assertTrue(button(R.string.log_sync_disable).isEnabled)
            for (label in listOf(R.string.log_sync_resume, R.string.log_sync_disable)) {
                val target = Rect().also(button(label)::getBoundsInScreen)
                assertTrue("v1.1 target >=64dp", target.height() / density >= 63)
            }
            val resumeBounds = Rect().also(button(R.string.log_sync_resume)::getBoundsInScreen)
            val revokeBounds = Rect().also(button(R.string.log_sync_disable)::getBoundsInScreen)
            assertTrue("v1.1 adjacent controls", resumeBounds.right <= revokeBounds.left)
            assertTrue("v1.1 same row", kotlin.math.abs(resumeBounds.top - revokeBounds.top) / density < 2)
            scenario.onActivity { parked.value = false }
            instrumentation.waitForIdleSync()
            assertFalse(button(R.string.log_sync_resume).isEnabled)
            assertFalse(button(R.string.log_sync_disable).isEnabled)
        }
    }
}
