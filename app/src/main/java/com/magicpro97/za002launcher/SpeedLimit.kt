package com.magicpro97.za002launcher

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** TomTom Snap to Roads: the default once the owner pastes a key (free tier 2,500 requests/month). */
internal const val TOMTOM_ENDPOINT = "https://api.tomtom.com/snapToRoads/1"

/** Public OSM Valhalla instance: free, no key, used while no TomTom key is configured. */
internal const val VALHALLA_ENDPOINT = "https://valhalla1.openstreetmap.de/trace_attributes"

/** Goong Speed Limit: kept for after the owner signs up; 401/403 until the service is enabled. */
internal const val GOONG_ENDPOINT = "https://speedlimit.goong.io/api/v1/speedlimit"

/** Provider ids, also the log's provider column. */
internal const val TOMTOM = "tomtom"
internal const val TOMTOM_RECOMMENDED = "tomtom-recommended"
internal const val VALHALLA = "valhalla"
internal const val GOONG = "goong"

/** One speed-limit source's timeout: 5 s, so failing sources cannot stall a fix. */
internal const val SPEED_LIMIT_TIMEOUT_MS = 5_000

/** A fix, bare. Kept out of android.location so the shape helpers stay testable on the JVM. */
internal data class LatLng(val lat: Double, val lon: Double)

/** One posted limit in km/h, with the provider that answered. */
internal data class SpeedLimit(val maxSpeed: Int, val source: String)

/**
 * One source of posted limits. The chain stops at the first number, so the order decides cost:
 * TomTom (only with a key) → Valhalla (free, keyless) → Goong (only with a key).
 *
 * ponytail: plug the VietMap Speed Alert SDK in here when enterprise access exists — its Android
 * artifact is not public (maven `vn/vietmap/VietmapSpeedAlertSDK` → 404, jitpack → 401), and the
 * route API exposes only `history_speed`, not a limit. No placeholder implementation.
 */
internal interface SpeedLimitSource {
    val id: String

    /**
     * The posted limit at this fix, or null when the source has none or is failing. Blocking, so
     * callers run it off the main thread. `headingTrace` is the previous fix when one is close
     * enough to be the same road.
     */
    suspend fun speedLimit(
        lat: Double,
        lon: Double,
        bearing: Double? = null,
        headingTrace: List<LatLng> = emptyList(),
    ): SpeedLimit?

    /** HTTP status of the last fetch: 0 when the request never got a reply. */
    val lastStatus: Int
}

/**
 * The sources to try, in order. TomTom leads when `tomtom.apikey` is set; without it the free
 * Valhalla instance is the default. Goong joins last only when its key is set.
 */
internal fun speedLimitSources(
    goongKey: String,
    tomtomKey: String,
    log: AppLog,
): List<SpeedLimitSource> = listOfNotNull(
    tomtomKey.takeIf { it.isNotBlank() }?.let { TomTomSpeedLimit(it, log) },
    ValhallaSpeedLimit(log),
    goongKey.takeIf { it.isNotBlank() }?.let { GoongSpeedLimit(it, log) },
)

/** A point `meters` away from the fix along `bearing` (0 = north, clockwise). */
internal fun offsetMeters(lat: Double, lon: Double, bearing: Double, meters: Double): LatLng {
    val dLat = meters * cos(Math.toRadians(bearing)) / 111_320.0
    val dLon = meters * sin(Math.toRadians(bearing)) / (111_320.0 * cos(Math.toRadians(lat)))
    return LatLng(lat + dLat, lon + dLon)
}

/** Flat-earth distance in metres; fine at the few kilometres this decides on. */
internal fun metersBetween(a: LatLng, b: LatLng): Double {
    val dLat = (b.lat - a.lat) * 111_320.0
    val dLon = (b.lon - a.lon) * 111_320.0 * cos(Math.toRadians(a.lat))
    return hypot(dLat, dLon)
}

/**
 * The two shape points map_snap needs: the previous fix when it is close enough to be the same road,
 * else a point ~20 m behind this one along the bearing, so a single fix still snaps to a segment.
 * Pure, so the tests pin the geometry instead of the network.
 */
