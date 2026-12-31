package com.magicpro97.za002launcher.tailscale

import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.drivingState
import java.net.Inet4Address
import java.net.InetAddress

internal fun DrivingSample?.permitsConnect(now: Long, reverse: Boolean, resumed: Boolean) =
    resumed && this?.speedKmh == 0 && drivingState(now, reverse) == DrivingState.PARKED

internal fun InetAddress.vpnHint(up: Boolean, loopback: Boolean, knownNonVpn: Boolean = false): Boolean {
    if (knownNonVpn || !up || loopback || this !is Inet4Address) return false
    val bytes = address
    return bytes[0].toInt() == 100 && bytes[1].toInt() in 64..127
}

/** Never let a buffered event acquire authorization it lacked at arrival. */
internal class ReconnectTrigger(parked: () -> Boolean, stillCurrent: () -> Boolean) {
    val allowedAtArrival = parked()
    val safe = { allowedAtArrival && stillCurrent() && parked() }
}

/** Single collector per resumed session. A conflated wake keeps its own guard only once. */
internal class ReconnectEvents(private val resume: ReconnectTrigger) {
    private var seenWake: ReconnectTrigger? = null
    class Event(val wake: Boolean, val safe: () -> Boolean)

    fun consume(network: ReconnectTrigger, wake: ReconnectTrigger?, initial: Boolean): Event {
        if (wake != null && wake !== seenWake) {
            seenWake = wake
            return Event(true, wake.safe)
        }
        // Registration also reports existing networks. They cannot re-authorize resume.
        return Event(false) { (!initial || resume === network || resume.safe()) && network.safe() }
    }
}

internal fun usableInternet(internet: Boolean, validated: Boolean, portal: Boolean, nonVpn: Boolean) =
    internet && nonVpn && validated && !portal

internal fun vpnEvidence(transport: Boolean?, address: Boolean?): Boolean? = when {
    transport == true -> true
    transport == false && address == false -> false
    else -> null
}

internal data class Link(
    val installed: Boolean? = null,
    val receiver: Boolean = false,
    val internet: Boolean? = null,
    val vpn: Boolean? = null,
) {
    val canConnect get() = installed == true && receiver && internet == true && vpn == false
}

/** Serialized by the owner. A real sleep/wake boundary is the only new auto opportunity. */
internal class ReconnectCycle {
    private var submittedEpoch: Long? = null
    private var lastAuto: Long? = null
    private var lastSend: Long? = null
    private var denied = false

    // Package visibility cannot disprove a prior framework denial. Fail closed for this owner.
    fun available(link: Link): Link = if (denied) link.copy(receiver = false) else link

    fun request(
        now: Long,
        link: Link,
        auto: Boolean,
        manual: Boolean,
        safe: () -> Boolean,
        epoch: Long = 0,
        broadcast: () -> Unit,
    ): String {
        when {
            denied -> return "skip=access-denied"
            !manual && !auto -> return "skip=disabled"
            link.installed != true -> return "skip=package"
            !link.receiver -> return "skip=receiver"
            link.internet != true -> return "skip=internet"
            link.vpn == true -> return "skip=vpn-transport"
            link.vpn == null -> return "skip=vpn-unknown"
            !manual && submittedEpoch == epoch -> return "skip=already-requested"
            lastSend?.let { now - it < 1_000 } == true -> return "skip=duplicate"
            !manual && lastAuto?.let { now - it < 60_000 } == true -> return "skip=cooldown"
            !safe() -> return "skip=interrupted"
        }
        submittedEpoch = epoch
        if (!manual) lastAuto = now
        lastSend = now
        return try {
            broadcast()
            "sent=IPNReceiver delivery=unconfirmed"
        } catch (error: RuntimeException) {
            if (error is SecurityException) denied = true
            "failed=IPNReceiver cause=${error.javaClass.simpleName}"
        }
    }
}
