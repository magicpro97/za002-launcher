package com.magicpro97.za002launcher.tailscale

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.NetworkInterface
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

private const val PACKAGE = "com.tailscale.ipn"
private const val RECEIVER = "$PACKAGE.IPNReceiver"
private const val CONNECT = "$PACKAGE.CONNECT_VPN"

internal fun Context.sendTailscaleConnect() {
    // AutomationActivity can open login/consent. IPNReceiver does not start UI, but upstream
    // StartVPNWorker may post a high-importance notification when Tailscale isn't prepared.
    sendBroadcast(Intent(CONNECT).setClassName(PACKAGE, RECEIVER))
}

private fun Context.hasReceiver(): Boolean =
    packageManager.queryBroadcastReceivers(Intent(CONNECT).setPackage(PACKAGE), 0).any {
        val info = it.activityInfo ?: return@any false
        info.packageName == PACKAGE && info.name == RECEIVER && info.enabled && info.exported &&
            (info.permission == null || checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)
    }

private fun interfaceEvidence(nonVpn: Set<String>): Boolean? = try {
    NetworkInterface.getNetworkInterfaces()?.asSequence()?.any { device ->
        val up = device.isUp
        val loopback = device.isLoopback
        up && !loopback && device.inetAddresses.asSequence().any {
            it.vpnHint(up, loopback, knownNonVpn = device.name in nonVpn)
        }
    }
} catch (_: Exception) {
    null
}

// A callback is only an invalidation. Always take a fresh platform snapshot before dispatch.
internal fun Context.tailscaleLink(manager: ConnectivityManager): Link {
    val app = try {
        packageManager.getApplicationInfo(PACKAGE, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
    val route = app?.enabled == true && hasReceiver()
    var complete = true
    var internet = false
    var vpn = false
    val nonVpnInterfaces = mutableSetOf<String>()
    for (network in manager.allNetworks) {
        val caps = manager.getNetworkCapabilities(network)
        when {
            caps == null -> complete = false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> vpn = true
            else -> {
                val nonVpn = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                if (nonVpn) {
                    manager.getLinkProperties(network)?.interfaceName?.let(nonVpnInterfaces::add)
                }
                internet = internet || usableInternet(
                    internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                    validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                    portal = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
                    nonVpn = nonVpn,
                )
            }
        }
    }
    return Link(
        installed = app != null,
        receiver = route,
        internet = internet.takeIf { it || complete },
        vpn = vpnEvidence(vpn.takeIf { it || complete }, if (vpn) null else interfaceEvidence(nonVpnInterfaces)),
    )
}

internal class LinkCallback(private val invalidate: () -> Unit) : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) = invalidate()
    override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = invalidate()
    override fun onLost(network: Network) = invalidate()
    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = invalidate()
}

internal fun ConnectivityManager.linkChanges(
    resume: ReconnectTrigger,
    capture: () -> ReconnectTrigger,
    onFailure: (Exception) -> Unit,
) = callbackFlow {
    val callback = LinkCallback { trySend(capture()) }
    // Include VPNs even without INTERNET and remove the builder's default NOT_VPN constraint.
    val request = NetworkRequest.Builder()
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
        .build()
    registerNetworkCallback(request, callback)
    trySend(resume)
    awaitClose {
        try {
            unregisterNetworkCallback(callback)
        } catch (error: RuntimeException) {
            onFailure(error)
        }
    }
}.conflate()
