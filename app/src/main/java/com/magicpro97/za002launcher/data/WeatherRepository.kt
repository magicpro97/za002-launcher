package com.magicpro97.za002launcher.data

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.magicpro97.za002launcher.Http
import com.magicpro97.za002launcher.WeatherError
import com.magicpro97.za002launcher.aidInet
import com.magicpro97.za002launcher.cacheNote
import com.magicpro97.za002launcher.hasCoarseLocation
import com.magicpro97.za002launcher.hasFineLocation
import com.magicpro97.za002launcher.logChunkName
import com.magicpro97.za002launcher.netInfo
import com.magicpro97.za002launcher.wantedNetwork
import com.magicpro97.za002launcher.weatherError
import com.magicpro97.za002launcher.weatherFailLine
import com.magicpro97.za002launcher.weatherOfflineLine
import com.magicpro97.za002launcher.weatherOkLine
import com.magicpro97.za002launcher.weatherPermLine
import com.magicpro97.za002launcher.weatherTransports
import com.magicpro97.za002launcher.weatherViaFailLine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume

/** The last Open-Meteo reading, already formatted the way the weather card prints it. */
@Immutable
data class Weather(
    val city: String,
    val sky: String,
    val temp: String,
    val humidity: String,
    val wind: String,
    /** Age of a cached reading ("15 phút trước"); null on a reading fetched now. */
    val note: String? = null,
)

/** Outcome of one weather fetch attempt. */
data class WeatherFetch(
    val weather: Weather?,
    val offline: Boolean = false,
    val restart: Boolean = false,
)

internal val OFFLINE_CARD = Weather("", "Ngoại tuyến", "", "", "")
internal val RESTART_CARD = Weather("", "Cần khởi động lại app", "", "", "")

interface WeatherRepository {
    suspend fun cachedWeather(): Weather?
    suspend fun fetchWeather(probe: (String) -> Unit): WeatherFetch
}

private val Context.weatherDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "weather_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { err ->
        Log.w("Za002Weather", "weather_prefs corrupted (ACC power loss?), resetting cleanly", err)
        emptyPreferences()
    },
    produceMigrations = { context -> listOf(SharedPreferencesMigration(context, "weather")) },
)

internal class DefaultWeatherRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : WeatherRepository {

    private val appContext = context.applicationContext
    private val dataStore = appContext.weatherDataStore

    @Volatile
    private var lastEpermChunk: String? = null

    override suspend fun cachedWeather(): Weather? = withContext(ioDispatcher) {
        val prefs = dataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()
        val raw = prefs[KEY_LAST] ?: return@withContext null
        val at = prefs[KEY_AT] ?: 0L
        runCatching {
            val saved = JSONArray(raw)
            Weather(
                city = saved.getString(0),
                sky = saved.getString(1),
                temp = saved.getString(2),
                humidity = saved.getString(3),
                wind = saved.getString(4),
                note = at.takeIf { it > 0 }?.let { cacheNote(System.currentTimeMillis() - it) },
            )
        }.getOrNull()
    }

    private val fetchLock = Mutex()

    override suspend fun fetchWeather(probe: (String) -> Unit): WeatherFetch = fetchLock.withLock {
        withContext(ioDispatcher) { fetchOnIo(probe) }
    }

    private suspend fun fetchOnIo(probe: (String) -> Unit): WeatherFetch {
        val started = SystemClock.elapsedRealtime()
        return try {
            val city = zoneCity()
            val (fix, source) = weatherFix(probe)
            val lat = fix?.latitude ?: DANANG.first
            val lon = fix?.longitude ?: DANANG.second
            val cell = "${kotlin.math.floor(lat / 0.027).toInt()}:${kotlin.math.floor(lon / 0.028).toInt()}"
            val saved = dataStore.data.first()
            val age = System.currentTimeMillis() - (saved[KEY_AT] ?: 0L)
            if (saved[KEY_CELL] == cell && age in 0 until 1_800_000L) {
                cachedWeather()?.let { return WeatherFetch(it) }
            }
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code"
            appContext.wantedNetwork(probe)
            val reply = Http.call(url, log = probe)
            val body = reply.body?.takeIf { reply.status in 200..299 }
                ?: error("http status=${reply.status} failure=${reply.failure}")
            val current = JSONObject(body).getJSONObject("current")
            val vi = Locale.forLanguageTag("vi-VN")
            val weather = Weather(
                city = city,
                sky = sky(current.getInt("weather_code")),
                temp = String.format(Locale.US, "%.0f°C", current.getDouble("temperature_2m")),
                humidity = String.format(vi, "%.1f%%", current.getDouble("relative_humidity_2m")),
                wind = String.format(vi, "%.1f km/h", current.getDouble("wind_speed_10m")),
            )
            val encoded = JSONArray()
                .put(city).put(weather.sky).put(weather.temp)
                .put(weather.humidity).put(weather.wind).toString()
            dataStore.edit {
                it[KEY_LAST] = encoded
                it[KEY_AT] = System.currentTimeMillis()
                it[KEY_CELL] = cell
            }
            Log.i(WEATHER_LOG, "weather from $source $lat,$lon: ${weather.temp} ${weather.sky}")
            probe(weatherOkLine(city, weather.temp, source, SystemClock.elapsedRealtime() - started))
            WeatherFetch(weather)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(WEATHER_LOG, "fetch failed: ${e.javaClass.simpleName}")
            probe("weather failed type=${e.javaClass.simpleName} category=${weatherError(e)}")
            when (weatherError(e)) {
                WeatherError.EPERM -> {
                    val noGid = !aidInet()
                    val chunk = logChunkName(Instant.now())
                    if (lastEpermChunk != chunk) {
                        lastEpermChunk = chunk
                        probe(weatherOfflineLine(Process.myUid(), noGid))
                        if (!noGid) {
                            appContext.weatherTransports(probe)
                            probe(appContext.netInfo())
                        }
                    }
                    WeatherFetch(null, offline = !noGid, restart = noGid)
                }
                WeatherError.NETWORK, WeatherError.OTHER -> {
                    probe("weather via=direct failed category=${weatherError(e)}")
                    probe(appContext.netInfo())
                    WeatherFetch(null, offline = false)
                }
            }
        }
    }

