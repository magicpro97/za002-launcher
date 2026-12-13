package com.magicpro97.za002launcher

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.location.LocationListenerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.math.floor

internal const val ADDRESS_LOG = "Za002Address"

/**
 * Nominatim's public server, the fallback. One constant so a self-hosted instance is a one-line
 * swap; no Google. The User-Agent names the app and a contact, as OSM's usage policy requires.
 */
internal const val NOMINATIM_ENDPOINT = "https://nominatim.openstreetmap.org"
internal const val NOMINATIM_USER_AGENT = "za002-launcher/0.1 (magicpro97@users.noreply.github.com)"

/** VietMap reverse geocoding. The key rides in BuildConfig.VIETMAP_APIKEY, never in source. */
internal const val VIETMAP_ENDPOINT = "https://maps.vietmap.vn/api/reverse/v3"

/** Provider ids. Also the cache-key prefix, so a VietMap hit is not reused as a Nominatim one. */
internal const val VIETMAP = "vietmap"
internal const val NOMINATIM = "nominatim"

/** One cache cell: 0.001° ≈ 107 m at Đà Nẵng's longitude and 111 m of latitude. */
internal const val ADDRESS_CELL_DEG = 0.001

/** One reverse-geocode request answers within 5 s, and never past the refresh budget below. */
internal const val ADDRESS_TIMEOUT_MS = 5_000L

/** One address refresh (VietMap then its Nominatim fallback) gets about 6 s in total. */
internal const val ADDRESS_BUDGET_MS = 6_000L

/** At most one toast per distinct failure message per minute, so driving does not flash them. */
internal const val ADDRESS_TOAST_INTERVAL_MS = 60_000L

/** The cache cell a fix falls in. Pure, so the grid is pinned by a test instead of by driving. */
internal fun gridCell(lat: Double, lon: Double): String =
    "${floor(lat / ADDRESS_CELL_DEG).toInt()}_${floor(lon / ADDRESS_CELL_DEG).toInt()}"

/**
 * One address per grid cell and provider, on disk: a cell is ~100 m, so driving around a city
 * mostly re-reads what was already fetched instead of calling the API again. A failed read means a
 * miss, not a crash.
 */
internal class AddressCache(private val dir: File) {

    fun get(key: String): String? = runCatching {
        File(dir, "$key.txt").takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null }
    }.getOrNull()

    fun put(key: String, address: String) {
        runCatching {
            dir.mkdirs()
            File(dir, "$key.txt").writeText(address)
        }.onFailure { Log.w(ADDRESS_LOG, "cache write failed: ${it.message}") }
    }
}

/**
 * Providers to try for one fix, in order: VietMap first, Nominatim always as the fallback. A blank
 * key (property missing at build time) skips VietMap, so a keyless build behaves exactly as before.
 * Pure, so the missing-key path is pinned by a test with no network and no BuildConfig.
 */
internal fun providerOrder(apiKey: String): List<String> =
    if (apiKey.isBlank()) listOf(NOMINATIM) else listOf(VIETMAP, NOMINATIM)

/** The display_name of a Nominatim reply, or null when the body has none. */
internal fun parseAddress(json: String): String? = runCatching {
    JSONObject(json).optString("display_name").trim().ifEmpty { null }
}.getOrNull()

/**
 * VietMap runs the ward/district/province into the street with no separator
 * ("17 Trần Nguyên Hãn Phường Lý Thái Tổ,Quận Hoàn Kiếm") and glues commas. Normalise the commas,
 * then start every boundary on its own ", " part. Pure, so one fixture pins the whole presentation.
 */
internal fun tidyVietMapDisplay(display: String, boundaries: List<String>): String {
    var s = display.replace(Regex("\\s*,\\s*"), ", ").trim()
    val names = boundaries.map(String::trim).filter(String::isNotEmpty).sortedByDescending(String::length)
    for (name in names) {
        val at = s.indexOf(name)
        if (at <= 0) continue
        val head = s.substring(0, at)
        if (head.trimEnd().endsWith(",")) continue
        s = head.trimEnd() + ", " + s.substring(at)
    }
    return s.trim()
}