internal fun traceShape(
    lat: Double,
    lon: Double,
    bearing: Double?,
    headingTrace: List<LatLng>,
): List<LatLng> {
    if (headingTrace.size >= 2) return headingTrace.takeLast(2)
    headingTrace.lastOrNull()?.let { return listOf(it, LatLng(lat, lon)) }
    val back = (bearing ?: 0.0) + 180.0
    return listOf(offsetMeters(lat, lon, back, 20.0), LatLng(lat, lon))
}

/** The body Valhalla wants; only the speed limit attribute, so the answer stays small. */
internal fun valhallaBody(shape: List<LatLng>): String = JSONObject().apply {
    put("shape", JSONArray(shape.map { JSONObject().put("lat", it.lat).put("lon", it.lon) }))
    put("costing", "auto")
    put("shape_match", "map_snap")
    put(
        "filters",
        JSONObject()
            .put("attributes", JSONArray(listOf("edge.speed_limit")))
            .put("action", "include"),
    )
}.toString()

/** How many edges a Valhalla reply matched; 0 means the fix did not snap to a road. */
internal fun valhallaEdgeCount(json: String?): Int = runCatching {
    if (json == null) 0 else JSONObject(json).optJSONArray("edges")?.length() ?: 0
}.getOrDefault(0)

/**
 * The posted limit in a Valhalla reply, or null when it has none. The last edge is the one under the
 * fix, so it wins; a null `speed_limit` there falls back to the edge before it. Pure for the tests.
 */
internal fun parseValhallaSpeedLimit(json: String): SpeedLimit? = runCatching {
    val edges = JSONObject(json).optJSONArray("edges") ?: return@runCatching null
    for (i in edges.length() - 1 downTo 0) {
        val speed = edges.optJSONObject(i)?.optInt("speed_limit", 0) ?: 0
        if (speed > 0) return@runCatching SpeedLimit(speed, VALHALLA)
    }
    null
}.getOrNull()

/**
 * The posted limit in a TomTom Snap to Roads reply, or null. `route` is an array of road elements;
 * the last one carrying a limit wins, a `Maximum` beats a `Recommended`, and only a metric value is
 * accepted. Pure for the tests.
 */
internal fun parseTomTomSpeedLimit(json: String): SpeedLimit? = runCatching {
    val route = JSONObject(json).optJSONArray("route") ?: return@runCatching null
    var maximum: Int? = null
    var recommended: Int? = null
    for (i in 0 until route.length()) {
        val element = route.optJSONObject(i) ?: continue
        // Real replies nest the limits under `properties`; the flat shape is accepted too.
        val holder = element.optJSONObject("properties") ?: element
        val limit = holder.optJSONObject("speedLimits") ?: continue
        if (!limit.optString("unit").equals("kmph", ignoreCase = true)) continue
        val value = limit.optInt("value", 0).takeIf { it > 0 } ?: continue
        when (limit.optString("type")) {
            "Maximum" -> maximum = value
            "Recommended" -> recommended = value
        }
    }
    when {
        maximum != null -> SpeedLimit(maximum!!, TOMTOM)
        recommended != null -> SpeedLimit(recommended!!, TOMTOM_RECOMMENDED)
        else -> null
    }
}.getOrNull()

/**
 * The posted limit in a Goong reply, or null when the body has none. `max_speed` is the limit for
 * the direction asked; a missing, zero or unparsable reply means "no number", never a made-up one.
 * Pure for the tests.
 */
internal fun parseGoongSpeedLimit(json: String): SpeedLimit? = runCatching {
    val max = JSONObject(json).optInt("max_speed", 0).takeIf { it > 0 } ?: return@runCatching null
    SpeedLimit(max, GOONG)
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

/** One HTTP round trip's outcome. Never throws: a dead network is a status of 0 and a class name. */
internal class HttpReply(val status: Int, val body: String?, val failure: String?)

/**
 * One HTTPS call with the 5 s speed-limit timeout. A body makes it a POST; the key travels in the
 * caller's URL and is never logged.
 */
internal fun httpCall(url: String, body: String? = null): HttpReply {
    var status = 0
    var text: String? = null
    var failure: String? = null
    runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = SPEED_LIMIT_TIMEOUT_MS
            connection.readTimeout = SPEED_LIMIT_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            text = stream?.bufferedReader()?.use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }.onFailure {
        failure = it.javaClass.simpleName
        status = 0
    }
    return HttpReply(status, text, failure)
}

/**
 * Logs one attempt as `provider= status= latencyMs= maxspeed=` (plus the fix) and returns the parsed
 * limit, null unless the reply is a 2xx with a number. One line per attempt, never body or key.
 */
