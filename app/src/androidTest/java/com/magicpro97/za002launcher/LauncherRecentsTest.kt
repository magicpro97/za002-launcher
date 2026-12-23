package com.magicpro97.za002launcher

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertSame
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Run on an AVD with ZA002 selected as default HOME and permissions granted. */
@RunWith(AndroidJUnit4::class)
class LauncherRecentsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun selectingCardTwiceReturnsToSameHome() {
        assumeTrue(isDefaultHome(context))
        val manager = requireNotNull(context.getSystemService(ActivityManager::class.java))
        val component = ComponentName(context, LauncherRecentsActivity::class.java)
        context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val home = awaitHome()
        repeat(2) {
            fun cards() = manager.appTasks.filter { it.taskInfo?.baseIntent?.component == component }
            awaitCondition { cards().isNotEmpty() }
            val card = cards().single()
            context.startActivity(
                Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            awaitCondition { !home.hasWindowFocus() }
            card.moveToFront()
            assertSame(home, awaitHome())
        }
    }

    private fun awaitHome(): MainActivity {
        lateinit var home: MainActivity
        awaitCondition {
            val resumed = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            home = resumed.filterIsInstance<MainActivity>().singleOrNull() ?: return@awaitCondition false
            home.hasWindowFocus()
        }
        return home
    }

    private fun awaitCondition(predicate: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            instrumentation.runOnMainSync { ready = predicate() }
            if (ready) return
            SystemClock.sleep(100)
        }
        error("Timed out waiting for launcher focus transition")
    }
}