/** The tidied `display` of a VietMap reply, or null when the array or its first entry is empty. */
internal fun parseVietMapAddress(json: String): String? = runCatching {
    val first = JSONArray(json).optJSONObject(0) ?: return@runCatching null
    val display = first.optString("display").trim().ifEmpty { return@runCatching null }
    val boundaries = first.optJSONArray("boundaries")
    val names = (0 until (boundaries?.length() ?: 0)).mapNotNull {
        boundaries?.optJSONObject(it)?.optString("full_name")?.trim()?.ifEmpty { null }
    }
    tidyVietMapDisplay(display, names)
}.getOrNull()

/** A resolved address and who answered it; the provider becomes the cache-key prefix. */
internal data class AddressHit(val provider: String, val address: String)

/**
 * One refresh: the hit if any provider answered, plus every provider that failed and why (0 = no
 * reply / timeout, an HTTP code = that reply, 2xx = answered with nothing usable).
 */
internal data class AddressOutcome(val hit: AddressHit?, val failures: Map<String, Int>)

/**
 * Try each provider in order; the first 2xx reply with a non-blank address wins. A provider that
 * throws or answers empty falls through to the next, so a dead VietMap key still shows a Nominatim
 * address and a null hit only means "nothing replied in time". Pure for the fallback tests.
 */
internal fun resolveAddress(apiKey: String, fetch: (String) -> Pair<Int, String?>?): AddressOutcome {
    val failures = LinkedHashMap<String, Int>()
    for (provider in providerOrder(apiKey)) {
        val reply = runCatching { fetch(provider) }.getOrNull()
        if (reply == null) {
            failures[provider] = 0
            continue
        }
        val (code, body) = reply
        val address = if (code in 200..299) {
            if (provider == VIETMAP) body?.let(::parseVietMapAddress) else body?.let(::parseAddress)
        } else {
            null
        }
        if (!address.isNullOrBlank()) return AddressOutcome(AddressHit(provider, address), failures)
        failures[provider] = code
    }
    return AddressOutcome(null, failures)
}

/** VietMap / Nominatim, the way a toast says them. */
private fun sourceLabel(provider: String) = if (provider == VIETMAP) "VietMap" else "Nominatim"

/**
 * The toast line for a refresh that had a failure, or null when nothing failed. One source down
 * still shows the other's address, so it names the culprit and says what answered instead; both
 * down gets the plain network/key hint. No raw error body, only the HTTP status.
 * Pure, so the wording and the "no toast on success" rule are pinned by a test.
 */
internal fun addressErrorText(outcome: AddressOutcome): String? {
    val (provider, code) = outcome.failures.entries.firstOrNull() ?: return null
    val hit = outcome.hit ?: return "Không lấy được địa chỉ (kiểm tra mạng hoặc API key)"
    // 0 = no reply, 2xx = answered empty; neither has a status worth printing.
    val status = if (code in 200..299 || code == 0) "" else " ($code)"
    return "${sourceLabel(provider)} lỗi$status — dùng ${sourceLabel(hit.provider)}"
}

/**
 * At most one toast per distinct message per `intervalMs`: each message keeps its own window, so two
 * different failures cannot alternate and flash either. Pure.
 */
internal class AddressToastGate(private val intervalMs: Long = ADDRESS_TOAST_INTERVAL_MS) {
    private val lastAt = HashMap<String, Long>()

    fun shouldShow(text: String, now: Long): Boolean {
        val shownAt = lastAt[text]
        if (shownAt != null && now - shownAt < intervalMs) return false
        lastAt[text] = now
        return true
    }
}

/**
 * The current street address from the unit's own location: VietMap reverse geocoding, Nominatim as
 * the fallback, and Goong for the posted limit.
 *
 * Only a fix that changes the ~100 m cell triggers a request. At most one request a second
 * process-wide, queued behind a mutex; the whole refresh gets ~6 s. With no network and no cached
 * cell the address is null, which hides the pane's address line. API failures raise one toast each, through
 * [onToast] so the owning activity shows it with its own context.
 *
 * ponytail: location comes from LocationManager, not FusedLocationProvider (no Play Services on the
 * unit); a fix is only as fresh as the 5 s / 100 m request allows.
 */
