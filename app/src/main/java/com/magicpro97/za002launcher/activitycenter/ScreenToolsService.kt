package com.magicpro97.za002launcher.activitycenter

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.MediaStore
import com.magicpro97.za002launcher.work.OwnedMedia
import com.magicpro97.za002launcher.work.StorageQuota
import com.magicpro97.za002launcher.work.pruneMedia
import java.io.FilterOutputStream
import java.io.IOException
import android.util.DisplayMetrics
import android.view.WindowManager
import com.magicpro97.za002launcher.data.AppLog
import dagger.hilt.android.AndroidEntryPoint
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Dedicated foreground service for Quick Screenshot and Quick Screen Record using standard
 * Android 10 `MediaProjection`.
 *
 * CRITICAL ISOLATION: completely separate from [com.magicpro97.za002launcher.detect.ScreenCaptureService]
 * so capturing a screenshot or recording video NEVER tears down, pauses, or disrupts the live
 * Camera2 ADAS pipeline.
 */
@AndroidEntryPoint
class ScreenToolsService : Service() {

    @Inject lateinit var screenToolsRepo: ScreenToolsRepository
    @Inject lateinit var appLog: AppLog

    private var workerThread: HandlerThread? = null
    private lateinit var workerHandler: Handler

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null
    private var outputPfd: ParcelFileDescriptor? = null
    private var recordingUri: Uri? = null

    private val screenshotCaptured = AtomicBoolean(false)
    private var activeRecording = false

    private val screenshotTimeoutRunnable = Runnable {
        if (screenshotCaptured.compareAndSet(false, true)) {
            appLog.writeProbe("tools screenshot timeout")
            releaseProjectionResources()
            screenToolsRepo.markFailed("Chụp màn hình hết thời gian chờ")
            stopSelf()
        }
    }

