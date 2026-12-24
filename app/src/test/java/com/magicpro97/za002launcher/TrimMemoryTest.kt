package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.TrimCallbacks
import com.magicpro97.za002launcher.detect.DetectionBus
import com.magicpro97.za002launcher.detect.Frame
import com.magicpro97.za002launcher.detect.LauncherWindow
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** What memory pressure evicts, driven through the real [Za002App] callbacks. */
class TrimMemoryTest {
    private val dir: File = Files.createTempDirectory("trim").toFile()
    private val log = AppLog(dir)
    private val calls = mutableListOf<String>()
    private val trim = TrimCallbacks()
    private lateinit var app: Za002App

    private fun register(callback: () -> Unit) = trim.register(callback)
    private fun unregister(callback: () -> Unit) = trim.unregister(callback)

    @Before fun setUp() {
        app = Za002App().apply {
            appLog = log
            trimCallbacks = trim
            launcherWindow = LauncherWindow()
            detectionBus = DetectionBus()
            resourceManager = ResourceManager(CoroutineScope(Job()), log)
        }
    }

    @After fun tearDown() { dir.deleteRecursively() }

    private fun evictions() = dir.walk().filter { it.isFile }.flatMap { it.readLines() }
        .filter { "mem evict" in it }.map { it.substringAfter("mem evict ") }.toList()

    @Test fun everyCallbackRunsOnceInOrderEvenWhenOneThrows() {
        val first = { calls += "first" }
        register(first)
        register { error("broken cache") }
        register { calls += "last" }
        register(first)
        app.onTrimMemory(20)
        assertEquals(listOf("first", "last"), calls)
        assertEquals(listOf("reason=trim-20 visible=false"), evictions())
        app.onLowMemory()
        assertEquals(listOf("first", "last", "first", "last"), calls)
        assertEquals("reason=low-memory visible=false", evictions().last())
    }

    @Test fun aHarmlessLevelEvictsNothing() {
        register { calls += "x" }
        app.onTrimMemory(5)
        assertEquals(emptyList<String>(), calls)
        assertEquals(emptyList<String>(), evictions())
    }

    @Test fun anUnregisteredCacheIsLeftAloneEvenMidEviction() {
        val second = { calls += "second" }
        register { unregister(second); calls += "first" }
        register(second)
        app.onTrimMemory(20)
        assertEquals("the running pass uses the list it started with", listOf("first", "second"), calls)
        calls.clear()
        app.onTrimMemory(20)
        assertEquals(listOf("first"), calls)
    }

    @Test fun theLastFrameIsDroppedOnlyWhileTheLauncherIsHidden() {
        val frame = Frame(null, emptyList(), emptyList(), null, 0)
        app.launcherWindow.setForeground(true)
        app.detectionBus.latest = frame
        app.onTrimMemory(20)
        assertNotNull(app.detectionBus.latest)
        app.launcherWindow.setForeground(false)
        app.onTrimMemory(20)
        assertNull(app.detectionBus.latest)
    }
}
