package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.Scene
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.farCropFor
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.di.applicationLog
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.magicpro97.za002launcher.data.writePersistedAdasEnabled
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Thử nghiệm: một lần bấm "Allow" của MediaProjection, sau đó service mirror màn hình (kể cả cửa sổ
 * camera 360 của app khác) và vẽ cảnh báo lên cửa sổ overlay. Không đụng tới camera, và không vẽ
 * cảnh báo trong Compose nữa: cửa sổ overlay là đường vẽ duy nhất (xem [ScreenCaptureService]).
 *
 * Có thêm chế độ bằng chứng: `am start -e images /sdcard/a.jpg,/sdcard/b.jpg -e dt 334` chạy đúng bộ
 * nhận diện trên từng ảnh tĩnh, nối chúng qua [Tracker] như các khung liên tiếp (nên tốc độ đóng và
 * TTC là số thật đo từ ảnh, không phải số bịa), rồi vẽ overlay của launcher lên chính ảnh cuối.
 * Android 14 chỉ cho chia sẻ MỘT app, nên không có đường nào mirror cửa sổ 360 của app khác để chụp
 * màn hình bằng chứng.
 */
class DetectTestActivity : ComponentActivity() {

    private var overlay: View? = null
    private val detectionBus by lazy { appEntryPoints().detectionBus() }
    private val detectGate by lazy { appEntryPoints().detectGate() }
    private val overlayWindow by lazy { appEntryPoints().overlayWindow() }

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            // The projection grant is only usable inside this process; the standing choice is the
            // pref, so a later resume can restart without another Allow dialog.
            detectGate.consent = data
            detectGate.enabled = true
            lifecycleScope.launch { applicationContext.writePersistedAdasEnabled(true) }
            log("cap consent granted trigger=test")
            ContextCompat.startForegroundService(
                this,
                Intent(this, ScreenCaptureService::class.java)
                    .setAction(ScreenCaptureService.ACTION_START)
                    .putExtra(ScreenCaptureService.EXTRA_RESULT, data)
                    .putExtra(ScreenCaptureService.EXTRA_CODE, result.resultCode)
                    .putExtra(ScreenCaptureService.EXTRA_TRIGGER, "test"),
            )
        } else {
            log("cap consent denied code=${result.resultCode}")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Full panel, like the unit: the status bar sits ABOVE a TYPE_APPLICATION_OVERLAY window, so
        // leaving it up would eat the top of every proof screenshot.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        // Overlay permission is asked here, on the screen the owner opened on purpose, never from
        // the launcher's resume path: that is what put warnings over the 360 app unasked.
        if (savedInstanceState == null && !Settings.canDrawOverlays(this)) {
            log("ovl request trigger=test")
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
            )
        }
        val proofSpeed = intent.getIntExtra(EXTRA_SPEED, -1)
        val proofPaths = intent.getStringExtra(EXTRA_IMAGES)?.split(',')?.filter { it.isNotBlank() }
            ?: intent.getStringExtra(EXTRA_IMAGE)?.takeIf { it.isNotBlank() }?.let { listOf(it) }
            ?: emptyList()
        setContent {
            MaterialTheme {
                DetectScreen(
                    proof = proofPaths.isNotEmpty(),
                    onStart = {
                        val capture = manager?.createScreenCaptureIntent()
                        if (capture != null) consent.launch(capture) else log("cap no MediaProjectionManager")
                    },
                    onStop = {
                        detectGate.enabled = false
                        lifecycleScope.launch { applicationContext.writePersistedAdasEnabled(false) }
                        startService(
                            Intent(this, ScreenCaptureService::class.java)
                                .setAction(ScreenCaptureService.ACTION_STOP)
                                .putExtra(ScreenCaptureService.EXTRA_WHY, "owner")
                                .putExtra(ScreenCaptureService.EXTRA_TRIGGER, "test"),
                        )
                    },
                )
            }
        }
        if (proofPaths.isNotEmpty()) {
            runProof(
                paths = proofPaths,
                speedKmh = if (proofSpeed >= 0) proofSpeed.toFloat() else null,
                dtMs = intent.getIntExtra(EXTRA_DT_MS, DEFAULT_DT_MS).coerceAtLeast(1).toLong(),
                laneFrames = intent.getIntExtra(EXTRA_LANE_FRAMES, DEFAULT_LANE_FRAMES),
            )
        }
    }

    /**
     * Real detector on every still, in order; [Tracker] sees them as one frame every [dtMs]. The last
     * still goes into [DetectionBus] with its lane fit, and the overlay window draws it full screen
     * (boxes included) so a screenshot is the overlay's own pixels, not a canvas of this test.
     */
    private fun runProof(paths: List<String>, speedKmh: Float?, dtMs: Long, laneFrames: Int) {
        Thread {
            val detector = FrameDetector(applicationContext)
            val tracker = Tracker()
            val lanes = LaneStabilizer()
            var last: Bitmap? = null
            var scene = Scene(emptyList(), emptyList())
            var detectMs = 0L
            try {
                for ((i, path) in paths.withIndex()) {
                    val bitmap = decodeProof(path)
                    if (bitmap == null) {
                        log("proof path=$path unreadable")
                        continue
                    }
                    val crop = farCropFor(speedKmh)
                    val started = SystemClock.elapsedRealtime()
                    val hits = detector.detect(bitmap, crop)
                    scene = tracker.update(hits, nowMs = i * dtMs, frameWidth = bitmap.width.toFloat())
                    detectMs = SystemClock.elapsedRealtime() - started
                    val prev = last
                    if (prev != null && prev !== bitmap && !prev.isRecycled) prev.recycle()
                    last = bitmap
                    log(
                        "proof path=$path speed=${speedKmh?.toInt() ?: "none"} band=${crop.distanceM.toInt()} " +
                            "crop=${crop.widthPx} zoom=${"%.2f".format(crop.scale)} objs=${hits.size} ms=$detectMs",
                    )
                    for (w in hits) {
                        log(
                            "proof obj=${w.objectClass.displayName} conf=${"%.2f".format(w.confidence)} " +
                                "dist=${w.distanceM.roundToInt()} box=${w.left.roundToInt()},${w.top.roundToInt()}," +
                                "${w.right.roundToInt()},${w.bottom.roundToInt()}",
                        )
                    }
                }
            } finally {
                detector.close()
            }
            val bitmap = last
            if (bitmap == null) {
                log("proof frames=0 — no readable image")
                return@Thread
            }
            // Lane: a real fit on the last still, fed [laneFrames] times so the stabilizer's
            // "3 frames must agree" rule is met; a still does not change, so the offsets agree exactly.
            val fit = findLane(luma(bitmap), bitmap.width, bitmap.height)
            var lane: LaneFit? = null
            repeat(laneFrames.coerceAtLeast(1)) { lane = lanes.update(fit) }
            log(
                "detect frames=${paths.size} objs=${scene.tracks.size} ids=${tracker.issuedIds} " +
                    "held=${scene.tracks.count { it.hold < 1f }} lane=" +
                    (lane?.let { "level=${it.level} off=${"%.2f".format(it.offset)} rows=${it.rows}" } ?: "off") +
                    " calib=none",
            )
            for (t in scene.tracks) {
                val w = t.warning
                log(
                    "warn level=${w.level} badge=${w.badge ?: "none"} label=${w.label} " +
                        "dist=${"%.1f".format(w.distanceM)} ttc=${w.ttcS?.let { "%.2f".format(it) } ?: "none"}",
                )
            }
            // A distinct still is not the next tick of a camera: the ghost of the previous photo would
            // be drawn at the previous photo's coordinates, over this one. Drop them for the proof.
            detectionBus.latest = Frame(bitmap, scene.tracks, emptyList(), lane, detectMs, farCropFor(speedKmh).distanceM)
            // "pane" = draw in the launcher's own car pane instead of the screen overlay: leave the
            // overlay window off, then bring MainActivity up in this same process (bus survives).
            if (intent.getIntExtra(EXTRA_PANE, 0) != 0) return@Thread
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                overlay = overlayWindow.add(this, ::log, showSource = true, trigger = "proof")
                overlay?.postInvalidate()
            }
        }.start()
    }

    /** The proof frame comes from the app's own files dir (`run-as` push), so a plain path is enough. */
    private fun decodeProof(path: String): Bitmap? = BitmapFactory.decodeFile(path)

    /** 8-bit luma, the same weights [ScreenCaptureService] uses, so the lane fit is the same one. */
    private fun luma(bitmap: Bitmap): IntArray {
        val w = bitmap.width
        val h = bitmap.height
        val gray = IntArray(w * h)
        bitmap.getPixels(gray, 0, w, 0, 0, w, h)
        for (i in gray.indices) {
            val c = gray[i]
            gray[i] = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
        return gray
    }

    private fun log(text: String) {
        Log.i(TAG, text)
        this.applicationLog().writeProbe(text)
    }

    override fun onDestroy() {
        overlay?.let { overlayWindow.remove(this, it, ::log, "test-activity") }
        overlay = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_IMAGE = "image"

        /** Comma-separated stills, analysed in order: the tracker reads them as consecutive frames. */
        const val EXTRA_IMAGES = "images"

        /** ms between the stills; sets the closing speed the TTC is computed from. */
        const val EXTRA_DT_MS = "dt"

        /** How many times the last still's lane fit is fed to the stabilizer (3 = its own rule). */
        const val EXTRA_LANE_FRAMES = "laneframes"

        /** 1 = draw in the launcher's car pane (bring MainActivity up after), not in the overlay. */
        const val EXTRA_PANE = "pane"

        /** km/h; without it the far tile uses the 55 m band, exactly like a unit with no CAN speed. */
        const val EXTRA_SPEED = "speed"
        private const val DEFAULT_DT_MS = 334
        private const val DEFAULT_LANE_FRAMES = 3
        private const val TAG = "DetectProof"
    }
}

@Composable
private fun DetectScreen(proof: Boolean, onStart: () -> Unit, onStop: () -> Unit) {
    // Proof mode: the frame and its boxes are drawn by the overlay window over the whole screen, so
    // nothing of this activity may cover them (the old Compose Image scaled differently, and the
    // boxes sat off their objects).
    if (proof) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }
    val detectionBus = LocalContext.current.appEntryPoints().detectionBus()
    val frame by detectionBus.frames.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onStart) { Text("Bắt đầu nhận diện") }
            Button(onClick = onStop) { Text("Dừng") }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            frame?.let { "${it.tracks.size} đối tượng · ${it.detectMs} ms/khung" }
                ?: "Chưa có khung hình — bấm Bắt đầu và Allow",
        )
    }
}
