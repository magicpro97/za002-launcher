package com.magicpro97.za002launcher.data.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Process
import android.net.TrafficStats
import android.provider.Settings
import android.net.Network
import android.net.NetworkRequest
import com.magicpro97.za002launcher.data.Http
import com.magicpro97.za002launcher.data.hasAidInet
import com.magicpro97.za002launcher.data.parseGroups
import com.magicpro97.za002launcher.domain.network.NET_BLOCK_SETTINGS
import com.magicpro97.za002launcher.domain.network.netApiLine
import com.magicpro97.za002launcher.domain.network.netDiagLine
import com.magicpro97.za002launcher.domain.network.netInfoLine
import com.magicpro97.za002launcher.domain.network.netLabel
import com.magicpro97.za002launcher.domain.network.netReqLine
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.DatagramSocket
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import io.ktor.http.HttpMethod

/** The name `netdiag` resolves, and the address it opens a TCP handshake to. */
internal const val NETDIAG_HOST = "api.open-meteo.com"
internal const val NETDIAG_TCP_HOST = "1.1.1.1"
internal const val NETDIAG_TCP_MS = 4_000

/** The app's own gid check, read off /proc/self/status; a missing file reads as no gid (safe side). */
internal fun aidInet(): Boolean = hasAidInet(
    runCatching { java.io.File("/proc/self/status").readText() }.getOrNull().let(::parseGroups),
)

/** `ok`, or the exception that stopped the step, verbatim and short. */
internal fun step(block: () -> Unit): String = runCatching { block(); "ok" }
    .getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }

/** One connect to [host]:[port], closed at once: the socket() itself is what a ROM firewall denies. */
internal fun tcpTo(host: String, port: Int): String = step {
    Socket().use { it.connect(InetSocketAddress(host, port), NETDIAG_TCP_MS) }
}

/**
 * Measures why this process can or cannot reach the network, for one `netdiag` line: the INTERNET
 * grant held by the app's own uid, the active transport, one DNS lookup and one TCP connect (opened
 * and closed at once, no data). Every step catches its own exception and reports class + message.
 *
 * Blocking: DNS and the connect take up to [NETDIAG_TCP_MS], so call it from an IO coroutine.
 */
internal fun Context.netDiag(): String {
    val uid = Process.myUid()
    val inet = checkPermission(Manifest.permission.INTERNET, Process.myPid(), uid) ==
        PackageManager.PERMISSION_GRANTED
    val caps = runCatching {
        val manager = getSystemService(ConnectivityManager::class.java)
        manager?.getNetworkCapabilities(manager.activeNetwork)
    }.getOrNull()
    val net = when {
        caps == null -> "none"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
        else -> "other"
    }
    val dns = runCatching {
        InetAddress.getByName(NETDIAG_HOST)
        "ok"
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }
    val tcp = runCatching {
        Socket().use { it.connect(InetSocketAddress(NETDIAG_TCP_HOST, 443), NETDIAG_TCP_MS) }
        "ok"
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }
    // The gid check comes last so it says nothing about a step that already failed: the groups are
    // the same no matter how DNS or the connect went.
    val groups = runCatching { java.io.File("/proc/self/status").readText() }.getOrNull()
        .let(::parseGroups)
    val gid = hasAidInet(groups)
    return netDiagLine(uid, inet, netLabel(net, gid, tcp), groups ?: "none", gid, dns, tcp)
}

/**
 * The second pass behind a `netdiag` whose TCP fails with EPERM even though `inet=granted` and DNS
 * works - the case the unit logs. It separates a per-uid ROM firewall from a missing network handle:
 * kernel interfaces, the active network and its caps, a UDP socket (needs no route), TCP by name to
 * 443 and 80, a ping (any app may exec it) and one HTTP HEAD over the default route.
 * Every step reports its own exception; nothing here throws to the caller. Blocking: call from IO.
 */
