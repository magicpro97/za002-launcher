package com.magicpro97.za002launcher

import android.os.SystemClock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Goong Speed Limit. The key rides in BuildConfig.GOONG_APIKEY, never in source. */
internal const val GOONG_ENDPOINT = "https://speedlimit.goong.io/api/v1/speedlimit"

/** Provider id, also the log's provider column. */
internal const val GOONG = "goong"

/**
 * One posted limit. `maxSpeed` is the limit for this direction; `reSpeed` is Goong's reverse
 * direction figure, kept only because the reply carries it when no `bearing` is sent.
 */
internal data class SpeedLimit(val maxSpeed: Int, val reSpeed: Int?, val source: String)

/**
 * One source of posted limits. The pane reads a chain of these, so VietMap's Speed Alert SDK can
 * join later without touching [AddressProvider].
 *
 * ponytail: plug the VietMap Speed Alert SDK in here when enterprise access exists — its Android
 * artifact is not public (maven `vn/vietmap/VietmapSpeedAlertSDK` → 404, jitpack → 401), and the
 * route API exposes only `history_speed`, not a limit. No placeholder implementation.
 */
internal interface SpeedLimitSource {
    val id: String

    /** The posted limit at this fix, or null when the source has none or is failing. Blocking. */
    fun limit(lat: Double, lon: Double): SpeedLimit?

    /** HTTP status of the last fetch: 0 when the request never got a reply, 200 when it did. */
    val lastStatus: Int
}

/**
 * The sources to try, in order: Goong today. A blank key means the owner has not wired Goong, so the
 * list is empty and the pane keeps its dash without asking anyone.
 */
internal fun speedLimitSources(goongKey: String, log: AppLog): List<SpeedLimitSource> =
    listOfNotNull(goongKey.takeIf { it.isNotBlank() }?.let { GoongSpeedLimit(it, log) })

/**
 * The posted limit in a Goong reply, or null when the body has none. `max_speed` is the limit for
 * the direction asked; a missing, zero or unparsable reply means "no number", never a made-up one.
 * Pure for the tests.
 */
internal fun parseGoongSpeedLimit(json: String): SpeedLimit? = runCatching {
    val reply = JSONObject(json)
    val max = reply.optInt("max_speed", 0).takeIf { it > 0 } ?: return@runCatching null
    SpeedLimit(max, reply.optInt("re_speed", 0).takeIf { it > 0 }, GOONG)
}.getOrNull()

/**
 * The toast line for a Goong failure, or null when the reply is a 2xx. A 401/403 is the expected
 * state while the key has not been given the Speed Limit service, so it says that instead of
 * printing the status; anything else is the generic "no limit yet". Pure for the tests.
 */
internal fun goongErrorText(code: Int): String? = when {
    code in 200..299 -> null
    code == 401 || code == 403 -> "Goong chưa bật Speed Limit"
    else -> "Goong lỗi — chưa có giới hạn tốc độ"
}

/**
 * Goong's live implementation: one HTTPS GET per fix, one log line per attempt (provider, status or
 * exception class, latency, lat/lon to 3 decimals, result). The key never reaches the log.
 */
internal class GoongSpeedLimit(
    private val apiKey: String,
    private val log: AppLog,
) : SpeedLimitSource {

    override val id: String = GOONG

    override var lastStatus: Int = 0
        private set

    override fun limit(lat: Double, lon: Double): SpeedLimit? {
        val started = SystemClock.elapsedRealtime()
        var body: String? = null
        var failure: String? = null
        runCatching {
            val url = URL("$GOONG_ENDPOINT?lat=$lat&lon=$lon&api_key=$apiKey")
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = ADDRESS_TIMEOUT_MS.toInt()
                connection.readTimeout = ADDRESS_TIMEOUT_MS.toInt()
                connection.setRequestProperty("Accept", "application/json")
                lastStatus = connection.responseCode
                val stream = if (lastStatus in 200..299) connection.inputStream else connection.errorStream
                body = stream?.bufferedReader()?.use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }.onFailure { failure = it.javaClass.simpleName }
        if (failure != null) lastStatus = 0
        val limit = if (failure == null && lastStatus in 200..299) body?.let(::parseGoongSpeedLimit) else null
        log.write(
            level = when {
                failure != null -> "ERROR"
                lastStatus in 200..299 -> "INFO"
                else -> "WARN"
            },
            provider = GOONG,
            status = failure ?: lastStatus.toString(),
            latencyMs = SystemClock.elapsedRealtime() - started,
            lat = lat,
            lon = lon,
            result = when {
                failure != null -> "network error"
                lastStatus !in 200..299 -> "$lastStatus unauthorized-or-failed"
                limit == null -> "no max_speed"
                else -> "max_speed=${limit.maxSpeed}"
            },
        )
        return limit
    }
}
