package com.magicpro97.za002launcher

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import com.magicpro97.za002launcher.work.StorageQuota
import com.magicpro97.za002launcher.work.pruneFiles

import android.content.Context
import android.location.Geocoder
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
import kotlinx.coroutines.Job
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
import java.util.Locale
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

/** Provider ids. Also the cache-key prefix, so a Geocoder/VietMap hit is not reused as a Nominatim one. */
internal const val ANDROID_GEOCODER = "geocoder"
internal const val VIETMAP = "vietmap"
internal const val NOMINATIM = "nominatim"

/** Cache namespace version so finer 55 m cells never read legacy 111 m poisoned disk entries. */
private const val ADDRESS_CACHE_VERSION = "v2"

/** One cache cell: 0.0005° ≈ 53 m at Đà Nẵng's longitude and 55 m of latitude (separates parallel urban roads). */
internal const val ADDRESS_CELL_DEG = 0.0005

/** Distance (m) beyond which a cached address is evicted if the new cell has not resolved yet. */
internal const val ADDRESS_STALE_EVICT_M = 250.0

/** Location quality & provider arbitration thresholds (pure, JVM-testable). */
internal const val LOCATION_MAX_AGE_MS = 60_000L
internal const val LOCATION_MAX_ACCURACY_M = 120f
internal const val LOCATION_MAX_NETWORK_ACCURACY_M = 80f
internal const val LOCATION_GPS_PREFERENCE_WINDOW_MS = 20_000L
private const val GPS_UPDATE_MIN_TIME_MS = 2_000L
private const val GPS_UPDATE_MIN_DIST_M = 25f
private const val NET_UPDATE_MIN_TIME_MS = 5_000L
private const val NET_UPDATE_MIN_DIST_M = 40f

/** Minimal location fix value type so provider/accuracy/age filtering is unit-testable on JVM. */
internal data class LocationFix(
    val provider: String,
    val lat: Double,
    val lon: Double,
    val accuracyM: Float,
    val timeMs: Long,
)

/**
 * Pure location quality gate ensuring live `gps` fixes always win over coarse Wi-Fi/Cell
 * `network` fixes, and stale or low-accuracy fixes never overwrite the displayed street address.
 */
internal class LocationQualityFilter(
    private val maxAgeMs: Long = LOCATION_MAX_AGE_MS,
    private val maxAccuracyM: Float = LOCATION_MAX_ACCURACY_M,
    private val maxNetworkAccuracyM: Float = LOCATION_MAX_NETWORK_ACCURACY_M,
    private val gpsPreferenceWindowMs: Long = LOCATION_GPS_PREFERENCE_WINDOW_MS,
) {
    private var lastGpsAcceptedAtMs: Long = Long.MIN_VALUE

    fun accept(fix: LocationFix, nowWallMs: Long): Boolean {
        if (!fix.lat.isFinite() || !fix.lon.isFinite()) return false
        if (fix.lat == 0.0 && fix.lon == 0.0) return false
        if (fix.timeMs > 0L && nowWallMs - fix.timeMs > maxAgeMs) return false
        val isGps = fix.provider == LocationManager.GPS_PROVIDER || fix.provider.equals("gps", ignoreCase = true)
        if (fix.accuracyM > 0f && fix.accuracyM > maxAccuracyM) return false
        if (isGps) {
            lastGpsAcceptedAtMs = nowWallMs
            return true
        }
        // While a fresh GPS fix has been seen recently, NEVER let Wi-Fi/Cell override it.
        if (lastGpsAcceptedAtMs != Long.MIN_VALUE && nowWallMs - lastGpsAcceptedAtMs <= gpsPreferenceWindowMs) {
            return false
        }
        // Without GPS, only accept network fixes with tight accuracy (reject cell-tower guesses).
        if (fix.accuracyM <= 0f || fix.accuracyM > maxNetworkAccuracyM) return false
        return true
    }

    fun reset() {
        lastGpsAcceptedAtMs = Long.MIN_VALUE
    }
}

