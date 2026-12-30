package com.magicpro97.za002launcher.data.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

internal enum class AuditFlag { YES, NO, UNKNOWN, DENIED }
internal enum class AuditState { ON, OFF, UNKNOWN, DENIED }
internal enum class AuditEligibility { CANDIDATE, UNAVAILABLE, UNKNOWN }

internal fun readFlag(read: () -> Boolean?): AuditFlag = try {
    when (read()) {
        true -> AuditFlag.YES
        false -> AuditFlag.NO
        null -> AuditFlag.UNKNOWN
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: SecurityException) {
    AuditFlag.DENIED
} catch (_: RuntimeException) {
    AuditFlag.UNKNOWN
}

internal fun readState(read: () -> Boolean?): AuditState = try {
    when (read()) {
        true -> AuditState.ON
        false -> AuditState.OFF
        null -> AuditState.UNKNOWN
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: SecurityException) {
    AuditState.DENIED
} catch (_: RuntimeException) {
    AuditState.UNKNOWN
}

private fun oneOf(first: AuditFlag, second: AuditFlag): AuditFlag = when {
    first == AuditFlag.YES || second == AuditFlag.YES -> AuditFlag.YES
    first == AuditFlag.UNKNOWN || second == AuditFlag.UNKNOWN -> AuditFlag.UNKNOWN
    first == AuditFlag.DENIED || second == AuditFlag.DENIED -> AuditFlag.DENIED
    else -> AuditFlag.NO
}

private fun classify(state: AuditState, vararg prerequisites: AuditFlag): AuditEligibility = when {
    state == AuditState.DENIED || prerequisites.any { it == AuditFlag.NO || it == AuditFlag.DENIED } ->
        AuditEligibility.UNAVAILABLE
    state == AuditState.UNKNOWN || prerequisites.any { it == AuditFlag.UNKNOWN } ->
        AuditEligibility.UNKNOWN
    else -> AuditEligibility.CANDIDATE
}

internal data class WifiAudit(
    val hardware: AuditFlag = AuditFlag.UNKNOWN,
    val readPermission: AuditFlag = AuditFlag.UNKNOWN,
    val changePermission: AuditFlag = AuditFlag.UNKNOWN,
    val systemApp: AuditFlag = AuditFlag.UNKNOWN,
    val ownerRole: AuditFlag = AuditFlag.UNKNOWN,
    val restrictionClear: AuditFlag = AuditFlag.UNKNOWN,
    val state: AuditState = AuditState.UNKNOWN,
) {
    /** Candidate for a legitimate SDK path, not proof that a write can succeed on this ROM. */
    val existingRole: AuditFlag get() = oneOf(systemApp, ownerRole)
    val eligibility: AuditEligibility get() =
        classify(state, hardware, readPermission, changePermission, restrictionClear, existingRole)
    val candidate: Boolean get() = eligibility == AuditEligibility.CANDIDATE
}

internal data class MobileAudit(
    val hardware: AuditFlag = AuditFlag.UNKNOWN,
    val activeSubscription: AuditFlag = AuditFlag.UNKNOWN,
    val defaultSubscriptionStable: AuditFlag = AuditFlag.UNKNOWN,
    val modifyPermission: AuditFlag = AuditFlag.UNKNOWN,
    val carrierPrivilege: AuditFlag = AuditFlag.UNKNOWN,
    val state: AuditState = AuditState.UNKNOWN,
) {
    /** A data preference is not actual data connectivity or 4G radio mode. */
    val existingAuthorization: AuditFlag get() = oneOf(modifyPermission, carrierPrivilege)
    val eligibility: AuditEligibility get() =
        classify(state, hardware, activeSubscription, defaultSubscriptionStable, existingAuthorization)
    val candidate: Boolean get() = eligibility == AuditEligibility.CANDIDATE
}

/** Categorical snapshot; raw and typed sinks are selected by the composition owner. */
internal data class NetworkCapabilityObservation(val w: WifiAudit, val m: MobileAudit, val a: AuditState) {
    fun logLine() =
        "networkCapability mode=readOnly writeVerified=false " +
                    "wifiCandidate=${w.candidate} wifiEligibility=${w.eligibility} wifiHardware=${w.hardware} " +
                    "wifiReadPermission=${w.readPermission} wifiChangePermission=${w.changePermission} " +
                    "wifiSystemApp=${w.systemApp} wifiOwnerRole=${w.ownerRole} wifiExistingRole=${w.existingRole} " +
                    "wifiRestrictionClear=${w.restrictionClear} wifiState=${w.state} " +
                    "mobileCandidate=${m.candidate} mobileEligibility=${m.eligibility} mobileHardware=${m.hardware} " +
                    "mobileActiveSubscription=${m.activeSubscription} mobileDefaultStable=${m.defaultSubscriptionStable} " +
                    "mobileModifyPermission=${m.modifyPermission} mobileExistingAuthorization=${m.existingAuthorization} " +
                    "mobileCarrierPrivilege=${m.carrierPrivilege} mobileState=${m.state} " +
                    "airplaneCandidate=false airplaneEligibility=UNAVAILABLE airplaneWriter=UNKNOWN airplaneState=$a"
}

/** One process-lifetime observation, not an active network probe or a command authorization. */
internal class NetworkCapabilityAuditRunner(
    private val scope: CoroutineScope,
    private val wifi: () -> WifiAudit,
    private val mobile: () -> MobileAudit,
    private val airplane: () -> AuditState,
    private val log: (NetworkCapabilityObservation) -> Unit,
) {
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            ensureActive()
            val w = try {
                wifi()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                WifiAudit(state = AuditState.DENIED)
            } catch (_: RuntimeException) {
                WifiAudit()
            }
            ensureActive()
            val m = try {
                mobile()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                MobileAudit(state = AuditState.DENIED)
            } catch (_: RuntimeException) {
                MobileAudit()
            }
            ensureActive()
            val a = try {
                airplane()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                AuditState.DENIED
            } catch (_: RuntimeException) {
                AuditState.UNKNOWN
            }
            ensureActive()
            // Only categorical fixed fields; do not log exception messages, package/subscription IDs,
            // SIM details, network names, IPs, or carrier identifiers.
            log(NetworkCapabilityObservation(w, m, a))
        }
    }
}
