package com.magicpro97.za002launcher.domain.network


/** The transport the app's own process sees; no active network at all is `none`. */
internal fun appNetLine(wifi: Boolean, cellular: Boolean): String =
    "app net=" + when {
        wifi -> "wifi"
        cellular -> "mobile"
        else -> "none"
    }

/** One real HTTP attempt from inside the app, so the card's own path is what gets measured. */
internal fun appHttpLine(status: Int, latencyMs: Long): String =
    "app http status=$status latencyMs=$latencyMs"

/** The failed attempt: exception class, message and the URL it asked, cut at 120 chars. */
internal fun appHttpFailLine(error: Throwable, url: String): String =
    "app http failed ${error.javaClass.name}: ${error.message} url=${url.take(120)}"

/**
 * What the `net=` field says. No [AID_INET] gid beats everything else: the socket is refused before
 * any transport is consulted. With the gid, an EPERM on a plain TCP connect is the ROM's own filter;
 * any other failure is an ordinary network error and the real transport stands.
 */
internal fun netLabel(transport: String, aidInet: Boolean, tcp: String): String = when {
    !aidInet -> "no_aid_inet"
    tcp.lowercase().contains("eperm") -> "rom_firewall"
    else -> transport
}

/**
 * The app's own network standing: its uid, whether the INTERNET permission is granted to it, whether
 * the process holds gid [AID_INET], the `net=` verdict ([netLabel]), its raw group list, one DNS
 * lookup and one TCP connect. `inet=denied` is the permission; `aid_inet=no` under a granted
 * permission is the process/gid mismatch and is what `net=no_aid_inet` reports.
 */
internal fun netDiagLine(
    uid: Int,
    inet: Boolean,
    net: String,
    groups: String,
    aidInet: Boolean,
    dns: String,
    tcp: String,
): String =
    "netdiag uid=$uid inet=${if (inet) "granted" else "denied"} " +
        "aid_inet=${if (aidInet) "yes" else "no"} net=$net groups=$groups dns=$dns tcp=$tcp"

/** The network the app is handed (`active`), its caps, and whether a raw socket binds to it. */
internal fun netApiLine(active: String, caps: String, bindOk: Boolean): String =
    "net api active=$active caps=$caps bindok=$bindOk"

/** A requested INTERNET network: the handle handed back, or that none arrived inside the timeout. */
internal fun netReqLine(handle: Long?): String =
    if (handle == null) "net req onUnavailable" else "net req onAvailable=$handle"

/** Every network the unit reports (id, type, state) plus the app uid's received bytes. */
internal fun netInfoLine(nets: String, uidRx: Long): String = "net info nets=$nets uidRxBytes=$uidRx"

/** Read-only dump of the settings a vendor ROM uses to keep one uid off the network. */
internal fun netSettingsLine(values: Map<String, String>): String =
    "net settings " + NET_BLOCK_SETTINGS.joinToString(" ") { "$it=${values[it]?.ifEmpty { "unset" } ?: "unset"}" }

/** Settings a vendor ROM writes to keep one uid off the network. Read only, never written. */
internal val NET_BLOCK_SETTINGS = listOf(
    "restrict_network_type0", "net_uidfw", "mobile_data", "hcn_AirplaneMode", "data_saver_mode",
)
