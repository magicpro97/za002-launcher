package com.magicpro97.za002launcher.data.network

internal enum class NetworkControlId { WIFI, MOBILE }

// Opaque, in-process identity only. Never derived from or logged as a subscription identifier.
internal class NetworkBindingIdentity

internal data class PendingNetworkCommand(
    val id: NetworkControlId, val target: AuditState, val identity: NetworkBindingIdentity,
)

/**
 * Pure command state. Inputs must already be qualified by current SDK capability and
 * observation; unknown/denied is never visible as a usable control. Admission here alone
 * is not authority to perform an actual write. The backend must recheck independently.
 */
internal data class NetworkCommandState(
    val wifi: AuditState = AuditState.UNKNOWN,
    val mobile: AuditState = AuditState.UNKNOWN,
    val pending: PendingNetworkCommand? = null,
    val wifiIdentity: NetworkBindingIdentity? = null,
    val mobileIdentity: NetworkBindingIdentity? = null,
) {
    fun state(id: NetworkControlId) = when (id) {
        NetworkControlId.WIFI -> wifi
        NetworkControlId.MOBILE -> mobile
    }

    fun identity(id: NetworkControlId) = when (id) {
        NetworkControlId.WIFI -> wifiIdentity
        NetworkControlId.MOBILE -> mobileIdentity
    }

    fun admit(id: NetworkControlId, realParked: Boolean): NetworkCommandState? {
        if (!realParked || pending != null) return null
        val binding = identity(id) ?: return null
        val target = when (state(id)) {
            AuditState.ON -> AuditState.OFF
            AuditState.OFF -> AuditState.ON
            else -> return null
        }
        return copy(pending = PendingNetworkCommand(id, target, binding))
    }

    fun observe(observed: NetworkCommandState): NetworkCommandState {
        val command = pending ?: return observed.copy(pending = null)
        if (observed.identity(command.id) !== command.identity) return observed.copy(pending = null)
        return when (observed.state(command.id)) {
            command.target, AuditState.DENIED, AuditState.UNKNOWN -> observed.copy(pending = null)
            else -> observed.copy(pending = command)
        }
    }

    /** A failed/unconfirmed action hides that control; never invent the requested value. */
    fun fail(): NetworkCommandState = when (pending?.id) {
        NetworkControlId.WIFI -> copy(wifi = AuditState.UNKNOWN, pending = null)
        NetworkControlId.MOBILE -> copy(mobile = AuditState.UNKNOWN, pending = null)
        null -> this
    }
}
