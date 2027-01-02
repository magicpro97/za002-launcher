package com.magicpro97.za002launcher.ui

import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.domain.HomeEditEpoch
import com.magicpro97.za002launcher.domain.HomeEditFocus
import com.magicpro97.za002launcher.domain.HomeEditPermit
import com.magicpro97.za002launcher.domain.quickapps.QuickLaunchSlot
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated renderer fixture on fake-signal emulator only; callbacks never write real preferences. */
@RunWith(AndroidJUnit4::class)
class HomeDrivingLockUiTest {
    @Test fun actualRailAndBubbleRejectRestrictedOrInterruptedEditButPreserveTap() {
        assumeTrue(BuildConfig.FAKE_SIGNALS && (Build.FINGERPRINT.startsWith("generic") ||
            Build.MODEL.contains("Emulator", ignoreCase = true) || Build.HARDWARE.contains("ranchu")))
        val test = InstrumentationRegistry.getInstrumentation()
        val metrics = test.targetContext.resources.displayMetrics
        assumeTrue(metrics.widthPixels == 1600 && metrics.heightPixels == 720 && metrics.density == 1f)
        val first = HomeEditEpoch(1, 0, 0, 0, 1)
        val epoch = mutableStateOf<HomeEditEpoch?>(null)
        var longClicks = 0
        var railTaps = 0
        var bubbleTaps = 0
        var writes = 0
        var dragging = false

        fun find(label: String): AccessibilityNodeInfo? {
            fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.contentDescription?.toString() == label) return node
                for (i in 0 until node.childCount) walk(node.getChild(i) ?: continue)?.let { return it }
                return null
            }
            return test.uiAutomation.rootInActiveWindow?.let(::walk)
        }
        fun bounds(label: String) = Rect().also(requireNotNull(find(label))::getBoundsInScreen)
        fun pointer(action: Int, down: Long, x: Float, y: Float) {
            MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).also {
                try { test.sendPointerSync(it) } finally { it.recycle() }
            }
            test.waitForIdleSync()
        }
        fun start(b: Rect): Long = SystemClock.uptimeMillis().also {
            pointer(MotionEvent.ACTION_DOWN, it, b.exactCenterX(), b.exactCenterY())
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent {
                Za002Theme(darkTheme = false) {
                    Box(Modifier.fillMaxSize()) {
                        RailButton(Rail.MAP, false, Modifier.size(68.dp, 64.dp),
                            onClick = { railTaps++ }, onLongClick = { longClicks++ }, editEpoch = epoch.value)
                        Car360Bubble(200f, 200f, editEpoch = epoch.value, focusEpoch = 1,
                            currentEdit = { epoch.value }, captureFocus = { HomeEditFocus(1) { 1L } },
                            onMove = { permit, focus, _, _ ->
                                if (permit.submit(epoch.value, focus)) writes++
                            }, onTap = { bubbleTaps++ }, onDragState = { dragging = it })
                    }
                }
            } }
            test.waitForIdleSync()
            val rail = requireNotNull(find(Rail.MAP.label))
            assertFalse(rail.isLongClickable)
            val b = bounds(Rail.MAP.label)
            assertTrue(b.width() >= 68 && b.height() >= 64)
            val down = start(b)
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 100L)
            pointer(MotionEvent.ACTION_UP, down, b.exactCenterX(), b.exactCenterY())
            scenario.onActivity { assertEquals(0, longClicks); assertEquals(0, railTaps) }
            val label = test.targetContext.getString(R.string.chip_360)
            val pos = bounds(label)
            val restricted = start(pos)
            pointer(MotionEvent.ACTION_MOVE, restricted, pos.exactCenterX() + 80, pos.exactCenterY())
            pointer(MotionEvent.ACTION_UP, restricted, pos.exactCenterX() + 80, pos.exactCenterY())
            scenario.onActivity { assertEquals(0, writes); assertEquals(0, bubbleTaps); epoch.value = first }
            test.waitForIdleSync()
            assertTrue(requireNotNull(find(Rail.MAP.label)).isLongClickable)
            val valid = start(pos)
            pointer(MotionEvent.ACTION_MOVE, valid, pos.exactCenterX() + 80, pos.exactCenterY())
            scenario.onActivity { assertTrue(dragging) }
            pointer(MotionEvent.ACTION_UP, valid, pos.exactCenterX() + 80, pos.exactCenterY())
            scenario.onActivity { assertEquals(1, writes); assertFalse(dragging) }
            assertEquals(pos, bounds(label))
            val cancelled = start(pos)
            pointer(MotionEvent.ACTION_MOVE, cancelled, pos.exactCenterX() + 80, pos.exactCenterY())
            scenario.onActivity { epoch.value = null }
            test.waitForIdleSync()
            scenario.onActivity { assertFalse(dragging); epoch.value = first.copy(park = 2) }
            test.waitForIdleSync()
            pointer(MotionEvent.ACTION_UP, cancelled, pos.exactCenterX() + 80, pos.exactCenterY())
            assertEquals(pos, bounds(label))
            scenario.onActivity { assertEquals(1, writes); assertEquals(0, bubbleTaps) }
            val edgeDown = SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN, edgeDown, pos.right - 1f, pos.exactCenterY())
            pointer(MotionEvent.ACTION_UP, edgeDown, pos.right + 1f, pos.exactCenterY())
            scenario.onActivity { assertEquals(0, bubbleTaps) }
            val tap = start(pos)
            pointer(MotionEvent.ACTION_UP, tap, pos.exactCenterX(), pos.exactCenterY())
            scenario.onActivity { assertEquals(1, bubbleTaps) }
        }
    }

    @Test fun actualPickerWindowFocusLossDismissesAndRevokesSubmittedSelection() {
        assumeTrue(BuildConfig.FAKE_SIGNALS && (Build.FINGERPRINT.startsWith("generic") ||
            Build.MODEL.contains("Emulator", ignoreCase = true) || Build.HARDWARE.contains("ranchu")))
        val test = InstrumentationRegistry.getInstrumentation()
        val metrics = test.targetContext.resources.displayMetrics
        assumeTrue(metrics.widthPixels == 1600 && metrics.heightPixels == 720 && metrics.density == 1f)
        val epoch = HomeEditEpoch(1, 0, 0, 0, 1)
        val picker = mutableStateOf<HomeEditPermit?>(null)
        val competing = mutableStateOf(false)
        var submitted: HomeEditPermit? = null
        var captured: HomeEditFocus? = null
        var selections = 0
        val defaultLabel = test.targetContext.getString(R.string.quick_picker_system_default)
        fun findDefault(): AccessibilityNodeInfo? {
            fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.text?.toString()?.startsWith(defaultLabel) == true) return node
                for (i in 0 until node.childCount) walk(node.getChild(i) ?: continue)?.let { return it }
                return null
            }
            return test.uiAutomation.rootInActiveWindow?.let(::walk)
        }
        fun selectDefault() {
            val box = Rect().also(requireNotNull(findDefault())::getBoundsInScreen)
            val down = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, box.exactCenterX(), box.exactCenterY(), 0).also {
                    try { test.sendPointerSync(it) } finally { it.recycle() }
                }
            }
            test.waitForIdleSync()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent {
                Za002Theme(darkTheme = false) {
                    val permit = picker.value
                    if (permit != null) {
                        QuickAppPickerDialog(QuickLaunchSlot.NAV, null, emptyList(),
                            onSelectPackage = { _, focus ->
                                if (permit.submit(epoch, focus)) {
                                    submitted = permit
                                    captured = focus
                                    selections++
                                    // Simulate blocked transaction: keep the picker focused until storage admission.
                                }
                            },
                            onDismiss = { permit.cancel(); if (picker.value === permit) picker.value = null },
                            authorized = { permit.active(epoch) })
                    }
                    if (competing.value) Dialog(onDismissRequest = {}) { Box(Modifier.size(80.dp)) }
                }
            } }
            scenario.onActivity { picker.value = HomeEditPermit(epoch) }
            test.waitForIdleSync()
            selectDefault()
            scenario.onActivity {
                assertEquals(1, selections)
                assertTrue(requireNotNull(submitted).admitWrite(epoch))
                competing.value = true
            }
            test.waitForIdleSync()
            scenario.onActivity {
                assertNull(picker.value)
                assertFalse(requireNotNull(submitted).admitWrite(epoch))
                assertFalse(requireNotNull(captured).valid())
                competing.value = false
            }
            test.waitForIdleSync()
            assertNull(findDefault()) // Recovery does not resurrect the old picker.
            scenario.onActivity { picker.value = HomeEditPermit(epoch) }
            test.waitForIdleSync()
            selectDefault()
            scenario.onActivity {
                assertEquals(2, selections)
                assertTrue(requireNotNull(submitted).admitWrite(epoch))
                picker.value = null
            }
        }
    }

}