internal class AddressProvider(
    private val context: Context,
    /** Shows one error line on the UI thread; the activity passes its own `Toast` helper. */
    private val onToast: (String) -> Unit = {},
) {

    private val _address = MutableStateFlow<String?>(null)
    val address: StateFlow<String?> = _address.asStateFlow()

    private val appContext = context.applicationContext
    private val cache = AddressCache(File(appContext.filesDir, "address-cache"))
    private val appLog = AppLog.shared(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Mutex()
    private val toastGate = AddressToastGate()
    private val goongToastGate = AddressToastGate()
    private val speedToastGate = AddressToastGate()
    private val main = Handler(Looper.getMainLooper())
    private var lastRequestAt = 0L
    private var listener: LocationListener? = null
    @Volatile private var lastCell: String? = null
    private var previousFix: LatLng? = null

    private val _speedLimit = MutableStateFlow<Int?>(null)

    /** The posted limit, null while no source has a number — the pane draws no limit at all. */
    val speedLimit: StateFlow<Int?> = _speedLimit.asStateFlow()

    fun start() {
        if (listener != null) return
        val manager = appContext.getSystemService(LocationManager::class.java) ?: return
        val provider = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .firstOrNull { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
            ?: return
        // LocationListenerCompat implements API-29 abstract callbacks (onStatusChanged/ProviderEnabled/Disabled).
        val l = LocationListenerCompat { location -> onFix(location) }
        listener = try {
            manager.requestLocationUpdates(provider, 5_000L, 100f, l, Looper.getMainLooper())
            l
        } catch (e: SecurityException) {
            Log.w(ADDRESS_LOG, "location updates refused on $provider")
            null
        } catch (e: IllegalArgumentException) {
            Log.w(ADDRESS_LOG, "location provider unavailable: $provider")
            null
        }
        // A cached fix shows an address before the first live update arrives.
        try {
            manager.getLastKnownLocation(provider)?.let(::onFix)
        } catch (e: SecurityException) {
            Log.w(ADDRESS_LOG, "lastKnownLocation refused on $provider")
        } catch (e: IllegalArgumentException) {
            Log.w(ADDRESS_LOG, "lastKnownLocation provider unavailable: $provider")
        }
    }

    fun stop() {
        val l = listener ?: return
        appContext.getSystemService(LocationManager::class.java)?.removeUpdates(l)
        listener = null
    }

    /** Release coroutines and pending UI callbacks when the owning activity is destroyed. */
    fun close() {
        stop()
        scope.cancel()
        main.removeCallbacksAndMessages(null)
    }

    private fun onFix(location: Location) {
        val cell = gridCell(location.latitude, location.longitude)
        if (cell == lastCell) return
        lastCell = cell
        val lat = location.latitude
        val lon = location.longitude
        // A cached name from either provider shows at once; without one the last shown address stays
        // until the new cell answers, so a failed refresh never blanks the line.
        cache.get("$VIETMAP:$cell")?.let { _address.value = it }
            ?: cache.get("$NOMINATIM:$cell")?.let { _address.value = it }
        scope.launch {
            val outcome = reverseGeocode(lat, lon)
            outcome.hit?.let { hit ->
                cache.put("${hit.provider}:$cell", hit.address)
                Log.i(ADDRESS_LOG, "address from ${hit.provider} at $cell: ${hit.address}")
                if (lastCell == cell) _address.value = hit.address
            }
            addressErrorText(outcome)?.let { notifyOnce(toastGate, it) }
            val fix = LatLng(lat, lon)
            // The previous fix is a shape point only while it is close enough to be the same road.
            val trace = previousFix?.takeIf { metersBetween(it, fix) in 5.0..300.0 }?.let { listOf(it) }
                ?: emptyList()
            previousFix = fix
            fetchSpeedLimit(
                lat, lon, cell,
                location.bearing.toDouble().takeIf { location.hasBearing() }, trace,
            )
        }
    }

    /** One request a second process-wide across both providers; one refresh gets ~6 s in total. */
    private suspend fun reverseGeocode(lat: Double, lon: Double): AddressOutcome = gate.withLock {
        val deadline = SystemClock.elapsedRealtime() + ADDRESS_BUDGET_MS
        resolveAddress(BuildConfig.VIETMAP_APIKEY) { provider -> request(provider, lat, lon, deadline) }
    }

    private val speedSources by lazy {
        speedLimitSources(BuildConfig.GOONG_APIKEY, BuildConfig.TOMTOM_APIKEY, appLog)
    }

    /**
     * The posted limit for the same fix, from the first source that answers: TomTom when its key is
     * set, else free Valhalla, then Goong. One failure toast at most, and only when every source
     * failed outright — a source that answered "no limit here" is not an error. Goong's 401/403 keeps
     * its own line, so turning that service on later needs no new build.
     */
    private suspend fun fetchSpeedLimit(
        lat: Double,
        lon: Double,
        cell: String,
        bearing: Double?,
        trace: List<LatLng>,
    ) {
        var answered = false
        var limit: SpeedLimit? = null
        var goongToast: String? = null
        for (source in speedSources) {
            val found = source.speedLimit(lat, lon, bearing, trace)
            if (source.lastStatus in 200..299) answered = true
            if (source.id == GOONG) {
                goongErrorText(source.lastStatus)?.let { goongToast = it }
            }
            if (found != null) {
                limit = found
                break
            }
        }
        if (lastCell == cell) _speedLimit.value = limit?.maxSpeed
        limit?.let { Log.i(ADDRESS_LOG, "speed limit ${it.maxSpeed} from ${it.source}") }
        goongToast?.let { notifyOnce(goongToastGate, it) }
        if (limit == null && !answered && speedSources.isNotEmpty() && goongToast == null) {
            notifyOnce(speedToastGate, "Chưa lấy được giới hạn tốc độ")
        }
    }

    /** One toast per distinct message per minute, on the UI thread; never on the caller's. */
    private fun notifyOnce(gate: AddressToastGate, text: String) {
        if (!gate.shouldShow(text, SystemClock.elapsedRealtime())) return
        Log.i(ADDRESS_LOG, "toast: $text")
        main.post { onToast(text) }
    }

    /** Non-2xx, timeout and failures all come back as code 0/null so the caller falls through. */
    private fun request(provider: String, lat: Double, lon: Double, deadline: Long): Pair<Int, String?> {
        val wait = 1_000L - (SystemClock.elapsedRealtime() - lastRequestAt)
        if (wait > 0) Thread.sleep(wait)
        lastRequestAt = SystemClock.elapsedRealtime()
        val timeout = minOf(ADDRESS_TIMEOUT_MS, deadline - SystemClock.elapsedRealtime())
        if (timeout <= 0) return 0 to null
        val url = when (provider) {
            VIETMAP -> "$VIETMAP_ENDPOINT?apikey=${BuildConfig.VIETMAP_APIKEY}&lat=$lat&lng=$lon"
            else -> "$NOMINATIM_ENDPOINT/reverse?format=jsonv2&lat=$lat&lon=$lon&zoom=18&accept-language=vi"
        }
        val started = SystemClock.elapsedRealtime()
        val reply = Http.callBlocking(
            url,
            headers = if (provider != VIETMAP) mapOf("User-Agent" to NOMINATIM_USER_AGENT) else emptyMap(),
            timeoutMs = timeout,
        )
        if (reply.failure != null) {
            Log.w(ADDRESS_LOG, "$provider failed: ${reply.failure}")
            appLog.write(
                level = "ERROR",
                provider = provider,
                status = reply.failure.substringBefore(':'),
                latencyMs = SystemClock.elapsedRealtime() - started,
                lat = lat,
                lon = lon,
                result = "network error",
            )
            return 0 to null
        }
        val code = reply.status
        val body = reply.body
        appLog.write(
            level = if (code in 200..299) "INFO" else "WARN",
            provider = provider,
            status = code.toString(),
            latencyMs = SystemClock.elapsedRealtime() - started,
            lat = lat,
            lon = lon,
            result = when {
                code !in 200..299 -> "$code failed"
                body.isNullOrBlank() -> "empty body"
                else -> "address ok"
            },
        )
        return code to body
    }
}