/** Picks the freshest, most accurate valid last-known fix, strictly preferring GPS over Network. */
internal fun pickBestLastKnownFix(
    candidates: List<LocationFix>,
    nowWallMs: Long,
    maxAgeMs: Long = LOCATION_MAX_AGE_MS,
): LocationFix? {
    val valid = candidates.filter { fix ->
        if (!fix.lat.isFinite() || !fix.lon.isFinite()) return@filter false
        if (fix.lat == 0.0 && fix.lon == 0.0) return@filter false
        if (fix.timeMs > 0L && nowWallMs - fix.timeMs > maxAgeMs) return@filter false
        val isGps = fix.provider == LocationManager.GPS_PROVIDER || fix.provider.equals("gps", ignoreCase = true)
        if (isGps) {
            fix.accuracyM <= 0f || fix.accuracyM <= LOCATION_MAX_ACCURACY_M
        } else {
            fix.accuracyM > 0f && fix.accuracyM <= LOCATION_MAX_NETWORK_ACCURACY_M
        }
    }
    if (valid.isEmpty()) return null
    val gpsFixes = valid.filter {
        it.provider == LocationManager.GPS_PROVIDER || it.provider.equals("gps", ignoreCase = true)
    }
    val pool = gpsFixes.ifEmpty { valid }
    return pool.minWithOrNull(
        compareBy<LocationFix> { if (it.accuracyM > 0f) it.accuracyM else Float.MAX_VALUE }
            .thenByDescending { it.timeMs },
    )
}

/** True when the vehicle moved further than [thresholdM] from the displayed address's coordinate. */
internal fun shouldEvictStaleAddress(
    displayedFix: LatLng?,
    currentFix: LatLng,
    thresholdM: Double = ADDRESS_STALE_EVICT_M,
): Boolean = displayedFix != null && metersBetween(displayedFix, currentFix) > thresholdM

/** One reverse-geocode request answers within 5 s, and never past the refresh budget below. */
internal const val ADDRESS_TIMEOUT_MS = 5_000L

/** One address refresh (VietMap then its Nominatim fallback) gets about 6 s in total. */
internal const val ADDRESS_BUDGET_MS = 6_000L

/** At most one toast per distinct failure message per minute, so driving does not flash them. */
internal const val ADDRESS_TOAST_INTERVAL_MS = 60_000L

/** The cache cell a fix falls in. Pure, so the grid is pinned by a test instead of by driving. */
internal fun gridCell(lat: Double, lon: Double): String =
    "${floor(lat / ADDRESS_CELL_DEG).toInt()}_${floor(lon / ADDRESS_CELL_DEG).toInt()}"

/** Maximum on-disk reverse-geocoding cache files kept in `filesDir/address-cache`. */
internal const val ADDRESS_CACHE_MAX_FILES = 1_000

/**
 * One address per grid cell and provider, on disk: a cell is ~100 m, so driving around a city
 * mostly re-reads what was already fetched instead of calling the API again. A failed read means a
 * miss, not a crash.
 */
