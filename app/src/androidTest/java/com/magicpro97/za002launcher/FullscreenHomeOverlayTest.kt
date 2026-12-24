package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.Home
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Requires the YouTube app and ZA002 set as Home on the isolated emulator. */
@RunWith(AndroidJUnit4::class)
class FullscreenHomeOverlayTest {
    @Test
    fun fullscreenYouTubeDoesNotTakeAwayTheTouchableHomeOverlay() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ui = instrumentation.uiAutomation
        val context = instrumentation.targetContext
        val youtube = "com.google.android.youtube"
        fun shell(command: String) = ui.executeShellCommand(command).use { fd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(fd.dup()).bufferedReader().use { it.readText() }
        }
        assumeTrue(shell("pm path $youtube").contains("package:"))
        assumeTrue(shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME")
            .contains(context.packageName))
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        shell("appops set ${context.packageName} GET_USAGE_STATS allow")
        val service = ui.serviceInfo
        val previousFlags = service.flags
        ui.serviceInfo = service.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val scope = MainScope()
        val overlay = FullscreenHomeOverlay(
            context = activity,
            scope = scope,
            homeHasFocus = activity::hasWindowFocus,
            onHome = activity.homeRole::returnFromExpandedApp,
            log = {},
        )
        try {
            val launchTime = System.currentTimeMillis()
            shell("monkey -p $youtube -c android.intent.category.LAUNCHER 1")
            assertTrue("YouTube is the foreground app", until {
                ui.rootInActiveWindow?.packageName?.toString() == youtube
            })
            instrumentation.runOnMainSync { overlay.show(youtube, launchTime) }
            val bounds = Rect()
            assertTrue("Home overlay is above the foreign window", until {
                ui.windows.asSequence().mapNotNull { it.root }
                    .filter { it.packageName?.toString() == context.packageName }
                    .flatMap { it.findAccessibilityNodeInfosByText(context.getString(R.string.fullscreen_home_button)).asSequence() }
                    .firstOrNull()?.let { it.getBoundsInScreen(bounds); !bounds.isEmpty } ?: false
            })
            ui.takeScreenshot()?.let { image ->
                val directory = context.getExternalFilesDir("item47")
                if (directory != null) java.io.File(directory, "youtube-home-overlay.png").outputStream().use {
                    image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                image.recycle()
            }
            shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
            assertTrue("Touching Về Home returns to ZA002", until {
                shell("dumpsys activity activities").lineSequence().any {
                    it.contains("topResumedActivity") && it.contains(context.packageName + "/.MainActivity")
                }
            })
        } finally {
            instrumentation.runOnMainSync {
                overlay.dismiss("test")
                scope.cancel()
                activity.finish()
            }
            ui.serviceInfo = service.apply { flags = previousFlags }
        }
    }

    private fun until(condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        do {
            if (condition()) return true
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        return false
    }
}
