package com.magicpro97.za002launcher.activitycenter

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.NightMode
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.ui.HomeViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Captures 1600×720 emulator visual evidence of the TPMS "Quét ăn ngay" Activity Center UI:
 *  1. `tpms-1-bt-off.png`: BLUETOOTH_OFF state with 1-tap "Bật BT & Quét ngay" button.
 *  2. `tpms-2-scanning-discovered.png`: active discovery scan with live BLE/TPMS counters,
 *     wake-up hint, and quick-assign discovered sensor chips.
 */
@RunWith(AndroidJUnit4::class)
class TpmsScreenshotTest {

    @Test
    fun captureTpmsActivityCenterScreenshots() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val ui = instrumentation.uiAutomation
        val debugOverride = context.appEntryPoints().tpmsDebugOverride()

        ui.executeShellCommand("pm grant ${context.packageName} android.permission.ACCESS_FINE_LOCATION").close()
        ui.executeShellCommand("pm grant ${context.packageName} android.permission.ACCESS_COARSE_LOCATION").close()
        ui.executeShellCommand("pm grant ${context.packageName} android.permission.BLUETOOTH_SCAN").close()
        SystemClock.sleep(300)

        val outDir = File("/sdcard/Pictures/za002-tpms")
        ui.executeShellCommand("mkdir -p ${outDir.absolutePath}").close()

        // 1) Seed BLUETOOTH_OFF state before launching MainActivity
        debugOverride.state = TpmsUiState(
            unit = TpmsPressureUnit.BAR,
            availability = TpmsAvailability.BLUETOOTH_OFF,
            scanning = false,
            scanRemainingSec = 0,
            rawBleDeviceCount = 0,
            wheels = defaultWheelMap(),
            discovered = emptyList(),
        )

        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity

        try {
            val vm = ViewModelProvider(activity)[HomeViewModel::class.java]
            instrumentation.runOnMainSync {
                vm.openActivityCenter()
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(800)

            val shot1 = ui.takeScreenshot()
            assertNotNull(shot1)
            assertEquals(1600, shot1.width)
            assertEquals(720, shot1.height)
            savePng(context, shot1, "tpms-1-bt-off.png")
            shot1.recycle()

            // 2) Switch to live scanning + discovered sensors state
            val nowMs = System.currentTimeMillis()
            val discovered = listOf(
                DiscoveredTpmsSensor(
                    sensorId = "A1B2C3",
                    macAddress = "80:EA:CA:A1:B2:C3",
                    protocol = TPMS_PROTO_TMAS_AILINK,
                    pressureBar = 2.35f,
                    temperatureC = 31,
                    batteryVolts = 3.00f,
                    rssi = -52,
                    seenAtMs = nowMs,
                ),
                DiscoveredTpmsSensor(
                    sensorId = "D4E5F6",
                    macAddress = "80:EA:CA:D4:E5:F6",
                    protocol = TPMS_PROTO_TPMSII,
                    pressureBar = 2.40f,
                    temperatureC = 30,
                    batteryPercent = 92,
                    rssi = -58,
                    seenAtMs = nowMs - 1_000L,
                ),
            )
            val wheels = defaultWheelMap().toMutableMap().apply {
                put(
                    WheelPosition.FL,
                    WheelReading(
                        position = WheelPosition.FL,
                        sensorId = "A1B2C3",
                        macAddress = "80:EA:CA:A1:B2:C3",
                        protocol = TPMS_PROTO_TMAS_AILINK,
                        pressureBar = 2.35f,
                        temperatureC = 31,
                        batteryVolts = 3.00f,
                        status = TpmsSensorStatus.NORMAL,
                        updatedAtMs = nowMs,
                    ),
                )
            }
            debugOverride.state = TpmsUiState(
                unit = TpmsPressureUnit.BAR,
                availability = TpmsAvailability.READY,
                scanning = true,
                scanRemainingSec = 47,
                rawBleDeviceCount = 6,
                wheels = wheels,
                discovered = discovered,
            )
            instrumentation.runOnMainSync {
                vm.onForegroundStart()
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(800)

            val shot2 = ui.takeScreenshot()
            assertNotNull(shot2)
            assertEquals(1600, shot2.width)
            assertEquals(720, shot2.height)
            savePng(context, shot2, "tpms-2-scanning-discovered.png")
            shot2.recycle()

            val diagnostic = TpmsDiagnosticDevice(
                mac = "13:05:43:15:B6:AB", sid = null, name = null, classification = "iBeacon",
                reason = "Apple 004C:0215", count = 12, firstSeenMs = nowMs - 30_000, lastSeenMs = nowMs,
                rssiMin = -74, rssiMedian = -65, rssiMax = -62,
                changes = listOf("FF/004C#0 [20] D9 → D5 → D9 (raw 27/27/27)"),
            )
            val base = TpmsUiState(wheels = wheels, discovered = discovered, diagnosticDevices = listOf(diagnostic))
            for (mode in listOf(NightMode.DAY, NightMode.NIGHT)) {
                instrumentation.runOnMainSync { vm.setNightMode(mode) }
                val deadline = SystemClock.elapsedRealtime() + 10_000L
                while (vm.launcherNight.value != (mode == NightMode.NIGHT) && SystemClock.elapsedRealtime() < deadline) {
                    SystemClock.sleep(50)
                }
                assertEquals(mode == NightMode.NIGHT, vm.launcherNight.value)
                instrumentation.waitForIdleSync()
                for ((suffix, state) in listOf(
                    "decoded" to base.copy(diagnosticDevices = emptyList()),
                    "diagnostic" to base.copy(scanning = true, diagnosticsEnabled = true, tireTestPhase = TireTestPhase.DEFLATE),
                    "interrupted" to base.copy(
                        availability = TpmsAvailability.BLUETOOTH_OFF, diagnosticsEnabled = true,
                        lastScanError = "Quét bị ngắt (BT đã tắt sau 20 giây)",
                        capturePath = File(context.cacheDir, "tpms_raw_v2-fixture.jsonl").absolutePath,
                    ),
                )) {
                    debugOverride.state = state
                    instrumentation.runOnMainSync { vm.onForegroundStart() }
                    instrumentation.waitForIdleSync()
                    SystemClock.sleep(600)
                    val shot = checkNotNull(ui.takeScreenshot())
                    try {
                        assertEquals(1600, shot.width)
                        assertEquals(720, shot.height)
                        savePng(context, shot, "tpms-${mode.name.lowercase()}-$suffix.png")
                    } finally {
                        shot.recycle()
                    }
                }
            }
            instrumentation.runOnMainSync { vm.setNightMode(NightMode.AUTO) }
        } finally {
            debugOverride.state = null
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun savePng(context: android.content.Context, bitmap: Bitmap, name: String) {
        context.openFileOutput(name, 0).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val sdFile = File("/sdcard/Pictures/za002-tpms/$name")
        try {
            FileOutputStream(sdFile).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (_: Throwable) {
        }
    }
}
