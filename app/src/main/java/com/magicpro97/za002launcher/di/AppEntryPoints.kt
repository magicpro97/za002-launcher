package com.magicpro97.za002launcher.di

import android.content.Context
import com.magicpro97.za002launcher.data.adas.AdasInputs
import com.magicpro97.za002launcher.data.diagnostics.AirScan
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.Http
import com.magicpro97.za002launcher.BootHomeGuard
import com.magicpro97.za002launcher.ResourceManager
import com.magicpro97.za002launcher.thermal.ProcessThermalMonitor
import com.magicpro97.za002launcher.logsync.DiagnosticSyncCoordinator
import com.magicpro97.za002launcher.update.UpdaterOwner
import com.magicpro97.za002launcher.DiagnosticSsh
import com.magicpro97.za002launcher.activitycenter.ActiveRecording
import com.magicpro97.za002launcher.activitycenter.TpmsDebugOverride
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.signals.TurnSignals
import com.magicpro97.za002launcher.data.speed.UsbSpeed
import com.magicpro97.za002launcher.data.usb.UsbFrameRouter
import com.magicpro97.za002launcher.detect.AlertSounds
import com.magicpro97.za002launcher.detect.OverlayWindow
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.DetectionBus
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.detect.gl.CameraGlEngine
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface AppEntryPoints {
    fun tailscale(): com.magicpro97.za002launcher.tailscale.TailscaleOwner
    fun bootHomeGuard(): BootHomeGuard
    fun resourceManager(): ResourceManager
    fun processThermalMonitor(): ProcessThermalMonitor
    fun parkedAcousticDiagnosticOwner(): com.magicpro97.za002launcher.engine.ParkedAcousticDiagnosticOwner
    fun engineControlsOwner(): com.magicpro97.za002launcher.engine.EngineControlsOwner
    fun engineCapabilityAudit(): com.magicpro97.za002launcher.engine.AndroidEngineCapabilityAudit
    fun diagnosticSync(): DiagnosticSyncCoordinator
    fun updaterOwner(): UpdaterOwner
    fun diagnosticSsh(): DiagnosticSsh
    fun airScan(): AirScan
    fun appLog(): AppLog
    fun http(): Http
    fun cameraGlEngine(): CameraGlEngine
    fun stock360Handover(): Stock360Handover
    fun detectionBus(): DetectionBus
    fun launcherWindow(): LauncherWindow
    fun cameraPreviewBridge(): CameraPreviewBridge
    fun detectGate(): DetectGate
    fun usbFrameRouter(): UsbFrameRouter
    fun gearSource(): GearSource
    fun drivingLock(): DrivingLock
    fun usbSpeed(): UsbSpeed
    fun turnSignals(): TurnSignals
    fun adasInputs(): AdasInputs
    fun overlayWindow(): OverlayWindow
    fun alertSounds(): AlertSounds
    fun tpmsDebugOverride(): TpmsDebugOverride
    fun activeRecording(): ActiveRecording
}

internal fun Context.appEntryPoints(): AppEntryPoints =
    EntryPointAccessors.fromApplication(this, AppEntryPoints::class.java)

internal fun Context.applicationLog(): AppLog = appEntryPoints().appLog()
