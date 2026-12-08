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
import com.magicpro97.za002launcher.AppLog
import com.magicpro97.za002launcher.LogMirror
import java.io.File

/** Mirror is the screen at 1/5 scale; the detector stretches it to the model's own 320x320. */
const val CAPTURE_W = 320
const val CAPTURE_H = 144

/** One heartbeat line every this many ms: proves the model runs on real frames, not on a blank bus. */
const val DETECT_HEARTBEAT_MS = 10_000L

/** The model runs at most 3x a second; the reader feeds faster than the unit can cool. */
const val DETECT_INTERVAL_MS = 334L

/**
 * Set by [com.magicpro97.za002launcher.MainActivity]: true while the launcher window is the visible
 * one. Its centre pane draws a still VF3, and a detector pointed at that drawing answers "Xe 4 bánh
 * ~5 m" forever - the bug the owner reported from the car.
 */
object LauncherWindow {
    @Volatile var visible = false
}

/**
 * One analysed frame. The badge on the launcher reads [warnings] only; ghosts, trails and lane are
 * for the camera overlay.
 */
data class Frame(
    val bitmap: Bitmap,
    val tracks: List<Track>,
    val ghosts: List<Ghost>,
    val lane: LaneFit?,
    val detectMs: Long,
) {
    val warnings: List<Warning> get() = tracks.map { it.warning }
    val scene: Scene get() = Scene(tracks, ghosts)
}

/** Newest detected frame, read straight from Compose as snapshot state. */
object DetectionBus {
    var latest by mutableStateOf<Frame?>(null)
}

/**
 * Takes screen frames with MediaProjection so the stock 360 view (whatever app draws it) is captured
 * without touching the camera. One Allow tap grants the session; it then lives for the whole process,
 * because the launcher is paused exactly when the 360 view is on screen - stopping on pause was why
 * the car never saw a single detection.
 */
class ScreenCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.magicpro97.za002launcher.detect.START"
        const val ACTION_STOP = "com.magicpro97.za002launcher.detect.STOP"
        const val EXTRA_RESULT = "result"
        const val EXTRA_CODE = "code"

        /** Why the launcher stopped the session, echoed into `cap stopped why=`. */
        const val EXTRA_WHY = "why"
        private const val CHANNEL = "detect"
        private const val NOTIF_ID = 42
        private const val TAG = "Detect"

        /** Skip reasons, echoed into `detect skip=`. */
        private const val WHY_LAUNCHER = "launcher-visible"
        private const val WHY_STATIC = "static"
    }

    /** The same 15-minute probe log the launcher writes, so cap/detect lines land beside the rest. */
    private val appLog by lazy { AppLog(File(filesDir, "logs"), LogMirror(this)::mirror) }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var detector: FrameDetector? = null
    private var thread: HandlerThread? = null
    private lateinit var handler: Handler

    private val tracker = Tracker()
    private val lanes = LaneStabilizer()

    /** Heartbeat counters: model runs, decision skips, boxes and ids on the last run, lane state. */
    private var frames = 0
    private var skipped = 0
    private var lastObjs = 0
    private var laneShown = false
    private var stopLogged = false

    /** 3 fps cap, and the luma hash of the last analysed frame to skip a frozen picture. */
    private var lastDetectMs = 0L
    private var lastSignature = 0L
    private var skipWhy: String? = null
    private var gray = IntArray(0)

    private val heartbeat = object : Runnable {
        override fun run() {
            log(
                "detect frames=$frames skipped=$skipped objs=$lastObjs ids=${tracker.issuedIds} " +
                    "lane=${if (laneShown) "ok" else "off"} calib=none",
            )
            handler.postDelayed(this, DETECT_HEARTBEAT_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("detect").also { it.start() }
        handler = Handler(thread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            log("cap stopped why=${intent.getStringExtra(EXTRA_WHY) ?: "stop requested"}")
            stopLogged = true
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
        val metrics = resources.displayMetrics
        log("cap started display=${metrics.widthPixels}x${metrics.heightPixels}")
        handler.postDelayed(heartbeat, DETECT_HEARTBEAT_MS)
    }

    private fun onFrame(reader: ImageReader) {
        val image = reader.acquireLatestImage() ?: return
        try {
            val now = SystemClock.elapsedRealtime()
            // 3 fps cap, checked before any pixel work: the reader itself fires at screen rate.
            if (now - lastDetectMs < DETECT_INTERVAL_MS) return
            if (LauncherWindow.visible) {
                skipped++
                if (skipWhy != WHY_LAUNCHER) {
                    skipWhy = WHY_LAUNCHER
                    log("detect skip=$WHY_LAUNCHER")
                }
                // The launcher's own VF3 drawing is not traffic: drop the badge with the frame.
                if (DetectionBus.latest != null) DetectionBus.latest = null
                return
            }
            val bitmap = image.toBitmap()
            val luma = luma(bitmap)
            val signature = signature(luma, bitmap.width, bitmap.height)
            if (signature == lastSignature) {
                skipped++
                if (skipWhy != WHY_STATIC) {
                    skipWhy = WHY_STATIC
                    log("detect skip=$WHY_STATIC")
                }
                return
            }
            lastSignature = signature
            lastDetectMs = now
            skipWhy = null

            val started = SystemClock.elapsedRealtime()
            val warnings = detector?.detect(bitmap).orEmpty()
            val scene = tracker.update(warnings, now)
            val lane = lanes.update(findLane(luma, bitmap.width, bitmap.height))
            DetectionBus.latest = Frame(
                bitmap, scene.tracks, scene.ghosts, lane, SystemClock.elapsedRealtime() - started,
            )
            frames++
            lastObjs = scene.tracks.size
            laneShown = lane != null
        } catch (e: IllegalStateException) {
            // Image too long in flight / closed under us: drop this frame, the next one is 333 ms away.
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

    /** 8-bit luma in the reused buffer: lane detection and the frozen-frame hash share one pass. */
    private fun luma(bitmap: Bitmap): IntArray {
        val w = bitmap.width
        val h = bitmap.height
        if (gray.size != w * h) gray = IntArray(w * h)
        bitmap.getPixels(gray, 0, w, 0, 0, w, h)
        for (i in gray.indices) {
            val c = gray[i]
            gray[i] = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
        return gray
    }

    /** 16x8 sampled luma, quantised to 16 levels: a frozen screen repeats this exactly. */
    private fun signature(luma: IntArray, w: Int, h: Int): Long {
        var hash = 7L
        for (gy in 0 until 8) {
            val y = gy * (h - 1) / 7
            for (gx in 0 until 16) {
                val x = gx * (w - 1) / 15
                hash = hash * 31 + luma[y * w + x] / 16
            }
        }
        return hash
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
        handler.removeCallbacks(heartbeat)
        // A session the system ended (consent revoked, projection stopped) still gets its line.
        if (!stopLogged) log("cap stopped why=projection ended")
        stopLogged = true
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

    /** One probe line into the same file log the launcher writes; logcat gets it too. */
    private fun log(text: String) {
        Log.i(TAG, text)
        appLog.writeProbe(text)
    }
}
