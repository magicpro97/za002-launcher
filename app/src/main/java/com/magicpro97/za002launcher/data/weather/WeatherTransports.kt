package com.magicpro97.za002launcher.data.weather

import android.content.Context
import com.magicpro97.za002launcher.data.Http
import com.magicpro97.za002launcher.data.network.NETDIAG_HOST
import com.magicpro97.za002launcher.data.network.NETDIAG_TCP_MS
import com.magicpro97.za002launcher.data.network.step
import com.magicpro97.za002launcher.data.network.tcpTo
import com.magicpro97.za002launcher.domain.weather.allTransportsEperm
import com.magicpro97.za002launcher.domain.weather.transportLine
import io.ktor.http.HttpMethod
import java.net.InetAddress

/**
 * The transport steps behind a weather failure, tried in order and each logged: raw TCP to 1.1.1.1
 * on 443 then 80, a name lookup (DNS already works on this unit), and one plain-HTTP HEAD. When all
 * of them come back `EPERM` the ROM denies this uid every socket, which is the unit's own case.
 * Blocking: call from IO.
 */
internal suspend fun Context.weatherTransports(http: Http, log: (String) -> Unit) {
    val tcp443 = tcpTo("1.1.1.1", 443)
    val tcp80 = tcpTo("1.1.1.1", 80)
    val dns = step { InetAddress.getByName(NETDIAG_HOST) }
    val reply = http.call("http://$NETDIAG_HOST/", method = HttpMethod.Head, timeoutMs = NETDIAG_TCP_MS.toLong())
        .let { it.failure ?: "status=${it.status}" }
    log(transportLine(tcp443, tcp80, dns, reply))
    if (allTransportsEperm(listOf(tcp443, tcp80, dns, reply))) log("weather all-transports=eperm")
}
