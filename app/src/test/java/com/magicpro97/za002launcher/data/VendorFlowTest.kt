package com.magicpro97.za002launcher.data

import android.os.Handler
import com.hcn.autocan.hiworld.gm.air.AIR
import com.magicpro97.za002launcher.CarSignalsHarness
import com.magicpro97.za002launcher.data.climate.AirEvent
import com.magicpro97.za002launcher.data.climate.AutoCanLink
import org.junit.Assert.assertEquals
import org.junit.Test

/** Runtime callbacks have no coroutine mailbox; ordinary and larger bursts remain ordered. */
class VendorFlowTest {
    @Test
    fun broadcastsApplyEachEventDirectlyWithoutQueuedWork() = CarSignalsHarness().use { car ->
        val seen = mutableListOf<Int?>()
        val unregister = car.context.listenBroadcasts("a") { seen += it.extras?.getInt("i") }
        repeat(4096) {
            car.broadcast("a", "i" to it)
            assertEquals(it + 1, seen.size)
        }
        assertEquals(List(4096) { it }, seen)
        assertEquals(0, car.clock.pending())
        unregister()
        assertEquals(1, car.unregistrations)
    }

    @Test
    fun methodMetadataNeverInvokesUnknownZeroArgumentMethods() = CarSignalsHarness().use { car ->
        val unknown = object {
            fun getLeftTemp(): Int = error("unverified vendor method must not run")
            fun resetState(): Boolean = error("unverified vendor method must not run")
        }
        val logs = mutableListOf<String>()
        val unusedBinder = java.lang.reflect.Proxy.newProxyInstance(android.os.IBinder::class.java.classLoader,
            arrayOf(android.os.IBinder::class.java)) { _, _, _ -> error("binder must not be invoked") } as android.os.IBinder
        inspectBinder(car.context, unusedBinder, "test.Unknown", unknown, { logs.add(it) }) { _, _ ->
            error("metadata is not telemetry")
        }
        org.junit.Assert.assertTrue(logs.any { it.contains("getLeftTemp") })
        org.junit.Assert.assertTrue(logs.any { it.endsWith("result=empty") })
    }

    @Test
    fun debugProbeCannotCreateOrPublishFromUnverifiedDataBinding() {
        val source = java.io.File(System.getProperty("user.dir"),
            "src/main/java/com/magicpro97/za002launcher/CarProbe.kt").readText()
        // The debug path is deliberately retired, so no old data callback can exist.
        org.junit.Assert.assertFalse(source.contains(".bindService("))
        org.junit.Assert.assertFalse(source.contains("registerDataCallBack("))
        org.junit.Assert.assertFalse(source.contains("climateSource.absorb("))
        org.junit.Assert.assertTrue(source.contains("data=unavailable"))
    }

    @Test
    fun airFramesApplyEachEventDirectlyWithoutQueuedWork() = CarSignalsHarness().use { car ->
        val seen = mutableListOf<Int>()
        val link = AutoCanLink(car.context, Handler()) {}
        link.start { if (it is AirEvent.Frame) seen += it.air.windLevel }
        car.connectAir()
        repeat(4096) {
            checkNotNull(car.air.callback).CallBackEvent(AIR(windLevel = it))
            assertEquals(it + 1, seen.size)
        }
        assertEquals(List(4096) { it }, seen)
        assertEquals(0, car.clock.pending())
        link.stop()
        assertEquals(1, car.unbinds)
    }
}
