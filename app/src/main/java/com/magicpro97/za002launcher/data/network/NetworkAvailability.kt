package com.magicpro97.za002launcher.data.network

/** A primary missing prerequisite, not a promise of platform write support. */
internal enum class AvailabilityReason { HARDWARE, PERMISSION, ACCESS, RESTRICTION, SUBSCRIPTION, STATE, CANDIDATE, NOT_CHECKED }
internal enum class ObserverEvidence { NOT_ATTEMPTED, REGISTRATION_ATTEMPTED, REGISTERED, UNAVAILABLE, STALE_BINDING }
internal enum class HeaderAvailability { INACTIVE, NO_CAPABILITY, PARK_REQUIRED, GEOMETRY, RESERVED_LOCKED, VISIBLE }
internal data class NetworkObserverEvidence(
    val wifi: AvailabilityReason, val wifiFlag: AuditFlag, val wifiObserver: ObserverEvidence,
    val mobile: AvailabilityReason, val mobileFlag: AuditFlag, val mobileObserver: ObserverEvidence,
)

internal fun WifiAudit.availabilityReason(): AvailabilityReason = when {
    hardware != AuditFlag.YES -> AvailabilityReason.HARDWARE
    readPermission != AuditFlag.YES || changePermission != AuditFlag.YES -> AvailabilityReason.PERMISSION
    existingRole != AuditFlag.YES -> AvailabilityReason.ACCESS
    restrictionClear != AuditFlag.YES -> AvailabilityReason.RESTRICTION
    state != AuditState.ON && state != AuditState.OFF -> AvailabilityReason.STATE
    else -> AvailabilityReason.CANDIDATE
}
internal fun MobileAudit.availabilityReason(): AvailabilityReason = when {
    hardware != AuditFlag.YES -> AvailabilityReason.HARDWARE
    existingAuthorization != AuditFlag.YES -> AvailabilityReason.ACCESS
    activeSubscription != AuditFlag.YES || defaultSubscriptionStable != AuditFlag.YES -> AvailabilityReason.SUBSCRIPTION
    state != AuditState.ON && state != AuditState.OFF -> AvailabilityReason.STATE
    else -> AvailabilityReason.CANDIDATE
}
internal fun headerAvailability(anyAvailable: Boolean, parked: Boolean, previouslyReserved: Boolean,
    layoutPresent: Boolean): HeaderAvailability = when {
    layoutPresent && !parked -> HeaderAvailability.RESERVED_LOCKED
    layoutPresent -> HeaderAvailability.VISIBLE
    !anyAvailable && (parked || !previouslyReserved) -> HeaderAvailability.NO_CAPABILITY
    !parked && !previouslyReserved -> HeaderAvailability.PARK_REQUIRED
    else -> HeaderAvailability.GEOMETRY
}

private fun AuditState.evidence() = when (this) {
    AuditState.ON, AuditState.OFF -> AuditFlag.YES
    AuditState.UNKNOWN -> AuditFlag.UNKNOWN
    AuditState.DENIED -> AuditFlag.DENIED
}
internal fun WifiAudit.availabilityFlag() = when (availabilityReason()) {
    AvailabilityReason.HARDWARE -> hardware
    AvailabilityReason.PERMISSION -> if (readPermission != AuditFlag.YES) readPermission else changePermission
    AvailabilityReason.ACCESS -> existingRole
    AvailabilityReason.RESTRICTION -> restrictionClear
    AvailabilityReason.STATE, AvailabilityReason.CANDIDATE -> state.evidence()
    else -> AuditFlag.UNKNOWN
}
internal fun MobileAudit.availabilityFlag() = when (availabilityReason()) {
    AvailabilityReason.HARDWARE -> hardware
    AvailabilityReason.SUBSCRIPTION -> if (activeSubscription != AuditFlag.YES) activeSubscription else defaultSubscriptionStable
    AvailabilityReason.ACCESS -> existingAuthorization
    AvailabilityReason.STATE, AvailabilityReason.CANDIDATE -> state.evidence()
    else -> AuditFlag.UNKNOWN
}

internal data class RadioEvidence(val reason: AvailabilityReason, val flag: AuditFlag, val observer: ObserverEvidence)
internal data class ObserverSnapshot(val wifi: RadioEvidence, val mobile: RadioEvidence, val mobileGeneration: Any? = null)

internal class ObserverSnapshotLane(private val owner: Any) {
    private val unknown = RadioEvidence(AvailabilityReason.NOT_CHECKED, AuditFlag.UNKNOWN, ObserverEvidence.NOT_ATTEMPTED)
    private val state = java.util.concurrent.atomic.AtomicReference(ObserverSnapshot(unknown, unknown))
    val current get() = state.get()
    fun belongsTo(token: Any) = owner === token
    fun isCurrent(snapshot: ObserverSnapshot) = state.get() === snapshot
    fun replaceWifi(evidence: RadioEvidence) = state.updateAndGet { it.copy(wifi = evidence) }
    fun replaceMobile(generation: Any?, evidence: RadioEvidence) =
        state.updateAndGet { it.copy(mobileGeneration = generation, mobile = evidence) }
    fun observeMobile(expected: ObserverSnapshot, generation: Any?, evidence: RadioEvidence): ObserverSnapshot? =
        observe(expected, generation, expected.wifi, evidence)
    fun observe(expected: ObserverSnapshot, generation: Any?, wifi: RadioEvidence, mobile: RadioEvidence): ObserverSnapshot? {
        if (expected.mobileGeneration !== generation) return null
        val next = expected.copy(wifi = wifi, mobile = mobile)
        return next.takeIf { state.compareAndSet(expected, it) }
    }
}
internal fun WifiAudit.radioEvidence(observer: ObserverEvidence) =
    RadioEvidence(availabilityReason(), availabilityFlag(), observer)
internal fun MobileAudit.radioEvidence(observer: ObserverEvidence) =
    RadioEvidence(availabilityReason(), availabilityFlag(), observer)
