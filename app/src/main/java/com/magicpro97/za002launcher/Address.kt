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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.floor

internal const val ADDRESS_LOG = "Za002Address"

/**
 * Nominatim's public server. One constant so a self-hosted instance is a one-line swap; no Google.
 * The User-Agent names the app and a contact, as OSM's usage policy requires.
 */
internal const val NOMINATIM_ENDPOINT = "https://nominatim.openstreetmap.org"
internal const val NOMINATIM_USER_AGENT = "za002-launcher/0.1 (magicpro97@users.noreply.github.com)"

/** One cache cell: 0.001° ≈ 107 m at Đà Nẵng's longitude and 111 m of latitude. */
internal const val ADDRESS_CELL_DEG = 0.001

/** The cache cell a fix falls in. Pure, so the grid is pinned by a test instead of by driving. */
internal fun gridCell(lat: Double, lon: Double): String =
    "${floor(lat / ADDRESS_CELL_DEG).toInt()}_${floor(lon / ADDRESS_CELL_DEG).toInt()}"

/**
 * One address per grid cell, on disk: a cell is ~100 m, so driving around a city mostly re-reads
 * what was already fetched instead of calling OSM again. A failed read means a miss, not a crash.
 */
internal class AddressCache(private val dir: File) {

    fun get(cell: String): String? = runCatching {
        File(dir, "$cell.txt").takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null }
    }.getOrNull()

    fun put(cell: String, address: String) {
        runCatching {
            dir.mkdirs()
            File(dir, "$cell.txt").writeText(address)
        }.onFailure { Log.w(ADDRESS_LOG, "cache write failed: ${it.message}") }
    }
}

/** The display_name of a Nominatim reply, or null when the body has none. */
internal fun parseAddress(json: String): String? = runCatching {
    JSONObject(json).optString("display_name").trim().ifEmpty { null }
}.getOrNull()

/**
 * The current street address from the unit's own location, reverse-geocoded by Nominatim.
 *
 * Only a fix that changes the ~100 m cell triggers a request. At most one request a second
 * process-wide, queued behind a mutex; 429/503 back off 5 s then 15 s and then give up for that
 * cell. With no network and no cached cell the address is null, which the pane prints as "—".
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
        // New cell: show its cached name or a dash, never the previous cell's address.
        val cached = cache.get(cell)
        _address.value = cached
        if (cached != null) return
        val lat = location.latitude
        val lon = location.longitude
        scope.launch {
            val name = reverseGeocode(lat, lon) ?: return@launch
            cache.put(cell, name)
            if (lastCell == cell) _address.value = name
        }
    }

    /** One request a second process-wide; 429/503 back off 5 s then 15 s, then give up. */
    private suspend fun reverseGeocode(lat: Double, lon: Double): String? = gate.withLock {
        var attempt = 0
        while (attempt < 3) {
            val wait = 1_000L - (SystemClock.elapsedRealtime() - lastRequestAt)
            if (wait > 0) delay(wait)
            lastRequestAt = SystemClock.elapsedRealtime()
            val (code, body) = request(lat, lon)
            when {
                code in 200..299 -> return@withLock body?.let(::parseAddress)
                code == 429 || code == 503 -> delay(if (attempt == 0) 5_000L else 15_000L)
                else -> return@withLock null
            }
            attempt++
        }
        null
    }

    private fun request(lat: Double, lon: Double): Pair<Int, String?> {
        val url = URL("$NOMINATIM_ENDPOINT/reverse?format=jsonv2&lat=$lat&lon=$lon&zoom=18&accept-language=vi")
        val connection = url.openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.setRequestProperty("User-Agent", NOMINATIM_USER_AGENT)
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            code to stream?.bufferedReader()?.use { it.readText() }
        } catch (e: IOException) {
            Log.w(ADDRESS_LOG, "nominatim failed: ${e.javaClass.simpleName}: ${e.message}")
            0 to null
        } finally {
            connection.disconnect()
        }
    }
}
