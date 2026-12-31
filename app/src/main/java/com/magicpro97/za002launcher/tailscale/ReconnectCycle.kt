package com.magicpro97.za002launcher.tailscale

import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.drivingState
import java.net.Inet4Address
import java.net.InetAddress
import kotlinx.coroutines.delay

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

/** Serialized by the owner. A send, including a denied one, consumes an attempt until VPN evidence arrives. */
internal class ReconnectCycle {
    var retryAt: Long? = null
        private set
    private var lastAuto: Long? = null
    private var lastSend: Long? = null
    private var attempts = 0
    private var online: Boolean? = null
    private var enabled: Boolean? = null

    fun reset() {
        attempts = 0
        retryAt = null
    }

    fun settingChanged(value: Boolean) {
        if (enabled != value) reset()
        enabled = value
    }

    fun observe(link: Link) {
        if (link.vpn == true || (online == false && link.internet == true)) reset()
        link.internet?.let { online = it }
    }

    fun request(
        now: Long,
        link: Link,
        auto: Boolean,
        manual: Boolean,
        safe: () -> Boolean,
        broadcast: () -> Unit,
    ): String {
        retryAt = null
        observe(link)
        settingChanged(auto)
        when {
            !manual && !auto -> return "skip=disabled"
            link.installed != true -> return "skip=package"
            !link.receiver -> return "skip=receiver"
            link.internet != true -> return "skip=internet"
            link.vpn == true -> return "skip=vpn-transport"
            link.vpn == null -> return "skip=vpn-unknown"
            !manual && attempts >= 3 -> return "skip=limit"
            !safe() -> return "skip=interrupted"
        }
        val duplicateUntil = (lastSend ?: -1_000L) + 1_000
        val cooldownUntil = (lastAuto ?: -60_000L) + 60_000
        if (now < duplicateUntil || (!manual && now < cooldownUntil)) {
            if (!manual) retryAt = maxOf(duplicateUntil, cooldownUntil)
            return if (now < duplicateUntil) "skip=duplicate" else "skip=cooldown"
        }
        if (manual) reset() else {
            lastAuto = now
            attempts++
            if (attempts < 3) retryAt = now + 60_000
        }
        lastSend = now
        return try {
            broadcast()
            "sent=IPNReceiver attempts=$attempts delivery=unconfirmed"
        } catch (error: RuntimeException) {
            "failed=IPNReceiver cause=${error.javaClass.simpleName}"
        }
    }
}

/** One child of the resumed session. Each fresh snapshot must explicitly arm the next deadline. */
internal suspend fun retryUnconfirmed(first: Long, now: () -> Long, refresh: suspend () -> Long?) {
    var deadline = first
    while (true) {
        delay((deadline - now()).coerceAtLeast(0))
        deadline = refresh() ?: return
    }
}