    private suspend fun weatherFix(probe: (String) -> Unit): Pair<Location?, String> {
        val manager = appContext.getSystemService(LocationManager::class.java)
        val coarse = appContext.hasCoarseLocation()
        val allowed = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { provider -> runCatching { manager?.isProviderEnabled(provider) == true }.getOrDefault(false) }
            .joinToString(",")
        probe(
            weatherPermLine(
                coarse,
                appContext.hasFineLocation(),
                allowed.ifEmpty { "none" },
                runCatching { manager?.isLocationEnabled == true }.getOrDefault(false),
            ),
        )
        if (!coarse) {
            Log.w(WEATHER_LOG, "no ACCESS_COARSE_LOCATION, so the card uses Đà Nẵng's coordinates")
            return null to "danang"
        }
        if (manager == null) return null to "danang"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val executor = ContextCompat.getMainExecutor(appContext)
            for (provider in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
                val fix = try {
                    withTimeoutOrNull(6_000) {
                        suspendCancellableCoroutine<Location?> { cont ->
                            manager.getCurrentLocation(provider, null, executor) { location ->
                                if (cont.isActive) cont.resume(location)
                            }
                        }
                    }
                } catch (e: SecurityException) {
                    Log.w(WEATHER_LOG, "location fix refused on $provider", e)
                    probe("refused $provider ${e.javaClass.name}: ${e.message}")
                    null
                } catch (e: IllegalArgumentException) {
                    null
                }
                if (fix != null) {
                    val latLon = "${"%.3f".format(fix.latitude)},${"%.3f".format(fix.longitude)}"
                    probe("fix $provider $latLon")
                    return fix to provider
                }
                Log.w(WEATHER_LOG, "no fix from $provider within 6s")
                probe("no fix from $provider within 6s")
            }
        }
        val last = try {
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        } catch (e: SecurityException) {
            probe("refused lastKnown ${e.javaClass.name}: ${e.message}")
            null
        }
        if (last != null) probe("fix last ${"%.3f".format(last.latitude)},${"%.3f".format(last.longitude)}")
        return last to if (last == null) "danang" else "last"
    }

    private fun zoneCity(): String = when (TimeZone.getDefault().id) {
        "Asia/Bangkok" -> "Bangkok"
        "Asia/Singapore" -> "Singapore"
        "Asia/Tokyo" -> "Tokyo"
        "Asia/Seoul" -> "Seoul"
        "Asia/Shanghai", "Asia/Hong_Kong" -> "Thượng Hải"
        else -> "Đà Nẵng"
    }

    private fun sky(code: Int): String = when (code) {
        1, 2 -> "Ít mây"
        3 -> "Có mây"
        45, 48 -> "Sương mù"
        51, 53, 55, 56, 57 -> "Mưa phùn"
        61, 63, 65, 66, 67, 80, 81, 82 -> "Mưa"
        71, 73, 75, 77, 85, 86 -> "Tuyết"
        95, 96, 99 -> "Giông"
        else -> "Trời quang"
    }

    private companion object {
        const val WEATHER_LOG = "Za002Weather"
        val DANANG = 16.05 to 108.20
        val KEY_LAST = stringPreferencesKey("last")
        val KEY_CELL = stringPreferencesKey("last_cell")
        val KEY_AT = longPreferencesKey("last_at")
    }
}
