package com.magicpro97.za002launcher.tailscale

import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.drivingState
import java.net.Inet4Address
import java.net.InetAddress

internal fun DrivingSample?.permitsConnect(now: Long, reverse: Boolean, resumed: Boolean) =
    resumed && this?.speedKmh == 0 && drivingState(now, reverse) == DrivingState.PARKED

internal fun InetAddress.vpnHint(up: Boolean, loopback: Boolean): Boolean {
    if (!up || loopback || this !is Inet4Address) return false
    val bytes = address
    return bytes[0].toInt() == 100 && bytes[1].toInt() in 64..127
}

internal fun vpnEvidence(transport: Boolean?, address: Boolean?): Boolean? = when {
    transport == true || address == true -> true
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
    private var lastAuto: Long? = null
    private var lastSend: Long? = null
    private var attempts = 0
    private var online: Boolean? = null
    private var enabled: Boolean? = null

    fun reset() { attempts = 0 }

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
        observe(link)
        settingChanged(auto)
        when {
            !manual && !auto -> return "skip=disabled"
            link.installed != true -> return "skip=package"
            !link.receiver -> return "skip=receiver"
            link.internet != true -> return "skip=internet"
            link.vpn != false -> return "skip=vpn-active-or-unknown"
            lastSend?.let { now - it < 1_000 } == true -> return "skip=duplicate"
            !manual && attempts >= 3 -> return "skip=limit"
            !manual && lastAuto?.let { now - it < 60_000 } == true -> return "skip=cooldown"
            !safe() -> return "skip=interrupted"
        }
        if (manual) reset() else {
            lastAuto = now
            attempts++
        }
        lastSend = now
        return try {
            broadcast()
            "sent=IPNReceiver attempts=$attempts"
        } catch (error: RuntimeException) {
            "failed=IPNReceiver cause=${error.javaClass.simpleName}"
        }
    }
}
