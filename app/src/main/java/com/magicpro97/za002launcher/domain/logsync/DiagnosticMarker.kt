package com.magicpro97.za002launcher.domain.logsync

import java.time.Instant

internal enum class DiagnosticTier { NORMAL, REDUCED, SUSPENDED }
internal enum class DiagnosticThermalSource { HAL, SYSFS }

/** Trusted producer input only; arbitrary AppLog text/crash continuations cannot create these. */
internal sealed interface DiagnosticMarker {
    fun probeText(): String

    data class ResourceSample(val pssKb: Long, val availMb: Long, val low: Boolean, val tier: DiagnosticTier) : DiagnosticMarker {
        override fun probeText() = "resource pssKb=$pssKb availMb=$availMb low=$low tier=$tier"
    }
    data class ResourceLag(val stalled: Boolean, val lagMs: Long) : DiagnosticMarker {
        override fun probeText() = "resource ${if (stalled) "main stalled" else "responsive"} lagMs=$lagMs"
    }
    data object ResourceSampleFailed : DiagnosticMarker {
        override fun probeText() = "resource sample failed=Unavailable"
    }
    data class Thermal(val tier: DiagnosticTier, val source: DiagnosticThermalSource,
        val hal: Int, val fallback: DiagnosticTier, val atMs: Long) : DiagnosticMarker {
        override fun probeText() = "thermal tier=$tier source=${if (source == DiagnosticThermalSource.HAL) "hal" else "sysfs"} hal=$hal fallback=$fallback atMs=$atMs"
    }
    data object ThermalFallbackUnavailable : DiagnosticMarker {
        override fun probeText() = "thermal fallback unavailable"
    }
    data class MemoryEviction(val trimLevel: Int?, val visible: Boolean) : DiagnosticMarker {
        override fun probeText() = "mem evict reason=${trimLevel?.let { "trim-$it" } ?: "low-memory"} visible=$visible"
    }
    enum class Flag { YES, NO, UNKNOWN, DENIED }
    enum class State { ON, OFF, UNKNOWN, DENIED }
    enum class Eligibility { CANDIDATE, UNAVAILABLE, UNKNOWN }
    data class WifiObservation(val eligibility: Eligibility, val hardware: Flag, val readPermission: Flag,
        val changePermission: Flag, val systemApp: Flag, val ownerRole: Flag, val existingRole: Flag,
        val restrictionClear: Flag, val state: State)
    data class MobileObservation(val eligibility: Eligibility, val hardware: Flag, val activeSubscription: Flag,
        val defaultStable: Flag, val modifyPermission: Flag, val existingAuthorization: Flag,
        val carrierPrivilege: Flag, val state: State)
    /** Prepared typed shape for the separately reviewed network implementation once integrated. */
    data class NetworkCapability(val wifi: WifiObservation, val mobile: MobileObservation, val airplane: State) : DiagnosticMarker {
        override fun probeText() = "networkCapability mode=readOnly writeVerified=false " +
            "wifiCandidate=${wifi.eligibility == Eligibility.CANDIDATE} wifiEligibility=${wifi.eligibility} wifiHardware=${wifi.hardware} " +
            "wifiReadPermission=${wifi.readPermission} wifiChangePermission=${wifi.changePermission} wifiSystemApp=${wifi.systemApp} " +
            "wifiOwnerRole=${wifi.ownerRole} wifiExistingRole=${wifi.existingRole} wifiRestrictionClear=${wifi.restrictionClear} wifiState=${wifi.state} " +
            "mobileCandidate=${mobile.eligibility == Eligibility.CANDIDATE} mobileEligibility=${mobile.eligibility} mobileHardware=${mobile.hardware} " +
            "mobileActiveSubscription=${mobile.activeSubscription} mobileDefaultStable=${mobile.defaultStable} mobileModifyPermission=${mobile.modifyPermission} " +
            "mobileExistingAuthorization=${mobile.existingAuthorization} mobileCarrierPrivilege=${mobile.carrierPrivilege} mobileState=${mobile.state} " +
            "airplaneCandidate=false airplaneEligibility=UNAVAILABLE airplaneWriter=UNKNOWN airplaneState=$airplane"
    }
    enum class AvailabilityReason { HARDWARE, PERMISSION, ACCESS, RESTRICTION, SUBSCRIPTION, STATE, CANDIDATE, NOT_CHECKED }
    enum class ObserverEvidence { NOT_ATTEMPTED, REGISTRATION_ATTEMPTED, REGISTERED, UNAVAILABLE, STALE_BINDING }
    enum class HeaderAvailability { INACTIVE, NO_CAPABILITY, PARK_REQUIRED, GEOMETRY, RESERVED_LOCKED, VISIBLE }
    data class NetworkObserver(val wifi: AvailabilityReason, val wifiFlag: Flag, val wifiObserver: ObserverEvidence,
        val mobile: AvailabilityReason, val mobileFlag: Flag, val mobileObserver: ObserverEvidence) : DiagnosticMarker {
        override fun probeText() = "networkObserver wifiReason=$wifi wifiFlag=$wifiFlag wifiObserver=$wifiObserver mobileReason=$mobile mobileFlag=$mobileFlag mobileObserver=$mobileObserver"
    }
    data class NetworkHeader(val layout: HeaderAvailability, val wifi: State, val mobile: State,
        val parked: Boolean, val pending: Boolean) : DiagnosticMarker {
        override fun probeText() = "networkHeader layout=$layout wifi=$wifi mobile=$mobile parked=$parked pending=$pending"
    }
    enum class Control { WIFI, MOBILE }
    enum class Outcome { CONFIRMED, ALREADY_TARGET_NO_WRITE, REQUEST_REJECTED_OR_UNAVAILABLE, UNKNOWN,
        DENIED, TIMEOUT, CANCELLED_PARK_LOST, CANCELLED_FOREGROUND, BINDING_CHANGED, OBSERVATION_FAILED }
    data class NetworkTerminal(val control: Control, val outcome: Outcome, val accepted: Boolean) : DiagnosticMarker {
        override fun probeText() = "networkCommand control=$control outcome=$outcome requestAcceptanceObserved=$accepted"
    }
    enum class EngineFlag { YES, NO, UNKNOWN }
    enum class EnginePlayback { ACTIVE, IDLE_OBSERVED, UNKNOWN }
    enum class EnginePedalReason { NOT_AAOS, PERMISSION_ABSENT, PERMISSION_NOT_GRANTED, PROPERTY_NOT_VERIFIED, OBSERVATION_UNKNOWN }
    enum class EngineAudioReason { BUSY, ROUTE_PRIORITY_UNVERIFIED, OBSERVATION_UNKNOWN }
    data class EngineCapability(val automotive: EngineFlag, val permissionDefined: EngineFlag,
        val permissionGranted: EngineFlag, val playback: EnginePlayback) : DiagnosticMarker {
        val pedal: EnginePedalReason get() = when {
            automotive == EngineFlag.NO -> EnginePedalReason.NOT_AAOS
            automotive != EngineFlag.YES -> EnginePedalReason.OBSERVATION_UNKNOWN
            permissionDefined == EngineFlag.NO -> EnginePedalReason.PERMISSION_ABSENT
            permissionDefined != EngineFlag.YES -> EnginePedalReason.OBSERVATION_UNKNOWN
            permissionGranted == EngineFlag.NO -> EnginePedalReason.PERMISSION_NOT_GRANTED
            permissionGranted != EngineFlag.YES -> EnginePedalReason.OBSERVATION_UNKNOWN
            else -> EnginePedalReason.PROPERTY_NOT_VERIFIED
        }
        val audio: EngineAudioReason get() = when (playback) {
            EnginePlayback.ACTIVE -> EngineAudioReason.BUSY
            EnginePlayback.IDLE_OBSERVED -> EngineAudioReason.ROUTE_PRIORITY_UNVERIFIED
            EnginePlayback.UNKNOWN -> EngineAudioReason.OBSERVATION_UNKNOWN
        }
        override fun probeText() = "engineCapability automotive=$automotive permissionDefined=$permissionDefined" +
            " permissionGranted=$permissionGranted playback=$playback pedal=$pedal audio=$audio"
    }
    enum class EngineTerminal { COMPLETED_OR_REVOKED, WARNING, SINK_FAILED, OBSERVATION_FAILED, CANCELLED }
    data class EnginePreviewTerminal(val outcome: EngineTerminal) : DiagnosticMarker {
        override fun probeText() = "enginePreviewTerminal outcome=$outcome"
    }
    enum class UpdaterSource { NOT_CHECKED, LISTING_AVAILABLE, CONTENT_READ_CONFIRMED, CONTENT_UNVERIFIED, INCOMPLETE, UNAVAILABLE }
    data class UpdaterCapability(val sdk: Int, val picker: Boolean, val installerPermission: Boolean,
        val installerComponent: Boolean, val network: Boolean, val source: UpdaterSource) : DiagnosticMarker {
        private fun label(value: Boolean) = if (value) "AVAILABLE" else "UNAVAILABLE"
        override fun probeText() = "updaterCapability sdk=$sdk picker=${label(picker)}" +
            " installerPermission=${label(installerPermission)} installerComponent=${label(installerComponent)}" +
            " network=${label(network)} source=$source"
    }

}

internal data class DiagnosticProvenance(val versionCode: Int, val versionName: String, val revision: String)

internal fun encodeTrustedDiagnostic(marker: DiagnosticMarker, at: Instant, producer: DiagnosticProvenance): String? {
    if (producer.versionCode < 1 || !Regex("[0-9]{1,5}(?:\\.[0-9]{1,5}){1,3}").matches(producer.versionName) ||
        !Regex("[a-f0-9]{40}").matches(producer.revision)) return null
    val record = sanitizeDiagnosticLine("$at tag=carprobe ${marker.probeText()}") ?: return null
    return (record.dropLast(1) + ",\"producerVersionCode\":${producer.versionCode}," +
        "\"producerVersionName\":\"${producer.versionName}\",\"producerRevision\":\"${producer.revision}\"}")
        .takeIf { it.length <= LOG_SYNC_MAX_LINE_BYTES }
}
