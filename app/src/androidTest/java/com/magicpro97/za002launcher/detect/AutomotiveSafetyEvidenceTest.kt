package com.magicpro97.za002launcher.detect

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.detect.gl.CameraGlEngine
import com.magicpro97.za002launcher.detect.gl.CameraGlTextureView
import com.magicpro97.za002launcher.detect.gl.GlLayoutMode
import com.magicpro97.za002launcher.detect.gl.GlRenderSpec
import com.magicpro97.za002launcher.detect.gl.GlTargetId
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.thermal.ThermalTier
import com.magicpro97.za002launcher.ui.DrivingSettingsLockedDialog
import com.magicpro97.za002launcher.ui.TelemetryState
import com.magicpro97.za002launcher.ui.ThermalStatusPill
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutomotiveSafetyEvidenceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val automation = instrumentation.uiAutomation

    @Test fun capturesLockCameraTimeoutAndThermalPill() {
        val tier = mutableStateOf(ThermalTier.NORMAL)
        val engine = CameraGlEngine()
        grantLauncherTestPermissions()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                val locked = mutableStateOf(true)
                activity.onActivity { screen ->
                    screen.stopService(Intent(screen, ScreenCaptureService::class.java))
                    screen.setContent {
                        Box(Modifier.fillMaxSize()) {
                            if (locked.value) {
                                DrivingSettingsLockedDialog(TelemetryState(gear = "D", displaySpeed = 30)) {
                                    locked.value = false
                                }
                            } else {
                                CameraGlTextureView(GlTargetId.FULL360,
                                    GlRenderSpec(GlLayoutMode.SINGLE, CameraFeedMode.SINGLE_FULL, CameraMap.DEFAULT),
                                    Modifier.fillMaxSize(), engine)
                                ThermalStatusPill(tier.value, Modifier.align(Alignment.TopEnd))
                            }
                        }
                    }
                }
                awaitText(R.string.driving_settings_locked)
                screenshot("item43-driving-lock")
                activity.onActivity { locked.value = false }
                engine.setCameraYielded(false)
                engine.setScreenOff(false)
                engine.setLauncherVisible(true)
                engine.setSimulation(false)
                engine.setCameraStreaming(false)
                awaitText(R.string.camera_signal_lost)
                screenshot("item43-camera-signal-lost")
                assertTrue("GL fixture target visible", engine.hasVisibleTargets)

                val frame = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                try {
                    frame.eraseColor(android.graphics.Color.rgb(28, 66, 110))
                    assertTrue(engine.uploadFallbackMosaic(frame))
                    SystemClock.sleep(270)
                    val lost = context.getString(R.string.camera_signal_lost)
                    assertNotNull("one fresh presentation keeps the mask", findLabel(lost))
                    assertTrue(engine.uploadFallbackMosaic(frame))
                    val deadline = SystemClock.elapsedRealtime() + 1_200
                    while (findLabel(lost) != null && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50)
                    assertTrue("two fresh presentations restore preview", findLabel(lost) == null)
                    activity.onActivity { tier.value = ThermalTier.REDUCED }
                    awaitText(R.string.thermal_reduced)
                    var reducedSignature = 0
                    screenshot("item43-thermal-reduced") { bitmap ->
                        hasThermalPill(bitmap).also { if (it) reducedSignature = pillSignature(bitmap) }
                    }
                    activity.onActivity { tier.value = ThermalTier.SUSPENDED }
                    awaitText(R.string.thermal_suspended)
                    screenshot("item43-thermal-suspended") { bitmap ->
                        hasThermalPill(bitmap) && pillSignature(bitmap) != reducedSignature
                    }
                } finally {
                    frame.recycle()
                    engine.setCameraStreaming(false)
                }
            }
        } finally {
            engine.close()
        }
    }

    private fun awaitText(id: Int) {
        val text = context.getString(id)
        val node = waitForLabel(text)
        if (node == null) screenshot("failed-await-$id")
        assertNotNull("$text; visible: ${visibleLabels()}", node)
    }

    private fun visibleLabels(): List<String> {
        val labels = mutableListOf<String>()
        fun collect(node: AccessibilityNodeInfo) {
            listOfNotNull(node.text, node.contentDescription).forEach { labels += it.toString() }
            for (i in 0 until node.childCount) collect(node.getChild(i) ?: continue)
        }
        automation.rootInActiveWindow?.let(::collect)
        return labels
    }

    private fun screenshot(name: String, ready: (Bitmap) -> Boolean = { true }) {
        val directory = checkNotNull(context.getExternalFilesDir("item43-evidence"))
        val deadline = SystemClock.elapsedRealtime() + 3_000
        var bitmap = checkNotNull(automation.takeScreenshot())
        // The accessibility tree can update a frame before SurfaceFlinger presents the pixels.
        while (!ready(bitmap) && SystemClock.elapsedRealtime() < deadline) {
            bitmap.recycle()
            SystemClock.sleep(100)
            bitmap = checkNotNull(automation.takeScreenshot())
        }
        try {
            assertTrue("$name pixels not presented", ready(bitmap))
            File(directory, "$name.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun pillSignature(bitmap: Bitmap): Int {
        var hash = 1
        for (x in bitmap.width - 184 until bitmap.width step 2) {
            for (y in 0 until 36 step 2) hash = 31 * hash + bitmap.getPixel(x, y)
        }
        return hash
    }

    private fun hasThermalPill(bitmap: Bitmap): Boolean {
        val pill = android.graphics.Color.rgb(0x51, 0x34, 0x14)
        for (x in bitmap.width - 120 until bitmap.width step 8) {
            for (y in 4 until 32 step 4) if (bitmap.getPixel(x, y) == pill) return true
        }
        return false
    }

    private fun waitForLabel(label: String): AccessibilityNodeInfo? {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        do {
            findLabel(label)?.let { return it }
            SystemClock.sleep(80)
        } while (SystemClock.elapsedRealtime() < deadline)
        return null
    }

    private fun findLabel(label: String): AccessibilityNodeInfo? {
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            // In-place text changes (REDUCED -> SUSPENDED) can leave UiAutomation's node cache stale.
            node.refresh()
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
            for (i in 0 until node.childCount) search(node.getChild(i) ?: continue)?.let { return it }
            return null
        }
        return automation.rootInActiveWindow?.let(::search)
    }
}
