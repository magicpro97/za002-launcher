package com.magicpro97.za002launcher.thermal

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.detect.DetectGate
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject
import javax.inject.Singleton

/** App-owned lifecycle, reusing the existing single thermal monitor implementation. */
@Singleton
internal class ProcessThermalMonitor @Inject constructor(
    @ApplicationContext context: Context,
    scope: CoroutineScope,
    gate: DetectGate,
    log: AppLog,
) {
    private val owner = ThermalDemandOwner(scope, gate.optionalThermal, SystemClock::elapsedRealtime,
        { tier, evidence, deadline, workerScope ->
            val monitor = AndroidThermalMonitor(context.getSystemService(PowerManager::class.java),
                tier, log::writeProbe, diagnosticLog = { marker ->
                    android.util.Log.i("Detect", marker.probeText()); log.writeDiagnostic(marker)
                },
                optionalEvidence = evidence, qualificationTick = deadline)
            object : ThermalWorker {
                override fun start() { monitor.start(workerScope) }
                override fun startLegacy(scope: CoroutineScope, onTier: (ThermalTier) -> Unit): Boolean {
                    monitor.start(scope, legacyCamera = true, tierSink = onTier)
                    return true
                }
                override suspend fun awaitStopped() { monitor.awaitStopped() }
                override suspend fun stopAndJoin() = monitor.stopAndJoin()
            }
        }, log::writeProbe)

    val heat = owner.heat
    val cameraAwaitingWorker = owner.cameraAwaitingWorker
    fun open(kind: ThermalDemand, initial: Boolean = false) = owner.open(kind, initial)
}
