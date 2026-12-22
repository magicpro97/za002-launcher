package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.di.appEntryPoints
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.domain.ACTION_MCU_ACC
import com.magicpro97.za002launcher.domain.EXTRA_ACC_STATUS
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Dedicated API 29 AVD, cameras disabled, ZA002 set as HOME. Inject only Camera2 availability. */
@RunWith(AndroidJUnit4::class)
class BootHomeGuardTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val guard by lazy { context.appEntryPoints().bootHomeGuard() }

    @Test
    fun accWaitsForLongExternalCameraSweep() {
        assumeTrue(android.os.Build.VERSION.SDK_INT == 29 && shell("getprop ro.kernel.qemu").trim() == "1")
        assumeTrue(isDefaultHome(context))
        val handler = Handler(Looper.getMainLooper())
        val camera = guard.cameraAvailabilityCallback
        val busy = Runnable { camera.onCameraUnavailable("0") }
        val free = Runnable { camera.onCameraAvailable("0") }
        try {
            shell("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME")
            awaitFocus(context.packageName)
            shell("am start -W -a android.settings.SETTINGS")
            awaitFocus("com.android.settings")
            context.sendBroadcast(
                Intent(ACTION_MCU_ACC).setPackage(context.packageName).putExtra(EXTRA_ACC_STATUS, true),
            )
            runBlocking { withTimeout(3000) { guard.observing.first { it } } }
            val start = SystemClock.uptimeMillis()
            handler.postAtTime(busy, start + 3950)
            handler.postAtTime(free, start + 51_000)
            for (offset in listOf(5500L, 36_000L, 50_500L)) {
                SystemClock.sleep((start + offset - SystemClock.uptimeMillis()).coerceAtLeast(0))
                assertTrue("guard expired at $offset", guard.observing.value)
                assertTrue("interrupted AVM at $offset", focused("com.android.settings"))
            }
            runBlocking { withTimeout(8000) { guard.observing.first { !it } } }
            assertTrue(SystemClock.uptimeMillis() - start >= 51_350)
            assertTrue("HOME did not regain focus", focused(context.packageName))
        } finally {
            handler.removeCallbacks(busy)
            handler.removeCallbacks(free)
            instrumentation.runOnMainSync { guard.onUserOpenedApp() }
        }
    }

    private fun awaitFocus(pkg: String) {
        val deadline = SystemClock.uptimeMillis() + 5000
        while (!focused(pkg)) {
            assertTrue("Timed out waiting for $pkg", SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(100)
        }
    }

    private fun focused(pkg: String) = shell("dumpsys window").lineSequence()
        .any { "mCurrentFocus=" in it && "$pkg/" in it }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }
}
