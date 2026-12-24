package com.magicpro97.za002launcher.detect

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.os.Handler
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.magicpro97.za002launcher.detect.gl.CameraGlEngine
import com.magicpro97.za002launcher.detect.gl.GlLayoutMode
import com.magicpro97.za002launcher.detect.gl.GlRenderSpec
import com.magicpro97.za002launcher.detect.gl.GlTargetId
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class CameraGlOwnershipTest {
    @Test
    fun rejectedDetachAfterCloseStillReleasesOnlyAfterTheGlThreadDrains() {
        val engine = CameraGlEngine()
        val old = TrackedTexture()
        val replacement = TrackedTexture()
        val entered = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        try {
            attach(engine, old)
            engine.onGlThread { entered.countDown(); releaseWorker.await(5, TimeUnit.SECONDS) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            engine.close()
            assertFalse(engine.handler().post {})
            assertFalse(engine.detachTargetSync(GlTargetId.HOME_AR, old))
            assertEquals(0, old.releases.get())
            attach(engine, replacement)
        } finally {
            engine.close()
            releaseWorker.countDown()
            engine.awaitExit()
            replacement.release()
        }
        assertEquals(1, old.releases.get())
        assertEquals(0, engine.targetCount())
    }

    @Test
    fun timedOutDetachAndSameIdReplacementFollowFifo() {
        val engine = CameraGlEngine()
        val old = TrackedTexture()
        val replacement = TrackedTexture()
        val entered = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        try {
            attach(engine, old)
            engine.onGlThread { entered.countDown(); releaseWorker.await(5, TimeUnit.SECONDS) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertFalse(engine.detachTargetSync(GlTargetId.HOME_AR, old))
            attach(engine, replacement)
            releaseWorker.countDown()
            engine.drain()
            assertEquals(1, old.releases.get())
            assertEquals(1, engine.targetCount())
            assertTrue(engine.detachTargetSync(GlTargetId.HOME_AR, replacement, 5_000))
            assertEquals(0, replacement.releases.get())
        } finally {
            engine.close()
            releaseWorker.countDown()
            engine.awaitExit()
            replacement.release()
        }
        assertEquals(1, replacement.releases.get())
    }

    @Test
    fun interruptedQueuedUploadLetsCallerRecycleAndCannotReopenAfterClose() {
        val engine = CameraGlEngine()
        val entered = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        var uploadResult: Boolean? = null
        var interruptRestored = false
        var caller: Thread? = null
        try {
            engine.onGlThread { entered.countDown(); releaseWorker.await(5, TimeUnit.SECONDS) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            caller = thread {
                uploadResult = engine.uploadFallbackMosaic(bitmap)
                interruptRestored = Thread.currentThread().isInterrupted
                bitmap.recycle()
            }
            caller.interrupt()
            caller.join(3_000)
            assertFalse(caller.isAlive)
            assertEquals(false, uploadResult)
            assertTrue(interruptRestored)
            engine.close()
            assertNull(engine.prepareCameraInput(16, 16))
        } finally {
            engine.close()
            releaseWorker.countDown()
            engine.awaitExit()
            caller?.join(5_000)
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    @Test
    fun runningBitmapUploadKeepsBorrowAcrossInterruptAndTimeout() {
        for (interrupt in listOf(true, false)) {
            val engine = CameraGlEngine()
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            val reading = CountDownLatch(1)
            val allowRead = CountDownLatch(1)
            val returned = CountDownLatch(1)
            val observedLiveBitmap = CountDownLatch(1)
            val sync = CameraGlEngine::class.java.getDeclaredMethod("sync", Function0::class.java)
                .apply { isAccessible = true }
            val upload = {
                reading.countDown()
                check(allowRead.await(10, TimeUnit.SECONDS))
                if (!bitmap.isRecycled) {
                    bitmap.getPixel(0, 0)
                    observedLiveBitmap.countDown()
                }
            }
            var callerFailure: Throwable? = null
            val caller = thread {
                try {
                    sync.invoke(engine, upload)
                    assertEquals(interrupt, Thread.currentThread().isInterrupted)
                } catch (failure: Throwable) {
                    callerFailure = failure
                } finally {
                    bitmap.recycle()
                    returned.countDown()
                }
            }
            try {
                assertTrue(reading.await(5, TimeUnit.SECONDS))
                if (interrupt) caller.interrupt()
                val until = SystemClock.elapsedRealtime() + 7_000
                while (caller.state != Thread.State.WAITING && returned.count > 0 &&
                    SystemClock.elapsedRealtime() < until
                ) SystemClock.sleep(5)
                assertEquals(Thread.State.WAITING, caller.state)
                assertEquals("caller returned before the GL owner finished borrowing the bitmap", 1L, returned.count)
            } finally {
                allowRead.countDown()
                caller.join(5_000)
                engine.close()
                engine.awaitExit()
            }
            callerFailure?.let { throw AssertionError("GL upload caller failed", it) }
            assertEquals(0L, observedLiveBitmap.count)
            assertEquals(0L, returned.count)
            assertTrue(bitmap.isRecycled)
        }
    }

    private fun attach(engine: CameraGlEngine, texture: SurfaceTexture) {
        val map = CameraMap.from(listOf(0, 1, 2, 3), listOf(0, 0, 0, 0))
        val spec = GlRenderSpec(GlLayoutMode.SINGLE, CameraFeedMode.QUAD_2X2, map)
        engine.attachTarget(GlTargetId.HOME_AR, texture, 16, 16, spec)
    }

    private class TrackedTexture : SurfaceTexture(false) {
        val releases = AtomicInteger()
        override fun release() {
            releases.incrementAndGet()
            super.release()
        }
    }
}

internal fun CameraGlEngine.handler(): Handler = field("handler") as Handler

internal fun CameraGlEngine.onGlThread(action: () -> Unit) {
    check(handler().post(action))
}

internal fun CameraGlEngine.drain() {
    val ran = CountDownLatch(1)
    onGlThread { ran.countDown() }
    check(ran.await(5, TimeUnit.SECONDS))
}

internal fun CameraGlEngine.awaitExit() {
    val owner = field("thread") as Thread
    owner.join(5_000)
    check(!owner.isAlive) { "GL owner ${owner.id} did not exit" }
}

internal fun CameraGlEngine.targetCount(): Int = (field("targets") as Map<*, *>).size

private fun CameraGlEngine.field(name: String): Any =
    javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)!!
