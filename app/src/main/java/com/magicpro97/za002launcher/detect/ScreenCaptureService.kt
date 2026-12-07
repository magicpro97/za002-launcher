package com.magicpro97.za002launcher.detect

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Mirror is the screen at 1/5 scale; the detector stretches it to the model's own 320x320. */
const val CAPTURE_W = 320
const val CAPTURE_H = 144

data class Frame(val bitmap: Bitmap, val warnings: List<Warning>, val detectMs: Long)

/** Newest detected frame, read straight from Compose as snapshot state. */
object DetectionBus {
    var latest by mutableStateOf<Frame?>(null)
}

/**
 * Takes screen frames with MediaProjection so the stock 360 view (whatever app draws it) is captured
 * without touching the camera. One Allow tap in [DetectTestActivity] starts it.
 */
class ScreenCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.magicpro97.za002launcher.detect.START"
        const val ACTION_STOP = "com.magicpro97.za002launcher.detect.STOP"
        const val EXTRA_RESULT = "result"
        const val EXTRA_CODE = "code"
        private const val CHANNEL = "detect"
        private const val NOTIF_ID = 42
        private const val TAG = "Detect"
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var detector: FrameDetector? = null
    private var thread: HandlerThread? = null
    private lateinit var handler: Handler

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("detect").also { it.start() }
        handler = Handler(thread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(
            NOTIF_ID,
            notification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT)
        }
        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        if (data != null) start(code, data)
        return START_NOT_STICKY
    }

    private fun start(resultCode: Int, data: Intent) {
        if (virtualDisplay != null) return
        val manager = getSystemService(MediaProjectionManager::class.java) ?: return
        val mediaProjection = manager.getMediaProjection(resultCode, data) ?: return
        projection = mediaProjection
        mediaProjection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = stopSelf()
        }, handler)

        val reader = ImageReader.newInstance(CAPTURE_W, CAPTURE_H, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "za002-detect",
            CAPTURE_W,
            CAPTURE_H,
            resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler,
        )
        detector = FrameDetector(applicationContext)
        reader.setOnImageAvailableListener({ r -> onFrame(r) }, handler)
    }

    private fun onFrame(reader: ImageReader) {
        val image = reader.acquireLatestImage() ?: return
        try {
            val bitmap = image.toBitmap()
            val started = SystemClock.elapsedRealtime()
            val warnings = detector?.detect(bitmap).orEmpty()
            DetectionBus.latest = Frame(bitmap, warnings, SystemClock.elapsedRealtime() - started)
        } catch (e: IllegalStateException) {
            // Image too long in flight / closed under us: drop this frame, the next one is 100 ms away.
            Log.w(TAG, "frame dropped: ${e.message}")
        } finally {
            image.close()
        }
    }

    private fun Image.toBitmap(): Bitmap {
        val plane = planes[0]
        val rowStridePx = plane.rowStride / plane.pixelStride
        val padded = Bitmap.createBitmap(rowStridePx, height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        return if (rowStridePx == width) padded else Bitmap.createBitmap(padded, 0, 0, width, height)
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Cảnh báo", NotificationManager.IMPORTANCE_LOW),
            )
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Đang nhận diện")
            .setContentText("Camera 360 → người / xe 2 bánh / xe 4 bánh")
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        virtualDisplay?.release()
        projection?.stop()
        detector?.close()
        thread?.quitSafely()
        DetectionBus.latest = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
