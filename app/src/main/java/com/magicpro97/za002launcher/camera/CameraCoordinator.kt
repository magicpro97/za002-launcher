package com.magicpro97.za002launcher.camera

import android.os.Handler
import com.magicpro97.za002launcher.MainActivity
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.SideCamOverlay
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.detect.TurnSignalCameraController
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.ui.HomeViewModel

/** Decides which camera surface is up: reverse and hazard 360, side views, the driver's own choice and the stock app. */
internal class CameraCoordinator(
    private val activity: MainActivity,
    private val viewModel: HomeViewModel,
    private val appLog: AppLog,
    private val gearSource: GearSource,
    private val drivingLock: DrivingLock,
    private val stock360: Stock360Handover,
    private val launcherWindow: LauncherWindow,
    private val detectGate: DetectGate,
    private val cameraPreviewBridge: CameraPreviewBridge,
    private val mainHandler: Handler,
) {

    val turnSignalController = TurnSignalCameraController()
    var lastTelemetryTurnLeft = false
    var lastTelemetryTurnRight = false
    var lastTelemetryHazard = false

    var currentSideOverlay: SideCamOverlay = SideCamOverlay.NONE
    var fullScreen360Open = false
    var fullScreen360Angle: CameraViewAngle = CameraViewAngle.FRONT

    /** True when fullScreen360 was auto-opened by a vehicle signal (hazard / reverse). */
    var fullScreen360AutoOpened = false
}
