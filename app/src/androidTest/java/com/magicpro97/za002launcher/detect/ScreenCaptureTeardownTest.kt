package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.di.appEntryPoints
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.tensorflow.lite.Interpreter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ScreenCaptureTeardownTest {
    @Test
    fun destroyReleasesResourcesAcquiredByAnInFlightDetectTask() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val detectionBus = context.appEntryPoints().detectionBus()
        val service = ScreenCaptureService()
        val attach = ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
            .apply { isAccessible = true }
        instrumentation.runOnMainSync {
            attach.invoke(service, context)
            service.onCreate()
        }
        val handler = service.field("handler").get(service) as Handler
        val owner = handler.looper.thread
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        var detector: FrameDetector? = null
        var interpreter: Interpreter? = null
        var reader: ImageReader? = null
        var surface: Surface? = null
        var bitmap: Bitmap? = null
        var setupFailure: Throwable? = null
        var destroyed = false
        try {
            check(handler.post {
                entered.countDown()
                try {
                    check(resume.await(5, TimeUnit.SECONDS))
                    val activeDetector = FrameDetector(context, 1)
                    detector = activeDetector
                    interpreter = FrameDetector::class.java.getDeclaredField("interpreter")
                        .apply { isAccessible = true }.get(activeDetector) as Interpreter
                    val activeReader = ImageReader.newInstance(16, 16, PixelFormat.RGBA_8888, 2)
                    reader = activeReader
                    surface = activeReader.surface
                    bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                    service.field("detector").set(service, activeDetector)
                    service.field("imageReader").set(service, reader)
                    service.field("farTileBitmap").set(service, bitmap)
                    detectionBus.latest = Frame(bitmap, emptyList(), emptyList(), null, 0)
                } catch (failure: Throwable) {
                    setupFailure = failure
                }
            })
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync { service.onDestroy() }
            destroyed = true
            resume.countDown()
            owner.join(5_000)
            assertFalse("detect owner did not exit", owner.isAlive)
            setupFailure?.let { throw AssertionError("detect setup failed", it) }
            assertNotNull(interpreter)
            assertThrows(IllegalStateException::class.java) { checkNotNull(interpreter).getInputTensor(0) }
            assertFalse("ImageReader surface is still valid", checkNotNull(surface).isValid)
            assertTrue("late bitmap was recycled", checkNotNull(bitmap).isRecycled)
            assertNull("late publication was cleared after the last task", detectionBus.latest)
            assertFalse(service.field("screenReceiverRegistered").getBoolean(service))
        } finally {
            resume.countDown()
            if (!destroyed) instrumentation.runOnMainSync { service.onDestroy() }
            owner.join(5_000)
            if (service.field("detector").get(service) != null) detector?.close()
            if (service.field("imageReader").get(service) != null) reader?.close()
            bitmap?.takeUnless(Bitmap::isRecycled)?.recycle()
            detectionBus.latest = null
        }
    }

    private fun ScreenCaptureService.field(name: String) =
        javaClass.getDeclaredField(name).apply { isAccessible = true }
}