internal class AddressCache(private val dir: File) {
    private data class Cached(val address: String, val writtenAt: Long)
    private val memory = object : LinkedHashMap<String, Cached>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>?): Boolean = size > 64
    }
    private val ttlMs = 24L * 60 * 60 * 1000

    @Synchronized
    fun clearMemory() {
        memory.clear()
    }

    @Synchronized
    fun getMemory(key: String): String? = memory[key]
        ?.takeIf { System.currentTimeMillis() - it.writtenAt in 0 until ttlMs }?.address

    fun get(key: String): String? {
        getMemory(key)?.let { return it }
        val hit = runCatching {
            synchronized(StorageQuota.ADDRESS) {
                val file = File(dir, "$key.txt")
                val writtenAt = file.lastModified()
                if (System.currentTimeMillis() - writtenAt !in 0 until ttlMs) return@synchronized null
                file.readText().trim().takeIf(String::isNotEmpty)?.let { Cached(it, writtenAt) }
            }
        }.getOrNull() ?: return null
        synchronized(this) { memory[key] = hit }
        return hit.address
    }

    fun put(key: String, address: String) {
        runCatching {
            synchronized(StorageQuota.ADDRESS) {
                // Serialize writers, but release the main-thread lookup lock before disk I/O.
                synchronized(this) { memory[key] = Cached(address, System.currentTimeMillis()) }
                dir.mkdirs()
                val file = File(dir, "$key.txt")
                val bytes = address.toByteArray()
                if (file.exists() && file.readText() == address &&
                    System.currentTimeMillis() - file.lastModified() in 0 until ttlMs) return
                if (!StorageQuota.ADDRESS.pruneFiles(dir, reserve = bytes.size.toLong(),
                        protected = file, maxEntries = ADDRESS_CACHE_MAX_FILES - 1).allowed
                ) return
                val temp = File.createTempFile("address-", ".tmp", dir)
                try {
                    temp.writeBytes(bytes)
                    try {
                        Files.move(temp.toPath(), file.toPath(),
                            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    temp.delete()
                }
            }
        }.onFailure { Log.w(ADDRESS_LOG, "cache write failed: ${it.javaClass.simpleName}") }
    }
}

/**
 * Providers to try for one fix, in order:
 * - When [useAndroidGeocoder] is true (ZA002 with GMS / Google Maps), Android `Geocoder` runs first
 *   so street names (`thoroughfare`) match Google Maps directly, then VietMap (if keyed), then Nominatim.
 * - Default overload keeps `[VIETMAP, NOMINATIM]` / `[NOMINATIM]` for pure HTTP fallback tests.
 */
internal fun providerOrder(apiKey: String, useAndroidGeocoder: Boolean = false): List<String> = buildList(3) {
    if (useAndroidGeocoder) add(ANDROID_GEOCODER)
    if (apiKey.isNotBlank()) add(VIETMAP)
    add(NOMINATIM)
}

private val PLUS_CODE_REGEX = Regex("^[23456789CFGHJMPQRVWX]{4,8}\\+[23456789CFGHJMPQRVWX]{2,3}$", RegexOption.IGNORE_CASE)

/** Formats an Android `Geocoder` result prioritizing the actual road/thoroughfare name. */
internal fun formatAndroidAddress(
    thoroughfare: String?,
    subLocality: String?,
    subAdminArea: String?,
    adminArea: String?,
    addressLine: String?,
): String? {
    val road = thoroughfare?.trim()?.takeIf { it.isNotEmpty() && !PLUS_CODE_REGEX.matches(it) }
    if (road != null) {
        val parts = LinkedHashSet<String>()
        parts += road
        subLocality?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += it }
        subAdminArea?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += it }
        adminArea?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += it }
        return parts.joinToString(", ")
    }
    val rawLine = addressLine?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val cleanedParts = rawLine.split(',').map { it.trim() }.filter { part ->
        part.isNotEmpty() &&
            !PLUS_CODE_REGEX.matches(part) &&
            !part.equals("Việt Nam", ignoreCase = true) &&
            !part.equals("Vietnam", ignoreCase = true)
    }
    return cleanedParts.joinToString(", ").ifEmpty { rawLine }
}

/**
 * Formats a Nominatim reverse reply: prefers the structured `address.road` (actual street under
 * the GPS fix) + ward/district/city when `addressdetails=1` is present, falling back to `display_name`.
 */
