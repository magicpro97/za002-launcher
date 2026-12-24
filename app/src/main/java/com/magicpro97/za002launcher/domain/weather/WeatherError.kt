package com.magicpro97.za002launcher.domain.weather

/** How one weather call failed: the ROM's per-uid socket denial, a network error, or anything else. */
internal enum class WeatherError { EPERM, NETWORK, OTHER }

/**
 * The failure's own kind, from the text the HTTP wrapper and the log carry. `EPERM` / `Operation not
 * permitted` is the ROM's kernel-level socket refusal for this uid: no retry can fix it, so the card
 * goes offline at once. An IO/DNS/timeout is a network that may come back, so the card keeps trying.
 */
internal fun weatherError(text: String): WeatherError {
    val t = text.lowercase()
    return when {
        t.contains("eperm") || t.contains("operation not permitted") -> WeatherError.EPERM
        t.contains("unknownhost") || t.contains("sockettimeout") || t.contains("connectexception") ||
            t.contains("socketexception") || t.contains("ioexception") -> WeatherError.NETWORK
        else -> WeatherError.OTHER
    }
}

/** [weatherError] for a thrown exception: its class and message are the text the log would carry. */
internal fun weatherError(error: Throwable): WeatherError =
    weatherError("${error.javaClass.name}: ${error.message}")

/** The transports a per-uid firewall would have to deny together; each step says what it did. */
internal fun transportLine(tcp443: String, tcp80: String, dns: String, http: String): String =
    "weather transport tcp443=${tcp443.take(120)} tcp80=${tcp80.take(120)} " +
        "dns=${dns.take(120)} http=${http.take(120)}"

/** True when every transport failed the same way: this uid has no usable socket at all. */
internal fun allTransportsEperm(results: List<String>): Boolean =
    results.isNotEmpty() && results.all { it.lowercase().contains("eperm") }
