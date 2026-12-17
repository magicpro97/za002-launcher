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
                    assertTrue(engine.uploadFallbackMosaic(frame))
                    val lost = context.getString(R.string.camera_signal_lost)
                    val deadline = SystemClock.elapsedRealtime() + 1_200
                    while (findLabel(lost) != null && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50)
                    assertTrue("two fresh presentations restore preview", findLabel(lost) == null)
                    activity.onActivity { tier.value = ThermalTier.SUSPENDED }
                    awaitText(R.string.thermal_suspended)
                    screenshot("item43-thermal-suspended")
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
        assertNotNull(text, waitForLabel(text))
    }

    private fun screenshot(name: String) {
        val directory = checkNotNull(context.getExternalFilesDir("item43-evidence"))
        val bitmap = checkNotNull(automation.takeScreenshot())
        try {
            File(directory, "$name.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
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
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
            for (i in 0 until node.childCount) search(node.getChild(i) ?: continue)?.let { return it }
            return null
        }
        return automation.rootInActiveWindow?.let(::search)
    }
}
