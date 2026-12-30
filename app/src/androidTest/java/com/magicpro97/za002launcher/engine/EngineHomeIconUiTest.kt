package com.magicpro97.za002launcher.engine

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import com.magicpro97.za002launcher.ui.EngineForeground
import com.magicpro97.za002launcher.ui.rememberEngineForeground
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.ui.EngineHomeIndicator
import com.magicpro97.za002launcher.ui.Za002Theme
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Fake-signals isolated rendering fixture only; no real capability or preference writes. */
@RunWith(AndroidJUnit4::class)
class EngineHomeIconUiTest {
    @Test fun actualModalWindowOwnsFocusAndLossInvalidatesCapturedEpoch() {
        assumeTrue(BuildConfig.FAKE_SIGNALS && (Build.FINGERPRINT.startsWith("generic") ||
            Build.MODEL.contains("Emulator", ignoreCase = true) || Build.HARDWARE.contains("ranchu")))
        val test = InstrumentationRegistry.getInstrumentation()
        val modal = mutableStateOf(false)
        var host: EngineForeground? = null
        var dialog: EngineForeground? = null
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { Za002Theme(darkTheme = false) {
                host = rememberEngineForeground(true)
                Box {
                    if (modal.value) Dialog(onDismissRequest = {}) {
                        dialog = rememberEngineForeground(true)
                        Box(Modifier.size(64.dp))
                    }
                }
            } } }
            test.waitForIdleSync()
            scenario.onActivity { assertNotNull(host?.epoch()); modal.value = true }
            test.waitForIdleSync()
            scenario.onActivity {
                assertNull(host?.epoch())
                assertNotNull(dialog?.epoch())
                modal.value = false
            }
            test.waitForIdleSync()
            scenario.onActivity { assertNull(dialog?.epoch()); assertNotNull(host?.epoch()) }
            scenario.moveToState(Lifecycle.State.STARTED)
            test.waitForIdleSync()
            scenario.onActivity { assertNull(host?.epoch()) }
        }
    }

    @Test fun switchHasFixedTargetAndHiddenStateHasNoSemantics() {
        assumeTrue(BuildConfig.FAKE_SIGNALS && (Build.FINGERPRINT.startsWith("generic") ||
            Build.MODEL.contains("Emulator", ignoreCase = true) || Build.HARDWARE.contains("ranchu")))
        val test = InstrumentationRegistry.getInstrumentation()
        val enabled = mutableStateOf(false)
        val visible = mutableStateOf(true)
        val label = test.targetContext.getString(R.string.engine_home_description)
        fun find(): AccessibilityNodeInfo? {
            fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.contentDescription?.toString() == label) return node
                for (i in 0 until node.childCount) walk(node.getChild(i) ?: continue)?.let { return it }
                return null
            }
            return test.uiAutomation.rootInActiveWindow?.let(::walk)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { Za002Theme(darkTheme = false) {
                Box { if (visible.value) EngineHomeIndicator(enabled.value, Modifier.size(64.dp)) {} }
            } } }
            test.waitForIdleSync()
            val node = requireNotNull(find())
            val bounds = Rect().also(node::getBoundsInScreen)
            val density = test.targetContext.resources.displayMetrics.density
            assertTrue(bounds.width() / density >= 63 && bounds.height() / density >= 63)
            assertTrue(node.isCheckable)
            assertFalse(node.isChecked)
            scenario.onActivity { enabled.value = true }
            test.waitForIdleSync()
            assertTrue(requireNotNull(find()).isChecked)
            scenario.onActivity { visible.value = false }
            test.waitForIdleSync()
            assertNull(find())
        }
    }
}
