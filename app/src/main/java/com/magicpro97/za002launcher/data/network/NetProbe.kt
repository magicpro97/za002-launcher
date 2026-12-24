package com.magicpro97.za002launcher.data.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Process
import com.magicpro97.za002launcher.data.hasAidInet
import com.magicpro97.za002launcher.data.parseGroups
import com.magicpro97.za002launcher.domain.network.netDiagLine
import com.magicpro97.za002launcher.domain.network.netLabel
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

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
