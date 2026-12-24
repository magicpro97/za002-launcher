package com.magicpro97.za002launcher

import com.hcn.autocan.hiworld.gm.air.AIR
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.diagnostics.AIR_SCAN_ACTIONS
import com.magicpro97.za002launcher.data.diagnostics.AIR_SCAN_MS
import com.magicpro97.za002launcher.data.diagnostics.AirScan
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One whole air-scan on a virtual clock: what it hears, counts, prints and releases. */
class AirScanRunTest {
    private fun scan(block: (CarSignalsHarness, AirScan, () -> List<String>) -> Unit) {
        val dir = Files.createTempDirectory("airscan").toFile()
        try {
            CarSignalsHarness().use { car ->
                block(car, AirScan(car.context, AppLog(dir))) {
                    dir.walk().filter { it.isFile }.flatMap { it.readLines() }.map { it.substringAfter("tag=carprobe ") }.toList()
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun countsEveryChannelInOrderAndReportsOnceAMinute() = scan { car, scan, lines ->
        assertEquals("air-scan started actions=${AIR_SCAN_ACTIONS.size} aidl=true receiver=true", scan.start(rounds = 2))
        car.connectAir()
        repeat(100) { checkNotNull(car.air.callback).CallBackEvent(AIR(windLevel = it)) }
        car.broadcast("ACTION_AIR_INFO", "KEY_VALUE_WIND_LEVEL" to 4)
        car.broadcast("unknown.action")
        val hits = lines().filter { it.startsWith("air-scan hit") }
        assertEquals("air-scan hit channel=scan n=1 start actions=${AIR_SCAN_ACTIONS.size} aidl=true receiver=true rounds=2", hits.first())
        assertEquals(List(100) { "air-scan hit channel=aidl n=${it + 1} ac=0 left=null right=null fan=$it flow=0" }, hits.subList(1, 101))
        assertEquals("air-scan hit channel=airinfo n=1 windLevel=4", hits[101])
        car.clock.advance(AIR_SCAN_MS - 1)
        assertTrue(lines().none { it.startsWith("air-scan round") })
        car.clock.advance(1)
        assertTrue(lines().last().startsWith("air-scan round=1/2 aidl=100 airinfo=1 "))
        car.clock.advance(AIR_SCAN_MS)
        assertEquals("the last round and the stop both print", 3, lines().count { it.startsWith("air-scan round") })
        assertEquals(1, car.air.unregisters)
        assertEquals(1, car.unbinds)
        assertEquals(1, car.unregistrations)
        val before = lines().size
        car.clock.advance(AIR_SCAN_MS * 5)
        assertEquals(before, lines().size)
        assertEquals("air-scan stopped", scan.stop())
        assertEquals("a second stop releases nothing", 1, car.unbinds)
    }

    @Test fun refusedChannelsAreReportedAndNeverReleased() = scan { car, scan, lines ->
        car.registerResult = { throw IllegalStateException("x") }
        car.bindResult = { throw SecurityException("no") }
        assertEquals("air-scan started actions=${AIR_SCAN_ACTIONS.size} aidl=false receiver=false", scan.start())
        assertEquals(
            listOf("airinfo-err n=1 IllegalStateException", "aidl-bind-err n=1 SecurityException"),
            lines().filter { "-err" in it }.map { it.substringAfter("channel=") },
        )
        scan.stop()
        assertEquals(0, car.unbinds)
        assertEquals(0, car.unregistrations)
    }

    @Test fun aRestartReleasesTheOldScanFirst() = scan { car, scan, _ ->
        scan.start()
        car.connectAir()
        scan.start()
        assertEquals(1, car.air.unregisters)
        assertEquals(1, car.unbinds)
        assertEquals(1, car.receivers.size)
        car.connectAir()
        car.airBinds.last().onServiceDisconnected(null)
        scan.stop()
        assertEquals("a dead service is unbound, not called", 1, car.air.unregisters)
        assertEquals(2, car.unbinds)
    }
}
