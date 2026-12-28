package com.magicpro97.za002launcher.logsync

import com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker
import com.magicpro97.za002launcher.domain.update.UpdateCapabilityObservation

/** Composition only: convert actual typed capability, never parse arbitrary raw logs. */
internal fun UpdateCapabilityObservation.toDiagnosticMarker() = DiagnosticMarker.UpdaterCapability(
    sdk, pickerAvailable, installerPermission, installerComponent, networkAvailable,
    DiagnosticMarker.UpdaterSource.valueOf(source.name),
)