    private val recordTickRunnable = object : Runnable {
        override fun run() {
            if (!activeRecording) return
            val reachedCap = screenToolsRepo.tickRecordingSecond()
            if (reachedCap) {
                appLog.writeProbe("tools record auto-stop reason=max-10min")
                stopRecordingAndSave("Đã dừng quay (giới hạn 10 phút)")
            } else {
                workerHandler.postDelayed(this, 1_000L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        workerThread = HandlerThread("screen-tools").also { it.start() }
        workerHandler = Handler(workerThread!!.looper)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_STOP_RECORD -> {
                workerHandler.post {
                    if (activeRecording) {
                        stopRecordingAndSave("Đã lưu video quay màn hình")
                    } else {
                        stopSelf()
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_SCREENSHOT -> {
                promoteForeground("Đang chụp màn hình…")
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = intent.extractProjectionIntent()
                if (code != Activity.RESULT_OK || data == null) {
                    screenToolsRepo.markFailed("Chưa được cấp quyền chụp màn hình")
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!screenToolsRepo.tryBeginScreenshot()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                workerHandler.post { runScreenshot(code, data) }
                return START_NOT_STICKY
            }
            ACTION_START_RECORD -> {
                promoteForeground("Đang quay màn hình…")
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = intent.extractProjectionIntent()
                if (code != Activity.RESULT_OK || data == null) {
                    screenToolsRepo.markFailed("Chưa được cấp quyền quay màn hình")
                    stopSelf()
                    return START_NOT_STICKY
                }
                val freeBytes = queryAvailableStorageBytes()
                if (screenToolsRepo.tryBeginRecording(freeBytes).isFailure) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                workerHandler.post { runStartRecording(code, data) }
                return START_NOT_STICKY
            }
            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    private fun runScreenshot(resultCode: Int, data: Intent) {
        screenshotCaptured.set(false)
        val (width, height, densityDpi) = queryRealDisplayMetrics()
        val mediaProjection = obtainProjection(resultCode, data)
        if (mediaProjection == null) {
            screenToolsRepo.markFailed("Không khởi tạo được MediaProjection")
            stopSelf()
            return
        }
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener(
            { r -> handleScreenshotFrame(r, width, height) },
            workerHandler,
        )
        val vd = runCatching {
            mediaProjection.createVirtualDisplay(
                "za002-screenshot",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                workerHandler,
            )
        }.onFailure { err ->
            appLog.writeProbe("tools screenshot vd-fail ${err.javaClass.simpleName}: ${err.message}")
        }.getOrNull()
        if (vd == null) {
            releaseProjectionResources()
            screenToolsRepo.markFailed("Không tạo được khung chụp màn hình")
            stopSelf()
            return
        }
        virtualDisplay = vd
        workerHandler.postDelayed(screenshotTimeoutRunnable, SCREENSHOT_TIMEOUT_MS)
    }

    private fun handleScreenshotFrame(reader: ImageReader, width: Int, height: Int) {
        if (!screenshotCaptured.compareAndSet(false, true)) return
        workerHandler.removeCallbacks(screenshotTimeoutRunnable)
        screenToolsRepo.markSaving()
        val image = runCatching { reader.acquireLatestImage() }.getOrNull()
        if (image == null) {
            releaseProjectionResources()
            screenToolsRepo.markFailed("Không đọc được ảnh chụp màn hình")
            stopSelf()
            return
        }
        var rawBitmap: Bitmap? = null
        var croppedBitmap: Bitmap? = null
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width
            val paddedWidth = width + if (pixelStride > 0) rowPadding / pixelStride else 0
            rawBitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
            rawBitmap.copyPixelsFromBuffer(buffer)
            val finalBitmap = if (paddedWidth > width) {
                Bitmap.createBitmap(rawBitmap, 0, 0, width, height).also { croppedBitmap = it }
            } else {
                rawBitmap
            }
            val fileName = LocalDateTime.now().screenshotFileName()
            val saved = saveScreenshotToMediaStore(finalBitmap, fileName)
            if (saved) {
                appLog.writeProbe("tools screenshot saved=$fileName ${width}x${height}")
                screenToolsRepo.markCompleted("Đã lưu ảnh chụp màn hình")
            } else {
                screenToolsRepo.markFailed("Không lưu được ảnh chụp màn hình")
            }
        } catch (err: Throwable) {
            appLog.writeProbe("tools screenshot err=${err.javaClass.simpleName}: ${err.message}")
            screenToolsRepo.markFailed("Lỗi chụp màn hình")
        } finally {
            try { image.close() } catch (_: Throwable) {}
            try { croppedBitmap?.recycle() } catch (_: Throwable) {}
            try { rawBitmap?.recycle() } catch (_: Throwable) {}
            releaseProjectionResources()
            stopSelf()
        }
    }

    private fun saveScreenshotToMediaStore(bitmap: Bitmap, displayName: String): Boolean =
        synchronized(StorageQuota.SCREENSHOTS) { saveScreenshotWithinQuota(bitmap, displayName) }

    private fun saveScreenshotWithinQuota(bitmap: Bitmap, displayName: String): Boolean {
        if (!canReserveMedia(StorageQuota.SCREENSHOTS, SCREENSHOT_RESERVE_BYTES)) return false
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, SCREENSHOT_RELATIVE_DIR)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        return try {
            contentResolver.openOutputStream(uri)?.use { out ->
                val limited = object : FilterOutputStream(out) {
                    private var remaining = SCREENSHOT_RESERVE_BYTES
                    override fun write(b: Int) {
                        checkSpace(1)
                        out.write(b)
                    }
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        checkSpace(len)
                        out.write(b, off, len)
                    }
                    private fun checkSpace(len: Int) {
                        if (len > remaining) throw IOException("Screenshot exceeds quota reservation")
                        remaining -= len
                    }
                }
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, limited)) {
                    throw IllegalStateException("PNG compress returned false")
                }
            } ?: throw IOException("Screenshot output unavailable")
            val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            contentResolver.update(uri, done, null, null)
            true
        } catch (err: Throwable) {
            OwnedMedia(SCREENSHOT_RELATIVE_DIR, packageName, true).delete(contentResolver, uri)
            appLog.writeProbe("tools screenshot store-err=${err.javaClass.simpleName}: ${err.message}")
            false
        }
    }

    private fun canReserveMedia(quota: StorageQuota, bytes: Long): Boolean = runCatching {
        val records = quota == StorageQuota.RECORDS
        quota.pruneMedia(contentResolver,
            if (records) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            if (records) RECORD_RELATIVE_DIR else SCREENSHOT_RELATIVE_DIR, packageName, bytes).allowed
    }.getOrDefault(false)

    private fun runStartRecording(resultCode: Int, data: Intent) {
        if (!canReserveMedia(StorageQuota.RECORDS, MAX_RECORD_BYTES)) {
            screenToolsRepo.markFailed("Recording storage quota reached")
            stopSelf()
            return
        }
        val (displayW, displayH, densityDpi) = queryRealDisplayMetrics()
        val (recW, recH) = computeRecordingSize(displayW, displayH)
        val mediaProjection = obtainProjection(resultCode, data)
        if (mediaProjection == null) {
            screenToolsRepo.markFailed("Không khởi tạo được MediaProjection")
            stopSelf()
            return
        }
        val fileName = LocalDateTime.now().recordingFileName()
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, RECORD_RELATIVE_DIR)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = synchronized(StorageQuota.RECORDS) {
            contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                .also {
                    recordingUri = it
                    activeRecordingUri = it
                }
        }
        if (uri == null) {
            releaseProjectionResources()
            screenToolsRepo.markFailed("Không tạo được tệp video")
            stopSelf()
            return
        }
        val pfd = runCatching { contentResolver.openFileDescriptor(uri, "rw") }.getOrNull()
        if (pfd == null) {
            synchronized(StorageQuota.RECORDS) {
                OwnedMedia(RECORD_RELATIVE_DIR, packageName, true).delete(contentResolver, uri)
                if (activeRecordingUri == uri) activeRecordingUri = null
                recordingUri = null
            }
            releaseProjectionResources()
            screenToolsRepo.markFailed("Không mở được tệp video")
            stopSelf()
            return
        }
        outputPfd = pfd
        try {
            val recorder = createMediaRecorder().apply {
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoSize(recW, recH)
                setVideoFrameRate(RECORD_FPS)
                setVideoEncodingBitRate(RECORD_BITRATE_BPS)
                setMaxDuration(MAX_RECORD_DURATION_MS)
                setMaxFileSize(MAX_RECORD_BYTES - 2 * 1024 * 1024)
                setOutputFile(pfd.fileDescriptor)
                setOnInfoListener { _, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED ||
                        what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED
                    ) {
                        workerHandler.post {
                            if (activeRecording) {
                                stopRecordingAndSave("Đã dừng quay (đạt giới hạn an toàn)")
                            }
                        }
                    }
                }
                setOnErrorListener { _, what, extra ->
                    appLog.writeProbe("tools record err what=$what extra=$extra")
                    workerHandler.post {
                        if (activeRecording) {
                            abortRecording("Lỗi quay màn hình")
                        }
                    }
                }
                prepare()
            }
            mediaRecorder = recorder
            val vd = mediaProjection.createVirtualDisplay(
                "za002-record",
                recW,
                recH,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                recorder.surface,
                null,
                workerHandler,
            )
            virtualDisplay = vd
            recorder.start()
            activeRecording = true
            appLog.writeProbe("tools record started file=$fileName size=${recW}x${recH} fps=$RECORD_FPS")
            workerHandler.removeCallbacks(recordTickRunnable)
            workerHandler.postDelayed(recordTickRunnable, 1_000L)
        } catch (err: Throwable) {
            appLog.writeProbe("tools record start-err=${err.javaClass.simpleName}: ${err.message}")
            abortRecording("Không thể bắt đầu quay màn hình")
        }
    }

    private fun stopRecordingAndSave(toastMessage: String) {
        activeRecording = false
        workerHandler.removeCallbacks(recordTickRunnable)
        screenToolsRepo.markSaving()
        val stopOk = try {
            mediaRecorder?.stop()
            true
        } catch (err: Exception) {
            appLog.writeProbe("tools record stop-err=${err.javaClass.simpleName}")
            false
        }
        if (releaseRecorderAndProjection(finalizePending = stopOk)) {
            appLog.writeProbe("tools record saved ok")
            screenToolsRepo.markCompleted(toastMessage)
        } else {
            screenToolsRepo.markFailed("Video quá ngắn hoặc lỗi khi lưu")
        }
        stopSelf()
    }

    private fun abortRecording(reason: String) {
        activeRecording = false
        workerHandler.removeCallbacks(recordTickRunnable)
        releaseRecorderAndProjection(finalizePending = false)
        screenToolsRepo.markFailed(reason)
        stopSelf()
    }

    private fun obtainProjection(resultCode: Int, data: Intent): MediaProjection? {
        releaseProjectionResources()
        val manager = getSystemService(MediaProjectionManager::class.java) ?: return null
        val mp = runCatching { manager.getMediaProjection(resultCode, data) }
            .onFailure { appLog.writeProbe("tools mp-err=${it.javaClass.simpleName}: ${it.message}") }
            .getOrNull() ?: return null
        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                workerHandler.post {
                    if (activeRecording) {
                        stopRecordingAndSave("Đã dừng quay màn hình")
                    } else {
                        releaseProjectionResources()
                        stopSelf()
                    }
                }
            }
        }
        projection = mp
        projectionCallback = cb
        mp.registerCallback(cb, workerHandler)
        return mp
    }

    private fun releaseRecorderAndProjection(finalizePending: Boolean): Boolean {
        val recorder = mediaRecorder
        val pfd = outputPfd
        mediaRecorder = null
        outputPfd = null
        try { recorder?.reset() } catch (_: Throwable) {}
        try { recorder?.release() } catch (_: Throwable) {}
        try { pfd?.close() } catch (_: Throwable) {}
        var published = false
        synchronized(StorageQuota.RECORDS) {
            val uri = recordingUri
            if (uri != null) {
                val fitsReservation = runCatching {
                    contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }?.let { it in 1..MAX_RECORD_BYTES }
                }.getOrNull() == true
                if (finalizePending && fitsReservation) {
                    val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    published = runCatching { contentResolver.update(uri, done, null, null) == 1 }.getOrDefault(false)
                }
                if (!published) {
                    OwnedMedia(RECORD_RELATIVE_DIR, packageName, true).delete(contentResolver, uri)
                }
            }
            if (activeRecordingUri == uri) activeRecordingUri = null
            recordingUri = null
        }
        releaseProjectionResources()
        return published
    }

    private fun releaseProjectionResources() {
        workerHandler.removeCallbacks(screenshotTimeoutRunnable)
        val vd = virtualDisplay
        val reader = imageReader
        val mp = projection
        val cb = projectionCallback
        virtualDisplay = null
        imageReader = null
        projection = null
        projectionCallback = null
        reader?.setOnImageAvailableListener(null, null)
        try { vd?.release() } catch (_: Throwable) {}
        try { reader?.close() } catch (_: Throwable) {}
        if (mp != null && cb != null) {
            try { mp.unregisterCallback(cb) } catch (_: Throwable) {}
        }
        try { mp?.stop() } catch (_: Throwable) {}
    }

    @Suppress("DEPRECATION")
    private fun createMediaRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            MediaRecorder()
        }

    @Suppress("DEPRECATION")
    private fun queryRealDisplayMetrics(): Triple<Int, Int, Int> {
        val dm = DisplayMetrics()
        val wm = getSystemService(WindowManager::class.java)
        if (wm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.currentWindowMetrics.bounds
                return Triple(bounds.width(), bounds.height(), resources.displayMetrics.densityDpi)
            }
            wm.defaultDisplay?.getRealMetrics(dm)
        }
        val w = dm.widthPixels.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = dm.heightPixels.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val dpi = dm.densityDpi.takeIf { it > 0 } ?: resources.displayMetrics.densityDpi
        return Triple(w, h, dpi)
    }

    private fun queryAvailableStorageBytes(): Long = runCatching {
        val dir = Environment.getExternalStorageDirectory()
        StatFs(dir.path).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    private fun promoteForeground(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Chụp & quay màn hình",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                setShowBadge(false)
                setSound(null, null)
            }
            nm.createNotificationChannel(ch)
        }
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("ZA002 Launcher")
            .setContentText(text)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    override fun onDestroy() {
        workerHandler.removeCallbacksAndMessages(null)
        if (activeRecording) {
            activeRecording = false
            try { mediaRecorder?.stop() } catch (_: Throwable) {}
            releaseRecorderAndProjection(finalizePending = true)
            screenToolsRepo.markCompleted("Đã dừng quay màn hình")
        } else {
            releaseRecorderAndProjection(finalizePending = false)
            if (screenToolsRepo.state.value.isBusy) {
                screenToolsRepo.markCompleted(null)
            }
        }
        workerThread?.quitSafely()
        workerThread = null
        super.onDestroy()
    }

    private fun Intent.extractProjectionIntent(): Intent? =
        if (Build.VERSION.SDK_INT >= 33) {
            getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(EXTRA_RESULT_DATA)
        }

    companion object {
        // Access under the RECORDS lock, including insert and final publication.
        internal var activeRecordingUri: Uri? = null
            private set

        const val ACTION_SCREENSHOT = "com.magicpro97.za002launcher.tools.SCREENSHOT"
        const val ACTION_START_RECORD = "com.magicpro97.za002launcher.tools.START_RECORD"
        const val ACTION_STOP_RECORD = "com.magicpro97.za002launcher.tools.STOP_RECORD"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val CHANNEL_ID = "screen_tools_quiet"
        private const val NOTIF_ID = 43
        private const val SCREENSHOT_TIMEOUT_MS = 4_000L
        private const val RECORD_FPS = 20
        private const val RECORD_BITRATE_BPS = 3_000_000
    }
}
