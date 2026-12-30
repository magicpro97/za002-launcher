package com.magicpro97.za002launcher.engine

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.domain.engine.AuditFlag
import com.magicpro97.za002launcher.domain.engine.AudioObservation
import com.magicpro97.za002launcher.domain.engine.EnginePlatformAudit
import com.magicpro97.za002launcher.domain.engine.EngineCapabilityAuditRunner
import com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject
import javax.inject.Singleton

private const val PEDAL_PERMISSION = "android.car.permission.READ_CAR_PEDALS"

/** Read-only public SDK metadata. No Car service connection, hidden API, permission request, audio focus or track. */
internal class AndroidEngineCapabilityReader(private val context: Context) {
    fun read(): EnginePlatformAudit {
        val pm = context.packageManager
        val automotive = flag { pm.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE) }
        val defined = if (automotive == AuditFlag.YES) flag {
            try {
                @Suppress("DEPRECATION")
                pm.getPermissionInfo(PEDAL_PERMISSION, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) { false }
        } else AuditFlag.UNKNOWN
        val granted = if (defined == AuditFlag.YES) flag {
            context.checkSelfPermission(PEDAL_PERMISSION) == PackageManager.PERMISSION_GRANTED
        } else AuditFlag.UNKNOWN
        val playback = try {
            val audio = context.getSystemService(AudioManager::class.java)
            when {
                audio == null -> AudioObservation.UNKNOWN
                audio.mode != AudioManager.MODE_NORMAL || audio.isMusicActive ||
                    audio.activePlaybackConfigurations.isNotEmpty() -> AudioObservation.ACTIVE
                else -> AudioObservation.IDLE_OBSERVED
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            AudioObservation.UNKNOWN
        }
        return EnginePlatformAudit(automotive, defined, granted, playback)
    }

    private fun flag(read: () -> Boolean): AuditFlag = try {
        if (read()) AuditFlag.YES else AuditFlag.NO
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: RuntimeException) {
        AuditFlag.UNKNOWN
    }
}

/** One categorical record per process; existing IO scope, no listener/retry/polling. */
@Singleton
internal class AndroidEngineCapabilityAudit @Inject constructor(
    @ApplicationContext context: Context,
    private val scope: CoroutineScope,
    private val log: AppLog,
) {
    private val reader = AndroidEngineCapabilityReader(context)
    private val runner = EngineCapabilityAuditRunner(scope, reader::read) {
        log.writeDiagnostic(DiagnosticMarker.EngineCapability(
            DiagnosticMarker.EngineFlag.valueOf(it.automotive.name),
            DiagnosticMarker.EngineFlag.valueOf(it.permissionDefined.name),
            DiagnosticMarker.EngineFlag.valueOf(it.permissionGranted.name),
            DiagnosticMarker.EnginePlayback.valueOf(it.playback.name),
        ))
    }
    // Historical negative-only observation, never a current audio lease.
    val lastProcessObservation = runner.lastProcessObservation

    fun start() { runner.start() }
}