internal fun parseAddress(json: String): String? = runCatching {
    val obj = JSONObject(json)
    val addr = obj.optJSONObject("address")
    val road = addr?.optString("road")?.trim()?.ifEmpty { null }
        ?: addr?.optString("pedestrian")?.trim()?.ifEmpty { null }
        ?: addr?.optString("highway")?.trim()?.ifEmpty { null }
    if (road != null && addr != null) {
        val parts = LinkedHashSet<String>()
        parts += road
        val ward = addr.optString("suburb").trim().ifEmpty {
            addr.optString("quarter").trim().ifEmpty {
                addr.optString("neighbourhood").trim().ifEmpty { addr.optString("village").trim() }
            }
        }
        val district = addr.optString("city_district").trim().ifEmpty {
            addr.optString("county").trim().ifEmpty { addr.optString("town").trim() }
        }
        val city = addr.optString("city").trim().ifEmpty { addr.optString("state").trim() }
        if (ward.isNotEmpty()) parts += ward
        if (district.isNotEmpty()) parts += district
        if (city.isNotEmpty()) parts += city
        return@runCatching parts.joinToString(", ")
    }
    obj.optString("display_name").trim().ifEmpty { null }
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
internal inline fun resolveAddress(
    apiKey: String,
    useAndroidGeocoder: Boolean = false,
    fetch: (String) -> Pair<Int, String?>?,
): AddressOutcome {
    val failures = LinkedHashMap<String, Int>()
    for (provider in providerOrder(apiKey, useAndroidGeocoder)) {
        val reply = try {
            fetch(provider)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (reply == null) {
            failures[provider] = 0
            continue
        }
        val (code, body) = reply
        val address = if (code in 200..299) {
            when (provider) {
                ANDROID_GEOCODER -> body?.trim()?.ifEmpty { null }
                VIETMAP -> body?.let(::parseVietMapAddress)
                else -> body?.let(::parseAddress)
            }
        } else {
            null
        }
        if (!address.isNullOrBlank()) return AddressOutcome(AddressHit(provider, address), failures)
        failures[provider] = code
    }
    return AddressOutcome(null, failures)
}

/** Geocoder / VietMap / Nominatim, the way a toast says them. */
private fun sourceLabel(provider: String) = when (provider) {
    ANDROID_GEOCODER -> "Geocoder"
    VIETMAP -> "VietMap"
    else -> "Nominatim"
}

/**
 * The toast line for a refresh that had a failure, or null when nothing failed. One source down
 * still shows the other's address, so it names the culprit and says what answered instead; both
 * down gets the plain network/key hint. No raw error body, only the HTTP status.
 * Pure, so the wording and the "no toast on success" rule are pinned by a test.
 */
internal fun addressErrorText(outcome: AddressOutcome): String? {
    val (provider, code) = outcome.failures.entries
        .firstOrNull { it.key != ANDROID_GEOCODER }
        ?: outcome.failures.entries.firstOrNull()
        ?: return null
    // Silent fallback from Android Geocoder to VietMap/Nominatim is normal on units without GMS.
    if (provider == ANDROID_GEOCODER && outcome.hit != null) return null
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
        if (lastAt.size >= 32) {
            lastAt.entries.removeAll { (_, at) -> now - at >= intervalMs }
            if (lastAt.size >= 32) lastAt.clear()
        }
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
class AddressProvider(
    context: Context,
    /** Shows one error line on the UI thread; the activity passes its own `Toast` helper. */
    private val onToast: (String) -> Unit = {},
) {

    private val _address = MutableStateFlow<String?>(null)
    val address: StateFlow<String?> = _address.asStateFlow()

    private val appContext = context.applicationContext
    private val cache = AddressCache(File(appContext.filesDir, "address-cache"))
    private val trimCallback: () -> Unit = { cache.clearMemory() }
    private val appLog = AppLog.shared(appContext)

    init {
        Za002App.registerTrimCallback(trimCallback)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Mutex()
    private val toastGate = AddressToastGate()
    private val goongToastGate = AddressToastGate()
    private val speedToastGate = AddressToastGate()
    private val main = Handler(Looper.getMainLooper())
    private val locationFilter = LocationQualityFilter()
    private val geocoderAvailable: Boolean by lazy { runCatching { Geocoder.isPresent() }.getOrDefault(false) }
    private var lastRequestAt = 0L
    private var gpsListener: LocationListener? = null
    private var netListener: LocationListener? = null
    private var lookupJob: Job? = null
    private var speedLimitJob: Job? = null
    @Volatile private var lastCell: String? = null
    @Volatile private var displayedFix: LatLng? = null
    @Volatile private var latestFix: LatLng? = null
    @Volatile private var speedLimitFix: LatLng? = null
    private val addressRequests = LocationRequestGate(20_000, 50.0)
    private val speedRequests = LocationRequestGate(10_000, 45.0)
    private val speedCache = SpeedLimitCache()
    private val gpsMotion = GpsMotionFilter()
    @Volatile private var speedLimitAt = 0L
    @Volatile private var latestSpeedCell: String? = null
    @Volatile private var lastMotionAt = Long.MIN_VALUE
    internal fun recentlyMoving(now: Long) = lastMotionAt != Long.MIN_VALUE && now - lastMotionAt in 0..15_000
    private var previousFix: LatLng? = null

    private val _speedLimit = MutableStateFlow<Int?>(null)

    /** The posted limit, null while no source has a number — the pane draws no limit at all. */
    val speedLimit: StateFlow<Int?> = _speedLimit.asStateFlow()

    fun start() {
        if (gpsListener != null || netListener != null) return
        val manager = appContext.getSystemService(LocationManager::class.java) ?: return
        val hasGps = runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val hasNet = runCatching { manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)

        if (hasGps) {
            val l = LocationListenerCompat { location -> onFix(location) }
            gpsListener = try {
                manager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    GPS_UPDATE_MIN_TIME_MS,
                    GPS_UPDATE_MIN_DIST_M,
                    l,
                    Looper.getMainLooper(),
                )
                l
            } catch (e: SecurityException) {
                Log.w(ADDRESS_LOG, "location updates refused on gps")
                null
            } catch (e: IllegalArgumentException) {
                Log.w(ADDRESS_LOG, "location provider unavailable: gps")
                null
            }
        }
        if (hasNet) {
            val l = LocationListenerCompat { location -> onFix(location) }
            netListener = try {
                manager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    NET_UPDATE_MIN_TIME_MS,
                    NET_UPDATE_MIN_DIST_M,
                    l,
                    Looper.getMainLooper(),
                )
                l
            } catch (e: SecurityException) {
                Log.w(ADDRESS_LOG, "location updates refused on network")
                null
            } catch (e: IllegalArgumentException) {
                Log.w(ADDRESS_LOG, "location provider unavailable: network")
                null
            }
        }

        // Seed only from a fresh, accurate last-known fix (strictly preferring GPS over Network).
        val lastKnownCandidates = buildList {
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                val loc = try {
                    manager.getLastKnownLocation(p)
                } catch (_: SecurityException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
                if (loc != null) {
                    add(
                        LocationFix(
                            provider = loc.provider ?: p,
                            lat = loc.latitude,
                            lon = loc.longitude,
                            accuracyM = if (loc.hasAccuracy()) loc.accuracy else 0f,
                            timeMs = loc.time,
                        ),
                    )
                }
            }
        }
        val best = pickBestLastKnownFix(lastKnownCandidates, System.currentTimeMillis())
        if (best != null) {
            val seeded = Location(best.provider).apply {
                latitude = best.lat
                longitude = best.lon
                accuracy = best.accuracyM
                time = best.timeMs
            }
            onFix(seeded)
        }
    }

    fun stop() {
        val manager = appContext.getSystemService(LocationManager::class.java)
        gpsListener?.let { manager?.removeUpdates(it) }
        netListener?.let { manager?.removeUpdates(it) }
        gpsListener = null
        netListener = null
    }

    /** Release coroutines, trim callback, and pending UI callbacks when the owning ViewModel clears. */
    fun close() {
        stop()
        lookupJob?.cancel()
        lookupJob = null
        speedLimitJob?.cancel()
        speedLimitJob = null
        Za002App.unregisterTrimCallback(trimCallback)
        cache.clearMemory()
        scope.cancel()
        main.removeCallbacksAndMessages(null)
    }

    private fun cacheKey(provider: String, cell: String): String = "$ADDRESS_CACHE_VERSION:$provider:$cell"

    private fun onFix(location: Location) {
        val fix = LocationFix(
            provider = location.provider.orEmpty(),
            lat = location.latitude,
            lon = location.longitude,
            accuracyM = if (location.hasAccuracy()) location.accuracy else 0f,
            timeMs = location.time,
        )
        if (!locationFilter.accept(fix, System.currentTimeMillis())) return

        val lat = location.latitude
        val lon = location.longitude
        val currentLatLng = LatLng(lat, lon)
        val prior = previousFix
        val trace = prior?.takeIf { metersBetween(it, currentLatLng) in 5.0..300.0 }?.let { listOf(it) }
            .orEmpty()
        val bearing = location.bearing.toDouble().takeIf { location.hasBearing() }
        val now = SystemClock.elapsedRealtime()
        val usb = LiveCanBus.driving.value?.takeIf { now - it.atMs in 0 until USB_CAN_STALE_TIMEOUT_MS }
        val moving = if (usb != null) {
            gpsMotion.reset()
            usb.speedKmh > 0
        } else {
            gpsMotion.update(
                currentLatLng,
                fix.accuracyM,
                location.speed.takeIf { location.hasSpeed() },
            )
        }
        if (moving) lastMotionAt = now
        previousFix = currentLatLng
        latestFix = currentLatLng
        val speedCell = currentLatLng.speedLimitCell(bearing)
        val oldCell = latestSpeedCell
        latestSpeedCell = speedCell
        val prevLimitFix = speedLimitFix
        if (prevLimitFix != null && (metersBetween(prevLimitFix, currentLatLng) > 120 ||
                now - speedLimitAt >= 300_000L || oldCell != speedCell)
        ) {
            speedLimitFix = null
            _speedLimit.value = null
        }
        if (speedLimitJob?.isActive != true && speedRequests.admit(currentLatLng, now, moving)) {
            speedLimitJob = scope.launch {
                fetchSpeedLimit(lat, lon, currentLatLng, bearing, trace, speedCell)
            }
        }

        val cell = gridCell(lat, lon)
        if (cell == lastCell && (!moving || lookupJob?.isActive == true)) return
        lastCell = cell

        // Fast zero-I/O memory hit on Main Thread; if we moved >250 m past the old address and have
        // no immediate cache hit for the new cell, evict the stale street name instead of lying.
        val memHit = cache.getMemory(cacheKey(ANDROID_GEOCODER, cell))
            ?: cache.getMemory(cacheKey(VIETMAP, cell))
            ?: cache.getMemory(cacheKey(NOMINATIM, cell))
        if (memHit != null) {
            _address.value = memHit
            displayedFix = currentLatLng
        } else if (shouldEvictStaleAddress(displayedFix, currentLatLng)) {
            _address.value = null
            displayedFix = null
        }

        // Cancel superseded in-flight street lookup so fast driving never queues stale street names.
        if (lookupJob?.isActive == true) return
        lookupJob = scope.launch {
            if (memHit != null) return@launch
            if (lastCell == cell) {
                val diskHit = cache.get(cacheKey(ANDROID_GEOCODER, cell))
                    ?: cache.get(cacheKey(VIETMAP, cell))
                    ?: cache.get(cacheKey(NOMINATIM, cell))
                if (diskHit != null && lastCell == cell) {
                    _address.value = diskHit
                    displayedFix = currentLatLng
                    return@launch
                }
            }
            if (!addressRequests.admit(currentLatLng, now, moving) || lastCell != cell) return@launch
            val outcome = reverseGeocode(lat, lon)
            outcome.hit?.let { hit ->
                cache.put(cacheKey(hit.provider, cell), hit.address)
                Log.i(ADDRESS_LOG, "address from ${hit.provider} at $cell: ${hit.address}")
                if (lastCell == cell) {
                    _address.value = hit.address
                    displayedFix = currentLatLng
                }
            }
            addressErrorText(outcome)?.let { notifyOnce(toastGate, it) }
        }
    }

    /** One request a second process-wide across HTTP providers; Android Geocoder runs first when present. */
    private suspend fun reverseGeocode(lat: Double, lon: Double): AddressOutcome = gate.withLock {
        val deadline = SystemClock.elapsedRealtime() + ADDRESS_BUDGET_MS
        resolveAddress(
            apiKey = BuildConfig.VIETMAP_APIKEY,
            useAndroidGeocoder = geocoderAvailable,
        ) { provider ->
            if (provider == ANDROID_GEOCODER) {
                requestAndroidGeocoder(lat, lon)
            } else {
                request(provider, lat, lon, deadline)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun requestAndroidGeocoder(lat: Double, lon: Double): Pair<Int, String?> {
        val started = SystemClock.elapsedRealtime()
        return try {
            val geocoder = Geocoder(appContext, Locale.forLanguageTag("vi-VN"))
            val results = geocoder.getFromLocation(lat, lon, 1)
            val first = results?.firstOrNull()
            val formatted = first?.let { addr ->
                formatAndroidAddress(
                    thoroughfare = addr.thoroughfare,
                    subLocality = addr.subLocality,
                    subAdminArea = addr.subAdminArea,
                    adminArea = addr.adminArea,
                    addressLine = addr.getAddressLine(0),
                )
            }
            appLog.write(
                level = if (formatted != null) "INFO" else "WARN",
                provider = ANDROID_GEOCODER,
                status = if (formatted != null) "200" else "204",
                latencyMs = SystemClock.elapsedRealtime() - started,
                lat = lat,
                lon = lon,
                result = if (formatted != null) "address ok" else "empty geocoder",
            )
            if (formatted != null) 200 to formatted else 204 to null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            appLog.write(
                level = "WARN",
                provider = ANDROID_GEOCODER,
                status = e.javaClass.simpleName,
                latencyMs = SystemClock.elapsedRealtime() - started,
                lat = lat,
                lon = lon,
                result = "geocoder fallback",
            )
            0 to null
        }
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
        requestedFix: LatLng,
        bearing: Double?,
        trace: List<LatLng>,
        speedCell: String,
    ) {
        var answered = false
        var limit: SpeedLimit? = null
        var goongToast: String? = null
        for (source in speedSources) {
            val key = "${source.id}:$speedCell"
            val now = SystemClock.elapsedRealtime()
            val (known, cached) = speedCache.read(key, now)
            if (known) {
                answered = true
                if (cached == null) continue
                limit = cached
                break
            }
            val found = source.speedLimit(lat, lon, bearing, trace)
            speedCache.record(key, now, found, source.lastStatus, source.lastRetryAfterSec)
            if (source.lastStatus in 200..299) answered = true
            if (source.id == GOONG) {
                goongErrorText(source.lastStatus)?.let { goongToast = it }
            }
            if (found != null) {
                limit = found
                break
            }
        }
        val distFromLatest = latestFix?.let { metersBetween(requestedFix, it) } ?: 0.0
        if (latestSpeedCell != speedCell) return
        if (limit != null && distFromLatest <= 120.0) {
            _speedLimit.value = limit.maxSpeed
            speedLimitFix = requestedFix
            speedLimitAt = SystemClock.elapsedRealtime()
        } else if (limit == null && answered && distFromLatest <= 150.0) {
            _speedLimit.value = null
            speedLimitFix = null
        }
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
    private suspend fun request(provider: String, lat: Double, lon: Double, deadline: Long): Pair<Int, String?> {
        val wait = 1_000L - (SystemClock.elapsedRealtime() - lastRequestAt)
        if (wait > 0) delay(wait)
        lastRequestAt = SystemClock.elapsedRealtime()
        val timeout = minOf(ADDRESS_TIMEOUT_MS, deadline - SystemClock.elapsedRealtime())
        if (timeout <= 0) return 0 to null
        val url = when (provider) {
            VIETMAP -> "$VIETMAP_ENDPOINT?apikey=${BuildConfig.VIETMAP_APIKEY}&lat=$lat&lng=$lon"
            else -> "$NOMINATIM_ENDPOINT/reverse?format=jsonv2&lat=$lat&lon=$lon&zoom=18&addressdetails=1&accept-language=vi"
        }
        val started = SystemClock.elapsedRealtime()
        val reply = Http.call(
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
