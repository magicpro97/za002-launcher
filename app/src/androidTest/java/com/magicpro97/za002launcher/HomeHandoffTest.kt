package com.magicpro97.za002launcher

import android.app.ActivityManager
import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.magicpro97.za002launcher.activitycenter.DefaultTpmsRepository
import com.magicpro97.za002launcher.data.network.step
import com.magicpro97.za002launcher.ui.HomeViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v244 on the car: opening the icon after an update left the LAUNCHER activity alive behind HOME,
 * each with its own view model and USB-CAN reader. Run on an AVD with ZA002 as default HOME.
 */
@RunWith(AndroidJUnit4::class)
class HomeHandoffTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val otherHome = "com.google.android.apps.nexuslauncher/.NexusLauncherActivity"

    @Before
    fun clean() {
        // The system restarts the default HOME as soon as it is finished, so step aside first.
        useHome(otherHome)
        open(Intent.CATEGORY_HOME)
        finishAll()
        useHome("${context.packageName}/.MainActivity")
    }

    @After
    fun restoreHome() = useHome("${context.packageName}/.MainActivity")

    @Test
    fun iconWhileDefaultHomeLeavesOneActivityAndOneReader() {
        open(Intent.CATEGORY_LAUNCHER)
        assertSingleHome()
    }

    @Test
    fun becomingDefaultHomeAfterAnIconStartReplacesTheFirstActivity() {
        useHome(otherHome)
        open(Intent.CATEGORY_LAUNCHER)
        await("icon activity") { resumed().size == 1 }
        val first = resumed().single()
        assertFalse(first.intent.hasCategory(Intent.CATEGORY_HOME))
        useHome("${context.packageName}/.MainActivity")
        open(Intent.CATEGORY_HOME)
        assertSingleHome()
        assertTrue(first.isDestroyed)
    }

    @Test
    fun iconAndComponentStartsReuseTheRunningHome() {
        open(Intent.CATEGORY_HOME)
        val home = assertSingleHome()
        open(Intent.CATEGORY_LAUNCHER)
        assertSame(home, assertSingleHome(requireHomeIntent = false))
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertSame(home, assertSingleHome(requireHomeIntent = false))
    }

    /** Android destroys a finished activity up to ten seconds late, so look after that window. */
    private fun assertSingleHome(requireHomeIntent: Boolean = true): MainActivity {
        await("resumed launcher") { resumed().size == 1 }
        SystemClock.sleep(12_000)
        val home = resumed().single()
        assertEquals("live MainActivity instances", listOf(home), live())
        if (requireHomeIntent) assertTrue(home.intent.hasCategory(Intent.CATEGORY_HOME))
        assertEquals("USB-CAN readers", 1, readers())
        val vm = ViewModelProvider(home)[HomeViewModel::class.java]
        val tpms = HomeViewModel::class.java.getDeclaredField("tpmsRepo").apply { isAccessible = true }.get(vm)
        val closed = DefaultTpmsRepository::class.java.getDeclaredField("closed").apply { isAccessible = true }
        assertFalse("the old activity closed the shared TPMS repository", closed.getBoolean(tpms))
        return home
    }

    private fun readers() = Thread.getAllStackTraces().keys.count { it.name == "vf3-usb-can" && it.isAlive }

    private fun live(): List<MainActivity> = inStages(Stage.entries - Stage.DESTROYED)
    private fun resumed(): List<MainActivity> = inStages(listOf(Stage.RESUMED))

    private fun inStages(stages: List<Stage>): List<MainActivity> {
        var found = emptyList<MainActivity>()
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            found = stages.flatMap { monitor.getActivitiesInStage(it) }.filterIsInstance<MainActivity>()
        }
        return found
    }

    private fun open(category: String) = context.startActivity(
        Intent(Intent.ACTION_MAIN).addCategory(category).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
            // Android 10 does not treat a HOME intent that names a component as HOME.
            if (category != Intent.CATEGORY_HOME) setClass(context, MainActivity::class.java)
        },
    )

    private fun finishAll() {
        context.getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
        live().forEach { activity -> instrumentation.runOnMainSync { activity.finishAndRemoveTask() } }
        await("no launcher activity") { live().isEmpty() }
        await("no reader") { readers() == 0 }
    }

    private fun useHome(component: String) {
        instrumentation.uiAutomation.executeShellCommand("cmd package set-home-activity $component").use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
        }
        await("home role") { isDefaultHome(context) == component.startsWith(context.packageName) }
    }

    private fun await(what: String, predicate: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (!predicate()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for $what" }
            SystemClock.sleep(100)
        }
    }
}
