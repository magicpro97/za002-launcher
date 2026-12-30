package com.magicpro97.za002launcher.logsync

import com.magicpro97.za002launcher.data.network.AuditFlag
import com.magicpro97.za002launcher.data.network.AuditState
import com.magicpro97.za002launcher.data.network.AuditEligibility
import com.magicpro97.za002launcher.data.network.NetworkCapabilityObservation
import com.magicpro97.za002launcher.data.network.NetworkCommandDiagnostic
import com.magicpro97.za002launcher.domain.logsync.DiagnosticMarker

private fun AuditFlag.typed() = DiagnosticMarker.Flag.valueOf(name)
private fun AuditState.typed() = DiagnosticMarker.State.valueOf(name)
private fun AuditEligibility.typed() = DiagnosticMarker.Eligibility.valueOf(name)

/** Composition bridge: neither business area imports the other; no raw text parsing. */
internal fun NetworkCapabilityObservation.toDiagnosticMarker() = DiagnosticMarker.NetworkCapability(
    DiagnosticMarker.WifiObservation(w.eligibility.typed(), w.hardware.typed(), w.readPermission.typed(),
        w.changePermission.typed(), w.systemApp.typed(), w.ownerRole.typed(), w.existingRole.typed(),
        w.restrictionClear.typed(), w.state.typed()),
    DiagnosticMarker.MobileObservation(m.eligibility.typed(), m.hardware.typed(), m.activeSubscription.typed(),
        m.defaultSubscriptionStable.typed(), m.modifyPermission.typed(), m.existingAuthorization.typed(),
        m.carrierPrivilege.typed(), m.state.typed()),
    a.typed(),
)

internal fun NetworkCommandDiagnostic.toDiagnosticMarker() = DiagnosticMarker.NetworkTerminal(
    DiagnosticMarker.Control.valueOf(control.name), DiagnosticMarker.Outcome.valueOf(outcome.name),
    requestAcceptanceObserved,
)


internal fun com.magicpro97.za002launcher.data.network.NetworkObserverEvidence.toDiagnosticMarker() =
    DiagnosticMarker.NetworkObserver(DiagnosticMarker.AvailabilityReason.valueOf(wifi.name), wifiFlag.typed(),
        DiagnosticMarker.ObserverEvidence.valueOf(wifiObserver.name),
        DiagnosticMarker.AvailabilityReason.valueOf(mobile.name), mobileFlag.typed(),
        DiagnosticMarker.ObserverEvidence.valueOf(mobileObserver.name))

internal fun com.magicpro97.za002launcher.data.network.HeaderAvailability.toDiagnosticMarker(
    state: com.magicpro97.za002launcher.data.network.NetworkCommandState, parked: Boolean,
) = DiagnosticMarker.NetworkHeader(DiagnosticMarker.HeaderAvailability.valueOf(name),
    state.wifi.typed(), state.mobile.typed(), parked, state.pending != null)
