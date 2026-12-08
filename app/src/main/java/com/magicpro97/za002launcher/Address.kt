package com.magicpro97.za002launcher

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import java.net.HttpURLConnection
import java.net.URL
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
 * Try each provider in order; the first 2xx reply with a non-blank address wins. A provider that
 * throws or answers empty falls through to the next, so a dead VietMap key still shows a Nominatim
 * address and a null result only means "nothing replied in time". Pure for the fallback tests.
 */
internal fun resolveAddress(apiKey: String, fetch: (String) -> Pair<Int, String?>?): AddressHit? {
    for (provider in providerOrder(apiKey)) {
        val (code, body) = runCatching { fetch(provider) }.getOrNull() ?: continue
        if (code !in 200..299) continue
        val address = if (provider == VIETMAP) body?.let(::parseVietMapAddress) else body?.let(::parseAddress)
        if (!address.isNullOrBlank()) return AddressHit(provider, address)
    }
    return null
}

/**
 * The current street address from the unit's own location: VietMap reverse geocoding, Nominatim as
 * the fallback.
 *
 * Only a fix that changes the ~100 m cell triggers a request. At most one request a second
 * process-wide, queued behind a mutex; the whole refresh gets ~6 s. With no network and no cached
 * cell the address is null, which the pane prints as "—".
 *
 * ponytail: location comes from LocationManager, not FusedLocationProvider (no Play Services on the
 * unit); a fix is only as fresh as the 5 s / 100 m request allows.
 */
internal class AddressProvider(private val context: Context) {

    private val _address = MutableStateFlow<String?>(null)
    val address: StateFlow<String?> = _address.asStateFlow()

    private val cache = AddressCache(File(context.filesDir, "address-cache"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Mutex()
    private var lastRequestAt = 0L
    private var listener: LocationListener? = null
    private var lastCell: String? = null

    fun start() {
        if (listener != null) return
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        val provider = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .firstOrNull { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
            ?: return
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) = onFix(location)
        }
        listener = try {
            manager.requestLocationUpdates(provider, 5_000L, 100f, l, Looper.getMainLooper())
            l
        } catch (e: SecurityException) {
            Log.w(ADDRESS_LOG, "location updates refused on $provider")
            null
        }
        // A cached fix shows an address before the first live update arrives.
        runCatching { manager.getLastKnownLocation(provider) }.getOrNull()?.let(::onFix)
    }

    fun stop() {
        val l = listener ?: return
        context.getSystemService(LocationManager::class.java)?.removeUpdates(l)
        listener = null
    }

    private fun onFix(location: Location) {
        val cell = gridCell(location.latitude, location.longitude)
        if (cell == lastCell) return
        lastCell = cell
        // New cell: show a cached name from either provider or a dash, never the previous cell's.
        val cached = cache.get("$VIETMAP:$cell") ?: cache.get("$NOMINATIM:$cell")
        _address.value = cached
        if (cached != null) return
        val lat = location.latitude
        val lon = location.longitude
        scope.launch {
            val hit = reverseGeocode(lat, lon) ?: return@launch
            cache.put("${hit.provider}:$cell", hit.address)
            Log.i(ADDRESS_LOG, "address from ${hit.provider} at $cell: ${hit.address}")
            if (lastCell == cell) _address.value = hit.address
        }
    }

    /** One request a second process-wide across both providers; one refresh gets ~6 s in total. */
    private suspend fun reverseGeocode(lat: Double, lon: Double): AddressHit? = gate.withLock {
        val deadline = SystemClock.elapsedRealtime() + ADDRESS_BUDGET_MS
        resolveAddress(BuildConfig.VIETMAP_APIKEY) { provider -> request(provider, lat, lon, deadline) }
    }

    /** Non-2xx, timeout and failures all come back as code 0/null so the caller falls through. */
    private fun request(provider: String, lat: Double, lon: Double, deadline: Long): Pair<Int, String?> {
        val wait = 1_000L - (SystemClock.elapsedRealtime() - lastRequestAt)
        if (wait > 0) Thread.sleep(wait)
        lastRequestAt = SystemClock.elapsedRealtime()
        val timeout = minOf(ADDRESS_TIMEOUT_MS, deadline - SystemClock.elapsedRealtime())
        if (timeout <= 0) return 0 to null
        val url = when (provider) {
            VIETMAP -> URL("$VIETMAP_ENDPOINT?apikey=${BuildConfig.VIETMAP_APIKEY}&lat=$lat&lng=$lon")
            else -> URL("$NOMINATIM_ENDPOINT/reverse?format=jsonv2&lat=$lat&lon=$lon&zoom=18&accept-language=vi")
        }
        val connection = url.openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = timeout.toInt()
            connection.readTimeout = timeout.toInt()
            if (provider != VIETMAP) connection.setRequestProperty("User-Agent", NOMINATIM_USER_AGENT)
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            code to stream?.bufferedReader()?.use { it.readText() }
        } catch (e: IOException) {
            Log.w(ADDRESS_LOG, "$provider failed: ${e.javaClass.simpleName}: ${e.message}")
            0 to null
        } finally {
            connection.disconnect()
        }
    }
}
