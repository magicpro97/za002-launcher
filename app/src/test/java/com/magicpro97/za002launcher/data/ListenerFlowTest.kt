package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.domain.displaySpeed
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The GPS speed / address fix bridge, with a fake listener API standing in for LocationManager. */
class ListenerFlowTest {
    private class FakeGps {
        var sink: ((Float) -> Unit)? = null
        var removals = 0
        fun speeds() = listenerFlow<Float> { registered ->
            sink = registered
            ({ removals++; sink = null })
        }.map { displaySpeed(it, mph = false, correctionPercent = 0) }
    }

    @Test
    fun fixesReachTheCollectorAndCancelUnregistersOnce() = runTest(UnconfinedTestDispatcher()) {
        val gps = FakeGps()
        val speeds = mutableListOf<Int>()
        val job = launch { gps.speeds().collect { speeds += it } }
        checkNotNull(gps.sink)(10f)
        checkNotNull(gps.sink)(0f)
        assertEquals(listOf(36, 0), speeds)
        job.cancel()
        assertEquals(1, gps.removals)
        assertNull("no listener left registered", gps.sink)
        assertEquals("mph, then +10 %", 24, displaySpeed(10f, mph = true, correctionPercent = 10))
        assertEquals("never below 0", 0, displaySpeed(10f, mph = false, correctionPercent = -200))
    }

    @Test
    fun refusedOrMissingProviderCompletesEmptyInsteadOfCrashing() = runTest {
        assertEquals(emptyList<Int>(), listenerFlow<Int> { throw SecurityException("revoked") }.toList())
        assertEquals(emptyList<Int>(), listenerFlow<Int> { throw IllegalArgumentException("no gps") }.toList())
        assertEquals(emptyList<Int>(), listenerFlow<Int> { null }.toList())
    }

    @Test
    fun failingCollectorStillUnregisters() = runTest(UnconfinedTestDispatcher()) {
        val gps = FakeGps()
        val result = async { runCatching { gps.speeds().collect { error("collector bug") } } }
        checkNotNull(gps.sink)(5f)
        assertEquals("collector bug", result.await().exceptionOrNull()?.message)
        assertEquals(1, gps.removals)
        assertNull(gps.sink)
    }
}