internal fun logAttempt(
    log: AppLog,
    provider: String,
    lat: Double,
    lon: Double,
    started: Long,
    reply: HttpReply,
    parse: (String) -> SpeedLimit?,
    note: String = "",
): SpeedLimit? {
    val ok = reply.failure == null && reply.status in 200..299
    val limit = if (ok) reply.body?.let(parse) else null
    val maxSpeed = limit?.maxSpeed?.toString() ?: listOf("null", note).filter { it.isNotEmpty() }.joinToString(" ")
    log.write(
        level = when {
            reply.failure != null -> "ERROR"
            ok -> "INFO"
            else -> "WARN"
        },
        provider = if (limit?.source == TOMTOM_RECOMMENDED) limit.source else provider,
        status = reply.failure ?: if (ok) "ok" else reply.status.toString(),
        latencyMs = SystemClock.elapsedRealtime() - started,
        lat = lat,
        lon = lon,
        result = "maxspeed=$maxSpeed",
    )
    return limit
}

/** TomTom Snap to Roads: it needs two points, so it only asks when a bearing or a prior fix exists. */
internal class TomTomSpeedLimit(
    private val apiKey: String,
    private val log: AppLog,
) : SpeedLimitSource {

    override val id: String = TOMTOM

    override var lastStatus: Int = 0
        private set

    override suspend fun speedLimit(
        lat: Double,
        lon: Double,
        bearing: Double?,
        headingTrace: List<LatLng>,
    ): SpeedLimit? {
        // One point is rejected (INVALID_REQUEST), and a synthetic point with no heading either is a
        // guess, so TomTom is skipped until the car has moved or the GPS reports a bearing.
        if (bearing == null && headingTrace.isEmpty()) return null
        val started = SystemClock.elapsedRealtime()
        val points = traceShape(lat, lon, bearing, headingTrace).joinToString(";") { "${it.lon},${it.lat}" }
        val fields = URLEncoder.encode(
            "{route{properties{id,address{roadName},speedLimits{value,unit,type}}}}",
            "UTF-8",
        )
        val url = "$TOMTOM_ENDPOINT?key=$apiKey&points=$points" +
            "&vehicleType=PassengerCar&measurementSystem=metric&fields=$fields"
        val reply = httpCall(url)
        lastStatus = reply.status
        return logAttempt(log, TOMTOM, lat, lon, started, reply, ::parseTomTomSpeedLimit)
    }
}

/**
 * Valhalla on the public OSM instance: free and keyless, so it is the default until a TomTom key
 * exists. It needs two shape points, hence [traceShape].
 *
 * ponytail: public Valhalla instance is fair-use, self-host or TomTom key if rate-limited.
 */
internal class ValhallaSpeedLimit(private val log: AppLog) : SpeedLimitSource {

    override val id: String = VALHALLA

    override var lastStatus: Int = 0
        private set

    override suspend fun speedLimit(
        lat: Double,
        lon: Double,
        bearing: Double?,
        headingTrace: List<LatLng>,
    ): SpeedLimit? {
        val started = SystemClock.elapsedRealtime()
        val reply = httpCall(VALHALLA_ENDPOINT, valhallaBody(traceShape(lat, lon, bearing, headingTrace)))
        lastStatus = reply.status
        return logAttempt(
            log, VALHALLA, lat, lon, started, reply, ::parseValhallaSpeedLimit,
            note = "edges=${valhallaEdgeCount(reply.body)}",
        )
    }
}

/** Goong, kept for when the owner's contract is in place. 401/403 until then; the toast says so once. */
internal class GoongSpeedLimit(
    private val apiKey: String,
    private val log: AppLog,
) : SpeedLimitSource {

    override val id: String = GOONG

    override var lastStatus: Int = 0
        private set

    override suspend fun speedLimit(
        lat: Double,
        lon: Double,
        bearing: Double?,
        headingTrace: List<LatLng>,
    ): SpeedLimit? {
        val started = SystemClock.elapsedRealtime()
        val reply = httpCall("$GOONG_ENDPOINT?lat=$lat&lon=$lon&api_key=$apiKey")
        lastStatus = reply.status
        return logAttempt(log, GOONG, lat, lon, started, reply, ::parseGoongSpeedLimit)
    }
}
