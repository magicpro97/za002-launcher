package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.domain.Vf3CanFrame
import com.magicpro97.za002launcher.domain.camera.CameraMap
import org.junit.Assert.*
import org.junit.Test

class ParkPreviewTest {
    private val frame = Vf3CanFrame(0, "P", true, 0, false, false, null, null, false, false,
        false, null, null, null, false, false, false, false, false, false)
    private val lock = DrivingLock()
    private fun tick(at: Long, raw: Vf3CanFrame = frame) =
        lock.updateDriving(raw, frame, at).let { lock.driving.value!! }

    @Test fun invalidLatchRevokesEvenIfNextFrameRecoversBeforeRedraw() {
        val ms = 1_000_000L
        for (sensor in listOf(9000L, 10000L, 0L, -1L, 10101L, 10001L)) {
            val clock = TrialFrameClock()
            clock.latch(10000 * ms, 0, 10000 * ms, true)
            val entry = clock.generation
            // Repainting without updateTexImage keeps the 100 ms old valid frame.
            assertEquals(100L, 10100 - clock.frameMs)
            assertEquals(entry, clock.generation)
            clock.latch(sensor * ms, 10000 * ms, 10100 * ms, sensor != 10001L)
            assertEquals("sensor=$sensor", 0L, clock.frameMs)
            clock.latch(10200 * ms, 10000 * ms, 10200 * ms, true)
            assertEquals(10200L, clock.frameMs)
            assertNotEquals(entry, clock.generation)
        }
    }

    @Test fun freshLatchesKeepGenerationUntilExactDeadline() {
        val clock = TrialFrameClock()
        val entry = clock.generation
        clock.latch(10_000_000_000, 0, 10_499_999_999, true)
        assertEquals(10000L, clock.frameMs)
        assertEquals(entry, clock.generation)
        clock.latch(10_001_000_000, 10_000_000_000, 10_501_000_000, true)
        assertEquals(0L, clock.frameMs)
        assertNotEquals(entry, clock.generation)
    }

    @Test fun interruptionsInvalidateEvenAfterRepark() {
        assertFalse(previewReady(null, 0))
        for (i in 0L..800L step 200) assertFalse(previewReady(tick(i), i))
        val p = tick(1000)
        assertTrue(previewReady(p, 1499))
        assertFalse(previewReady(p, 1500))
        assertFalse(previewReady(p, 999))
        for (bad in listOf(frame.copy(turnLeft = true), frame.copy(turnRight = true),
            frame.copy(hazard = true), frame.copy(gear = "R"), frame.copy(speedKmh = 1))) {
            val start = lock.driving.value!!
            val now = start.atMs + 100
            assertFalse(previewReady(tick(now, bad), now))
            for (i in 100L..1100L step 100) tick(now+i)
            assertTrue(previewReady(lock.driving.value, now+1100))
            assertFalse(previewReady(lock.driving.value, now+1100, start))
        }
        val at = lock.driving.value!!.atMs + 500
        assertFalse(previewReady(tick(at), at))
        lock.clear()
        assertFalse(previewReady(lock.driving.value, at))
    }

    @Test fun actualTrialIsBoundToMapAndCancellable() {
        assertNull(previewLookup(CameraMap.DEFAULT) { true })
        assertNull(previewLookup(previewMap) { false })
        val grid = checkNotNull(previewLookup(previewMap) { true })
        assertEquals(-1, grid.index(133,180))
        for ((q, xy) in listOf(133 to 18, 133 to 341, 13 to 180, 252 to 180).withIndex()) {
            val raw = grid.index(xy.first,xy.second)
            assertTrue(raw >= 0)
            assertEquals(q, raw % 1280 / 640 + 2 * (raw / 1280 / 360))
        }
    }
}
