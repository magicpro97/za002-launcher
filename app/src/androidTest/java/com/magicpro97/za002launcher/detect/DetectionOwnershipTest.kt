package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.di.appEntryPoints
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.domain.adas.LaneDeparture
import com.magicpro97.za002launcher.domain.adas.LaneDepartureSide
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.tensorflow.lite.Interpreter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class DetectionOwnershipTest {
    @Test
    fun obsoleteGenerationCannotPublishOrClearASuccessorFrame() {
        val detectionBus = InstrumentationRegistry.getInstrumentation().targetContext.appEntryPoints().detectionBus()
        val old = detectionBus.beginSession()
        val released = CountDownLatch(1)
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val frame = Frame(bitmap, emptyList(), emptyList(), null, 0, 10f, null)
        val worker = thread {
            check(released.await(5, TimeUnit.SECONDS))
            detectionBus.publish(old, frame)
            detectionBus.publish(old, null)
            detectionBus.publishLane(old, null)
        }
        val next = detectionBus.beginSession()
        try {
            detectionBus.publish(next, frame)
            val warning = LaneDeparture(LaneDepartureSide.LEFT, 123L)
            detectionBus.publishLane(next, warning)
            released.countDown()
            worker.join(5_000)
            assertFalse(worker.isAlive)
            assertSame(frame, detectionBus.latest)
            assertSame(warning, detectionBus.laneDeparture.value)
        } finally {
            released.countDown()
            worker.join(5_000)
            detectionBus.publish(next, null)
            detectionBus.publishLane(next, null)
            bitmap.recycle()
        }
    }

    @Test
    fun detectorConstructionClosesInterpreterWhenSetupFails() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var opened: Interpreter? = null
        val injected = IllegalArgumentException("detector setup fault")
        val thrown = assertThrows(IllegalArgumentException::class.java) {
            FrameDetector(context, 1) {
                opened = it
                throw injected
            }
        }
        assertSame(injected, thrown)
        assertThrows(IllegalStateException::class.java) { checkNotNull(opened).getInputTensor(0) }
    }
}
