package com.magicpro97.za002launcher.detect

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
        val old = DetectionBus.beginSession()
        val released = CountDownLatch(1)
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val frame = Frame(bitmap, emptyList(), emptyList(), null, 0, 10f, null)
        val worker = thread {
            check(released.await(5, TimeUnit.SECONDS))
            DetectionBus.publish(old, frame)
            DetectionBus.publish(old, null)
            DetectionBus.publishLane(old, null)
        }
        val next = DetectionBus.beginSession()
        try {
            DetectionBus.publish(next, frame)
            val warning = LaneDeparture(LaneDepartureSide.LEFT, 123L)
            DetectionBus.publishLane(next, warning)
            released.countDown()
            worker.join(5_000)
            assertFalse(worker.isAlive)
            assertSame(frame, DetectionBus.latest)
            assertSame(warning, DetectionBus.laneDeparture.value)
        } finally {
            released.countDown()
            worker.join(5_000)
            DetectionBus.publish(next, null)
            DetectionBus.publishLane(next, null)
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
