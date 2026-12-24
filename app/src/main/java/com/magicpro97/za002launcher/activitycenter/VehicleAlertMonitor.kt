package com.magicpro97.za002launcher.activitycenter

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.domain.USB_CAN_STALE_TIMEOUT_MS
import com.magicpro97.za002launcher.activitycenter.VehicleAlerts.Alert
import com.magicpro97.za002launcher.activitycenter.VehicleAlerts.Id
import kotlin.math.roundToInt

private const val CHANNEL = "vehicle_alerts"
private const val NOTIFICATION_ID = 58197

/** Called serially from the health polling coroutine. TripLog reads only diskLow. */
internal class VehicleAlertMonitor(
    private val context: Context,
    private val log: AppLog,
    private val drivingLock: DrivingLock,
) {
    private val manager = NotificationManagerCompat.from(context)
    private var readings = VehicleAlerts.Readings()
    private var active = emptySet<Id>()
    private var displayed: List<Alert>? = null

    @Volatile var diskLow = false
        private set

    fun poll(health: VehicleHealthSnapshot, wheels: Map<WheelPosition, WheelReading>, foreground: Boolean) {
        val free = runCatching { StatFs("/sdcard").availableBytes }.getOrNull()
        val now = SystemClock.elapsedRealtime()
        val pressures = wheels.mapNotNull { (position, wheel) ->
            wheel.pressureBar?.takeIf { wheel.canAlert && it.isFinite() && it > 0 }
                ?.let { position to (it * 100).roundToInt() }
        }.toMap()
        readings = readings.poll(now, health, pressures, free)
        val driving = drivingLock.driving.value?.let {
            now - it.atMs in 0 until USB_CAN_STALE_TIMEOUT_MS &&
                (it.speedKmh > 0 || it.gear == "D" || it.gear == "R")
        } == true
        update(VehicleAlerts.evaluate(now, readings), !foreground || driving)
    }

    fun stop() {
        readings = VehicleAlerts.Readings()
        update(emptyList(), false)
    }

    @SuppressLint("MissingPermission")
    private fun update(alerts: List<Alert>, show: Boolean) {
        val ids = alerts.map { it.id }.toSet()
        diskLow = Id.DISK_LOW in ids
        (ids - active).forEach { log.writeProbe("alert on $it") }
        (active - ids).forEach { log.writeProbe("alert off $it") }
        active = ids

        val visible = if (show) alerts else emptyList()
        if (visible == displayed) return
        try {
            if (visible.isEmpty()) {
                manager.cancel(NOTIFICATION_ID)
            } else {
                if (!manager.areNotificationsEnabled()) return
                manager.createNotificationChannel(NotificationChannel(
                    CHANNEL, "Cảnh báo xe", NotificationManager.IMPORTANCE_DEFAULT
                ).apply { setSound(null, null) })
                val single = visible.singleOrNull()
                val body = single?.body ?: visible.joinToString("\n") { "${it.title} — ${it.body}" }
                val notification = NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentTitle(single?.title ?: "Cảnh báo xe (${visible.size})")
                    .setContentText(body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setSilent(true)
                    .setOnlyAlertOnce(true)
                    .build()
                manager.notify(NOTIFICATION_ID, notification)
            }
            displayed = visible
        } catch (error: RuntimeException) {
            Log.w("VehicleAlerts", "Notification unavailable", error)
        }
    }
}
