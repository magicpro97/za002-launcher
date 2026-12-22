package com.magicpro97.za002launcher.baselineprofile

import android.graphics.Rect
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test fun startupProfilesCold() = startupProfiles(StartupMode.COLD)

    @Test fun startupProfilesWarm() = startupProfiles(StartupMode.WARM)

    private fun startupProfiles(mode: StartupMode) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = CompilationMode.Full(),
        startupMode = mode,
        iterations = 5,
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait()
    }

    @Test
    fun homeScrollOrRecompose() {
        val tile = By.text(Pattern.compile(".+")).hasAncestor(By.scrollable(true))
        lateinit var first: BySelector
        lateinit var bounds: Rect
        val open = By.desc("Mở trung tâm hoạt động và thông báo")
        val close = By.desc("Đóng trung tâm hoạt động")
        rule.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Full(),
            iterations = 5,
            setupBlock = {
                pressHome()
                killProcess()
                startActivityAndWait()
                val label = checkNotNull(device.wait(Until.findObject(tile), 10_000))
                first = By.text(label.text).hasAncestor(By.scrollable(true))
                bounds = checkNotNull(device.findObject(By.desc("pane:grid"))).visibleBounds
                device.waitForIdle()
            },
        ) {
            val left = bounds.left + bounds.width() / 5
            val right = bounds.right - bounds.width() / 5
            val y = bounds.centerY()
            device.swipe(right, y, left, y, 35)
            check(device.wait(Until.gone(first), 5_000))
            device.swipe(left, y, right, y, 35)
            check(device.wait(Until.hasObject(first), 5_000))
            device.findObject(open).click()
            check(device.wait(Until.hasObject(close), 5_000))
            device.waitForIdle()
        }
    }

    private companion object {
        const val PACKAGE = "com.magicpro97.za002launcher"
    }
}
