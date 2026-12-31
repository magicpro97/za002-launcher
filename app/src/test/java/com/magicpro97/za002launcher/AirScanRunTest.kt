package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.diagnostics.AIR_SCAN_ACTIONS
import com.magicpro97.za002launcher.data.diagnostics.AIR_SCAN_MS
import com.magicpro97.za002launcher.data.diagnostics.AirScan
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Diagnostic scan observes broadcasts/mirrors only; runtime owns the sole AIDL callback. */
class AirScanRunTest {
    private fun scan(block: (CarSignalsHarness, AirScan, () -> List<String>) -> Unit) {
        val dir = Files.createTempDirectory("airscan").toFile()
        try {
            CarSignalsHarness().use { car ->
                block(car, AirScan(car.context, AppLog(dir))) {
                    dir.walk().filter { it.isFile }.flatMap { it.readLines() }.map { it.substringAfter("tag=carprobe ") }.toList()
                }
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun countsEveryBroadcastAndReportsOnceAMinuteWithoutSecondBinder() = scan { car, scan, lines ->
        assertEquals("air-scan start scheduled", scan.start(rounds = 2))
        car.clock.advance(0)
        assertEquals(0, car.airBinds.size)
        repeat(100) { car.broadcast("ACTION_AIR_INFO", "KEY_VALUE_WIND_LEVEL" to it) }
        val hits = lines().filter { it.startsWith("air-scan hit") }
        assertEquals("air-scan hit channel=scan n=1 start actions=${AIR_SCAN_ACTIONS.size} aidl=unavailable receiver=true rounds=2", hits.first())
        assertEquals(List(100) { "air-scan hit channel=airinfo n=${it + 1} windLevel=$it" }, hits.drop(1))
        car.clock.advance(AIR_SCAN_MS - 1)
        assertTrue(lines().none { it.startsWith("air-scan round") })
        car.clock.advance(1)
        assertTrue(lines().last().startsWith("air-scan round=1/2 aidl=unavailable airinfo=100 "))
        car.clock.advance(AIR_SCAN_MS)
        assertEquals(3, lines().count { it.startsWith("air-scan round") })
        assertEquals(0, car.unbinds)
        assertEquals(1, car.unregistrations)
        val before = lines().size
        car.clock.advance(AIR_SCAN_MS * 5)
        assertEquals(before, lines().size)
        scan.stop()
        car.clock.advance(0)
        assertEquals(1, car.unregistrations)
    }

    @Test fun refusedChannelIsReportedAndNeverReleased() = scan { car, scan, lines ->
        car.registerResult = { throw IllegalStateException("x") }
        scan.start()
        car.clock.advance(0)
        assertTrue(lines().any { it.contains("airinfo-err n=1 IllegalStateException") })
        assertTrue(lines().any { it.contains("aidl=unavailable receiver=false") })
        scan.stop()
        car.clock.advance(0)
        assertEquals(0, car.airBinds.size)
        assertEquals(0, car.unregistrations)
    }

    @Test fun pendingCommandsCoalesceAndRetiredReceiverCannotCount() = scan { car, scan, lines ->
        repeat(1000) { scan.start() }
        car.clock.advance(0)
        assertEquals(1, car.registrations)
        val old = car.receivers.single()
        repeat(1000) { scan.start() }
        old.onReceive(car.context, android.content.Intent("ACTION_AIR_INFO").withExtras(android.os.Bundle().apply { put("KEY_VALUE_WIND_LEVEL", 99) }))
        car.clock.advance(0)
        assertEquals(2, car.registrations)
        old.onReceive(car.context, android.content.Intent("ACTION_AIR_INFO").withExtras(android.os.Bundle().apply { put("KEY_VALUE_WIND_LEVEL", 98) }))
        assertTrue(lines().none { it.contains("windLevel=99") || it.contains("windLevel=98") })
        scan.stop()
        car.clock.advance(0)
    }

    @Test fun blockedStartCannotReviveAfterStopOrMixRestart() = scan { car, scan, lines ->
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        car.registerResult = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        scan.start()
        val worker = thread { car.clock.runOneDue() }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            scan.stop()
            scan.start()
            car.registerResult = {}
        } finally {
            release.countDown()
            worker.join(5_000)
        }
        car.clock.advance(0)
        assertEquals(2, car.registrations)
        assertEquals(1, car.unregistrations)
        assertEquals(1, car.receivers.size)
        assertEquals(1, lines().count { it.contains("start actions=") })
        car.broadcast("ACTION_AIR_INFO", "KEY_VALUE_WIND_LEVEL" to 7)
        assertTrue(lines().last().contains("channel=airinfo n=1 windLevel=7"))
        scan.stop()
        car.clock.advance(0)
        assertEquals(2, car.unregistrations)
    }

    @Test fun aRestartReleasesTheOldScanFirst() = scan { car, scan, _ ->
        scan.start()
        car.clock.advance(0)
        scan.start()
        car.clock.advance(0)
        assertEquals(1, car.unregistrations)
        assertEquals(1, car.receivers.size)
        scan.stop()
        car.clock.advance(0)
        assertEquals(0, car.airBinds.size)
        assertEquals(2, car.unregistrations)
    }
}
