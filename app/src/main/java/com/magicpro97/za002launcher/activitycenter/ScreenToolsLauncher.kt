package com.magicpro97.za002launcher.activitycenter

import android.os.Handler
import android.content.Intent
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.ui.HomeViewModel
import androidx.core.content.ContextCompat
import android.media.projection.MediaProjectionManager
import kotlinx.coroutines.launch

/** Asks for screen-capture consent and starts the screenshot or recording service. */
internal class ScreenToolsLauncher(
    private val activity: MainActivity,
    private val viewModel: HomeViewModel,
    private val appLog: AppLog,
    private val mainHandler: Handler,
) {

    fun dispatchScreenToolsService(action: String, resultCode: Int, data: Intent) {
        val ok = runCatching {
            ContextCompat.startForegroundService(
                activity,
                Intent(activity, ScreenToolsService::class.java)
                    .setAction(action)
                    .putExtra(ScreenToolsService.EXTRA_RESULT_CODE, resultCode)
                    .putExtra(ScreenToolsService.EXTRA_RESULT_DATA, data),
            )
            true
        }.getOrElse { err ->
            appLog.writeProbe("tools start fail action=$action ${err.javaClass.simpleName}: ${err.message}")
            false
        }
        if (ok) {
            mainHandler.postDelayed(activity.rehideSystemBarsRunnable, 300L)
        } else {
            activity.toast("Không khởi chạy được dịch vụ chụp/quay màn hình")
        }
    }

    fun stopQuickScreenRecord() {
        try {
            activity.startService(
                Intent(activity, ScreenToolsService::class.java)
                    .setAction(ScreenToolsService.ACTION_STOP_RECORD),
            )
        } catch (_: Throwable) {
        }
    }

    /** Pending ScreenTools MediaProjection action awaiting Android user consent. */
    var pendingScreenToolAction: String? = null

    fun triggerQuickScreenshot() {
        viewModel.dismissActivityCenter()
        requestScreenToolsProjection(ScreenToolsService.ACTION_SCREENSHOT)
    }

    fun toggleQuickScreenRecord() {
        if (viewModel.activityCenter.value.screenTools.isRecording) {
            stopQuickScreenRecord()
            return
        }
        viewModel.dismissActivityCenter()
        requestScreenToolsProjection(ScreenToolsService.ACTION_START_RECORD)
    }

    private fun requestScreenToolsProjection(action: String) {
        val manager = activity.getSystemService(MediaProjectionManager::class.java)
        val capture = manager?.createScreenCaptureIntent()
        if (capture == null) {
            activity.toast("Thiết bị không hỗ trợ chụp/quay màn hình")
            return
        }
        pendingScreenToolAction = action
        activity.screenToolsProjectionConsent.launch(capture)
    }
}