internal suspend fun Context.netDiag2(client: Http): String {
    val ifaces = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { n -> runCatching { n.isUp }.getOrDefault(false) }
            .joinToString(",") { n ->
                val ips = n.inetAddresses.toList().joinToString("+") { it.hostAddress ?: "?" }
                "${n.name}:$ips"
            }
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }

    val manager = runCatching { getSystemService(ConnectivityManager::class.java) }.getOrNull()
    val network = runCatching { manager?.activeNetwork }.getOrNull()
    val caps = runCatching { network?.let { manager?.getNetworkCapabilities(it) } }.getOrNull()
    val active = when {
        network == null -> "none"
        caps == null -> "unknown"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
        else -> "other"
    }
    val capList = caps?.let { c ->
        listOf(
            "INTERNET" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            "VALIDATED" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            "NOT_RESTRICTED" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED),
            "NOT_VPN" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN),
            "CAPTIVE_PORTAL" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
        ).filter { it.second }.joinToString("+") { it.first }
    } ?: "none"

    val udp = step { DatagramSocket().use { } }
    val tcp443 = tcpTo(NETDIAG_HOST, 443)
    val tcp80 = tcpTo(NETDIAG_HOST, 80)
    val ping = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("/system/bin/ping", "-c", "1", "8.8.8.8"))
        try {
            if (p.waitFor(4, TimeUnit.SECONDS)) "exit=${p.exitValue()}" else {
                p.destroyForcibly()
                "timeout"
            }
        } finally {
            try { p.inputStream.close() } catch (_: Throwable) {}
            try { p.errorStream.close() } catch (_: Throwable) {}
            try { p.outputStream.close() } catch (_: Throwable) {}
        }
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }
    // ponytail: HEAD on the default route only; a redirecting CDN answer is still an answer. The
    // engine has no per-request Network pin, so `netdiag2` reports what the route did, not a bind.
    val head = client.call("https://$NETDIAG_HOST/", method = HttpMethod.Head, timeoutMs = NETDIAG_TCP_MS.toLong())
    val http = head.failure ?: head.status.toString()

    return "netdiag2 interfaces=$ifaces active=$active caps=$capList " +
        "udp=$udp tcp443=$tcp443 tcp80=$tcp80 ping=$ping http=$http"
}

/** The blocking-network settings, from Global first and System second; unset reads as empty. */
internal fun Context.netSettings(): Map<String, String> = NET_BLOCK_SETTINGS.associateWith { key ->
    runCatching { Settings.Global.getString(contentResolver, key) }.getOrNull()
        ?: runCatching { Settings.System.getString(contentResolver, key) }.getOrNull()
        ?: ""
}

/** Every network the unit reports, with its type and state, plus the app uid's received bytes. */
@Suppress("DEPRECATION")
internal fun Context.netInfo(): String {
    val manager = runCatching { getSystemService(ConnectivityManager::class.java) }.getOrNull()
    val nets = runCatching { manager?.allNetworks?.toList().orEmpty() }.getOrDefault(emptyList())
    val rows = nets.joinToString(",") { network ->
        val info = runCatching { manager?.getNetworkInfo(network) }.getOrNull()
        "${network.networkHandle}:${info?.typeName ?: "?"}:${info?.state ?: "?"}"
    }.ifEmpty { "none" }
    val rx = runCatching { TrafficStats.getUidRxBytes(Process.myUid()) }.getOrDefault(-1L)
    return netInfoLine(rows, rx)
}

/** One INTERNET request waits this long before reporting `net req onUnavailable`. */
internal const val NET_REQ_MS = 10_000L

/** Transport and the two caps that matter, as one short `wifi+INTERNET+VALIDATED` token list. */
internal fun capText(caps: NetworkCapabilities?): String {
    if (caps == null) return "none"
    val parts = mutableListOf<String>()
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) parts += "wifi"
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) parts += "mobile"
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) parts += "ethernet"
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) parts += "vpn"
    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) parts += "INTERNET"
    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) parts += "VALIDATED"
    return parts.joinToString("+").ifEmpty { "none" }
}

/**
 * The network a request should go through, and one line on what the app was handed: the active
 * Network, its caps and whether a socket binds to it; when there is none, one INTERNET request is
 * made and waited on for up to [NET_REQ_MS]. The unit logs `active=none caps=none` while a Termux
 * shell on the same ROM pings fine, so the request path is asked, not assumed. Blocking: IO only.
 */
internal fun Context.wantedNetwork(log: (String) -> Unit): Network? {
    val manager = runCatching { getSystemService(ConnectivityManager::class.java) }.getOrNull()
    val active = runCatching { manager?.activeNetwork }.getOrNull()
    val caps = runCatching { active?.let { manager?.getNetworkCapabilities(it) } }.getOrNull()
    val bindOk = active != null && step { Socket().use { active.bindSocket(it) } } == "ok"
    log(netApiLine(active?.networkHandle?.toString() ?: "none", capText(caps), bindOk))
    if (active != null) return active
    if (manager == null) return null
    val latch = CountDownLatch(1)
    var found: Network? = null
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            found = network
            latch.countDown()
        }

        override fun onUnavailable() = latch.countDown()
    }
    val asked = runCatching {
        manager.requestNetwork(
            NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
            callback,
            NET_REQ_MS.toInt(),
        )
    }.isSuccess
    if (!asked) {
        log(netReqLine(null))
        return null
    }
    latch.await(NET_REQ_MS + 1_000L, TimeUnit.MILLISECONDS)
    try { manager.unregisterNetworkCallback(callback) } catch (_: Throwable) {}
    log(netReqLine(found?.networkHandle))
    return found
}
