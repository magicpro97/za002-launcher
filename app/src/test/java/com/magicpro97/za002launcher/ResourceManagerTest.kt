package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.thermal.ThermalTier.*
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Test

class ResourceManagerTest {
    @Test fun repeatedStartsShareOneMonitorUntilCompletion() {
        val monitor = ResourceMonitor()
        val jobs = mutableListOf<kotlinx.coroutines.CompletableJob>()
        repeat(2) { monitor.startOnce { Job().also(jobs::add) } }
        assertEquals(1, jobs.size)
        jobs.single().complete()
        monitor.startOnce { Job().also(jobs::add) }
        assertEquals(2, jobs.size)
        jobs.last().cancel()
    }

    @Test fun trimDoesNotConfuseHiddenWithLowRam() {
        assertEquals(NORMAL, trimPressure(20))
        assertEquals(NORMAL, trimPressure(5))
        for (level in listOf(10, 40, 60)) assertEquals(REDUCED, trimPressure(level))
        for (level in listOf(15, 80)) assertEquals(SUSPENDED, trimPressure(level))
    }

    @Test fun processBudgetIncludesNativeMemory() {
        fun at(mib: Long) = memoryPressure(mib * 1024, Long.MAX_VALUE, 0, false)
        assertEquals(NORMAL, at(319))
        assertEquals(REDUCED, at(320))
        assertEquals(REDUCED, at(511))
        assertEquals(SUSPENDED, at(512))
    }

    @Test fun systemReserveIsRelativeToDeviceThreshold() {
        val mb = 1024L * 1024
        fun at(free: Long, low: Boolean = false) = memoryPressure(0, free * mb, 100 * mb, low)
        assertEquals(NORMAL, at(229))
        assertEquals(REDUCED, at(228))
        assertEquals(SUSPENDED, at(100))
        assertEquals(SUSPENDED, at(512, true))
    }

    @Test fun simultaneousStartsLaunchOneJob() {
        val monitor = ResourceMonitor()
        val barrier = java.util.concurrent.CyclicBarrier(4)
        val launches = java.util.concurrent.atomic.AtomicInteger()
        val job = Job()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            List(4) {
                pool.submit {
                    barrier.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    monitor.startOnce { launches.incrementAndGet(); job }
                }
            }.forEach { it.get(10, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(1, launches.get())
        } finally {
            job.cancel()
            pool.shutdownNow()
        }
    }
}
