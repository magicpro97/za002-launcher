package com.magicpro97.za002launcher.detect

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import android.media.projection.MediaProjectionManager
import kotlin.math.roundToInt

/**
 * Thử nghiệm: một lần bấm "Allow" của MediaProjection, sau đó service mirror màn hình (kể cả cửa sổ
 * camera 360 của app khác) và vẽ cảnh báo lên khung xem trước. Không đụng tới camera.
 */
class DetectTestActivity : ComponentActivity() {

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            ContextCompat.startForegroundService(
                this,
                Intent(this, ScreenCaptureService::class.java)
                    .setAction(ScreenCaptureService.ACTION_START)
                    .putExtra(ScreenCaptureService.EXTRA_RESULT, data)
                    .putExtra(ScreenCaptureService.EXTRA_CODE, result.resultCode),
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = getSystemService(MediaProjectionManager::class.java)
        setContent {
            MaterialTheme {
                DetectScreen(
                    onStart = { consent.launch(manager.createScreenCaptureIntent()) },
                    onStop = {
                        startService(
                            Intent(this, ScreenCaptureService::class.java)
                                .setAction(ScreenCaptureService.ACTION_STOP),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun DetectScreen(onStart: () -> Unit, onStop: () -> Unit) {
    val frame = DetectionBus.latest
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onStart) { Text("Bắt đầu nhận diện") }
            Button(onClick = onStop) { Text("Dừng") }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            frame?.let { "${it.warnings.size} đối tượng · ${it.detectMs} ms/khung" }
                ?: "Chưa có khung hình — bấm Bắt đầu và Allow",
        )
        Spacer(Modifier.height(8.dp))
        Canvas(Modifier.fillMaxWidth().aspectRatio(1600f / 720f)) {
            val f = frame ?: return@Canvas
            val sizePx = IntSize(size.width.roundToInt(), size.height.roundToInt())
            drawImage(f.bitmap.asImageBitmap(), dstSize = sizePx)
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                val save = native.save()
                native.scale(size.width / f.bitmap.width, size.height / f.bitmap.height)
                OverlayRenderer.draw(native, f.scene, f.lane, f.bitmap.width, f.bitmap.height)
                native.restoreToCount(save)
            }
        }
    }
}
