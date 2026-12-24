package com.magicpro97.za002launcher.data

import android.os.Handler
import com.hcn.autocan.hiworld.gm.air.AIR
import com.magicpro97.za002launcher.CarSignalsHarness
import com.magicpro97.za002launcher.data.climate.AirEvent
import com.magicpro97.za002launcher.data.climate.AutoCanLink
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** A collector that is busy while events pour in still gets every one of them, in order. */
@OptIn(ExperimentalCoroutinesApi::class)
class VendorFlowTest {

    @Test
    fun broadcastsWaitForABusyCollector() = runTest {
        CarSignalsHarness().use { car ->
            val seen = mutableListOf<Int?>()
            val job = launch { car.context.broadcastFlow("a") { throw it }.collect { seen += it.extras?.getInt("i") } }
            runCurrent()
            repeat(1_000) { car.broadcast("a", "i" to it) }
            assertEquals(0, seen.size)
            runCurrent()
            assertEquals(List(1_000) { it }, seen)
            job.cancel()
            runCurrent()
            assertEquals(1, car.unregistrations)
        }
    }

    @Test
    fun airFramesWaitForABusyCollector() = runTest {
        CarSignalsHarness().use { car ->
            val seen = mutableListOf<Int>()
            val link = AutoCanLink(car.context, Handler()) {}
            val job = launch { link.events.collect { if (it is AirEvent.Frame) seen += it.air.windLevel } }
            runCurrent()
            car.connectAir()
            repeat(1_000) { checkNotNull(car.air.callback).CallBackEvent(AIR(windLevel = it)) }
            runCurrent()
            assertEquals(List(1_000) { it }, seen)
            job.cancel()
            runCurrent()
            assertEquals(1, car.unbinds)
        }
    }
}
