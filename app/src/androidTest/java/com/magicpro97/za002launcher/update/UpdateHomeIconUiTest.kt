package com.magicpro97.za002launcher.update

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.domain.update.UpdateHomeState
import com.magicpro97.za002launcher.ui.UpdateHomeIndicator
import com.magicpro97.za002launcher.ui.Za002Theme
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated fake-signals emulator fixture only. No updater owner, grant, provider or installer. */
@RunWith(AndroidJUnit4::class)
class UpdateHomeIconUiTest {
    @Test fun hiddenProgressReadyHaveDistinctSemanticsAndFixedTarget() {
        assumeTrue(BuildConfig.FAKE_SIGNALS && (Build.FINGERPRINT.startsWith("generic") ||
            Build.MODEL.contains("Emulator", ignoreCase = true) || Build.HARDWARE.contains("ranchu")))
        val test = InstrumentationRegistry.getInstrumentation()
        val state = mutableStateOf(UpdateHomeState.PROGRESS)
        val percent = mutableStateOf(38)
        var taps = 0
        fun find(label: String): AccessibilityNodeInfo? {
            fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.contentDescription?.toString() == label) return node
                for (i in 0 until node.childCount) walk(node.getChild(i) ?: continue)?.let { return it }
                return null
            }
            return test.uiAutomation.rootInActiveWindow?.let(::walk)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { Za002Theme(darkTheme = false) {
                Box { UpdateHomeIndicator(state.value, percent.value, Modifier.size(64.dp)) { taps++ } }
            } } }
            test.waitForIdleSync()
            val progress = find(test.targetContext.getString(R.string.update_progress, 38))
            assertNotNull(progress)
            assertFalse(progress!!.isClickable)
            scenario.onActivity { state.value = UpdateHomeState.READY; percent.value = 100 }
            test.waitForIdleSync()
            val ready = requireNotNull(find(test.targetContext.getString(R.string.update_install_confirmation)))
            val bounds = Rect().also(ready::getBoundsInScreen)
            val density = test.targetContext.resources.displayMetrics.density
            assertTrue(bounds.width() / density >= 63 && bounds.height() / density >= 63)
            assertTrue(ready.isClickable)
            assertEquals(0, taps)
            scenario.onActivity { state.value = UpdateHomeState.HIDDEN }
            test.waitForIdleSync()
            assertNull(find(test.targetContext.getString(R.string.update_install_confirmation)))
        }
    }
}
