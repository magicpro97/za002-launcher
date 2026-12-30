package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.AUTOCAN_PACKAGE
import com.magicpro97.za002launcher.data.PROBE_FRAME_MAX
import com.magicpro97.za002launcher.data.PROBE_KEY_MAX
import com.magicpro97.za002launcher.data.PROBE_VALUE_MAX
import com.magicpro97.za002launcher.data.network.netDiag
import com.magicpro97.za002launcher.data.network.netDiag2
import com.magicpro97.za002launcher.data.network.netInfo
import com.magicpro97.za002launcher.data.network.netSettings
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.Http
import com.magicpro97.za002launcher.data.logChunkName
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.network.appHttpFailLine
import com.magicpro97.za002launcher.domain.network.appHttpLine
import com.magicpro97.za002launcher.domain.network.appNetLine
import com.magicpro97.za002launcher.domain.network.netSettingsLine
import android.content.Context
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeFormatter

/** The one property dump per chunk can be large; the log line stays readable at this cap. */
internal const val PROBE_PROP_MAX = 4096

/** Property prefixes worth reading off this unit: vendor/sys persistence and init service state. */
internal val PROBE_PROP_PREFIXES = listOf("persist.vendor.", "persist.sys.", "init.svc.")

/** `content://settings/<namespace>` names, in the order they are dumped. */
internal val PROBE_NAMESPACES = listOf("system", "global", "secure")

/** The chunk roll also needs a timer: with no Settings change nothing else fires for 15 minutes. */
private const val TICK_MS = 60_000L

/** Keys whose value changed (or appeared) since [before]; equal values are not logged twice. */
internal fun settingsDelta(before: Map<String, String>, after: Map<String, String>): Map<String, String> =
    after.filter { (key, value) -> before[key] != value }

/** One Settings line: namespace, key, value, value cut at [PROBE_VALUE_MAX]. */
internal fun probeSettingsLine(namespace: String, key: String, value: String): String =
    "settings ns=$namespace key=${key.take(PROBE_KEY_MAX)} value=${value.take(PROBE_VALUE_MAX)}"

/** The per-chunk header: which build wrote it and when the unit booted, to line the log up. */
internal fun probeHeaderLine(version: String, bootIso: String): String =
    "chunk begin version=$version boot=$bootIso"

/** One AIDL frame: kind, real length, ms since the previous frame (so an idle cadence is visible). */
internal fun probeFrameLine(kind: String, length: Int, sinceMs: Long, data: String): String =
    "frame kind=$kind len=$length sinceMs=$sinceMs data=${data.take(PROBE_FRAME_MAX)}"

/**
 * Every open of another app, one line: which app, which route inside the launcher, whether the
 * start call threw, and for a vendor package what the activity resolves to and whether it is
 * exported. A failure carries the exception class and message verbatim.
 */
/** After a minute with no CAN frame: how many vendor services exist and how many answered a bind. */
internal fun canSilentLine(services: Int, bound: Int): String =
    "can silent services=$services bound=$bound"

/**
 * The per-channel verdict once a minute: which door the launcher knocked on, what each answered.
 * The unit's own case is `frames=0` with every door shut, which is a different problem from a dead
 * binder or a firewall and must not be read as one.
 */
internal fun canChannelsLine(
    frames: Int,
    speed: Int?,
    gear: Int?,
    airPushes: Int,
    serial: String?,
): String =
    "can channels frames=$frames settings_speed=${speed ?: "unset"} " +
        "settings_gear=${gear ?: "unset"} air_pushes=$airPushes " +
        "serial=${serial ?: "not-probed"}"

/** One `k=v` pair split on `;` `|` `,` or whitespace; a frame with no `=` yields nothing. */
internal fun pushPairs(text: String): List<Pair<String, String>> = text
    .split(Regex("[;|,\\s]+"))
    .mapNotNull { part ->
        val eq = part.indexOf('=')
        if (eq <= 0) null else part.substring(0, eq) to part.substring(eq + 1)
    }

/** Pushed bytes as `k=v` pairs only when they are printable ASCII; a binary frame is hex alone. */
internal fun printablePairs(bytes: ByteArray): List<Pair<String, String>> =
    if (bytes.all { it.toInt() in 32..126 || it.toInt() == 9 || it.toInt() == 10 || it.toInt() == 13 }) {
        pushPairs(String(bytes, Charsets.UTF_8))
    } else {
        emptyList()
    }


/** One property line as `key=value`, from either `key=value` or `getprop`'s `[key]: [value]`. */
internal fun propLine(raw: String): String? {
    val line = raw.trim()
    if (line.startsWith("[")) {
        val split = line.indexOf("]: [")
        if (split <= 1 || !line.endsWith("]")) return null
        return line.substring(1, split) + "=" + line.substring(split + 4, line.length - 1)
    }
    val eq = line.indexOf('=')
    return if (eq > 0) line else null
}

/** Only the property lines whose key starts with one of [PROBE_PROP_PREFIXES]. */
internal fun selectProps(dump: String?): List<String> = dump.orEmpty().lineSequence()
    .mapNotNull { propLine(it) }
    .filter { prop -> PROBE_PROP_PREFIXES.any { prop.startsWith(it) } }
    .toList()

/** `*can*` properties from `hcn*`, `persist.sys.can*` or `ro.*` (raw getprop, not pre-filtered by [selectProps]). */
internal fun selectCarProps(dump: String?): List<String> = dump.orEmpty().lineSequence()
    .mapNotNull { propLine(it) }
    .filter { line ->
        val key = line.substringBefore('=')
        key.contains("can", ignoreCase = true) &&
            (key.startsWith("hcn") || key.startsWith("persist.sys.can") || key.startsWith("ro."))
    }
    .toList()

/**
 * Records everything the launcher can read off the car into the AppLog, as `tag=carprobe` lines:
 *
 * - a full dump of Settings.System/Global/Secure once per 15-minute chunk, then one line per key
 *   whose value changed, from three [ContentObserver]s (no polling, no repeated values);
 * - the `persist.vendor.*`, `persist.sys.*` and `init.svc.*` properties once per chunk, through
 *   `android.os.SystemProperties` by reflection; a hidden-API refusal is logged once with the exact
 *   exception class and never retried;
 * - climate state from the existing runtime binding, one line per change;
 * - explicit unavailable markers for retired speculative vendor data binding/serial probes.
 * No duplicate vendor binding and no diagnostic input into the climate state.
 *
 * A chunk header carries the app version and the boot time. Nothing here writes to the car.
 *
 * ponytail: one handler thread and one 60 s tick (chunk roll only); Settings diffs are the observers'
 * job. Move the dumps to a worker queue if a ROM ever notifies per key on thousands of keys.
 */
class CarProbe(
    context: Context,
    private val appLog: AppLog,
    private val http: Http,
    private val carSignals: CarSignals,
) {

    private val appContext = context.applicationContext
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Last dump per namespace, so only changed values are written. */
    private val lastDump = HashMap<String, Map<String, String>>()

    private var chunk: String? = null
    private var started = false
    private var appLinkProbed = false
    private var propError: String? = null
    private var climateJob: Job? = null
    @Volatile private var stopped = false

    /** Observed runtime climate state changes; not a count of raw vendor AIDL callbacks. */
    @Volatile private var airPushes = 0



    private val tick = object : Runnable {
        override fun run() {
            ensureChunk()
            log("can channels data=unavailable settings_speed=${readCarSpeed() ?: "unset"} settings_gear=${readCarGear() ?: "unset"} climate_changes=$airPushes")
            handler?.postDelayed(this, TICK_MS)
        }
    }

    private var observer: ContentObserver? = null

    /**
     * The second source. AutoCan's decoders write the bus values into Settings.System
     * (`Settings$System.putInt`, e.g. RaiseChery5XDomesticDataDecoder writing `car_speed_value`),
     * so one observer reports every change without polling and the value is readable by any app.
     */
    private var carObserver: ContentObserver? = null

    fun start() {
        if (started) return
        started = true
        val probeThread = HandlerThread("carprobe").apply { start() }
        val probeHandler = Handler(probeThread.looper)
        thread = probeThread
        handler = probeHandler
        val nsObserver = object : ContentObserver(probeHandler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                runCatching {
                    ensureChunk()
                    val changed = uri?.lastPathSegment?.takeIf { it in PROBE_NAMESPACES }
                    if (changed == null) {
                        PROBE_NAMESPACES.forEach { writeDelta(it) }
                    } else {
                        writeDelta(changed)
                    }
                }.onFailure { log("observer failed ${it.javaClass.simpleName}: ${it.message}") }
            }
        }
        val sysCarObserver = object : ContentObserver(probeHandler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                val key = uri?.lastPathSegment ?: return
                val value = runCatching { Settings.System.getString(appContext.contentResolver, key) }.getOrNull()
                log("can sys $key=${value ?: "unset"}")
            }
        }
        observer = nsObserver
        carObserver = sysCarObserver
        probeHandler.post {
            if (stopped) return@post
            runCatching {
                ensureChunk()
                PROBE_NAMESPACES.forEach {
                    appContext.contentResolver.registerContentObserver(
                        Uri.parse("content://${Settings.AUTHORITY}/$it"),
                        true,
                        nsObserver,
                    )
                }
                // One observer per mirrored car key: AutoCan writes them into Settings.System.
                CAR_SYS_KEYS.forEach { key ->
                    try {
                        appContext.contentResolver.registerContentObserver(
                            Settings.System.getUriFor(key), false, sysCarObserver,
                        )
                    } catch (_: Throwable) {}
                }
                log("can discovery data=unavailable serial=unavailable; runtime climate observed")
                logDecoder()
            }.onFailure { log("probe start failed ${it.javaClass.simpleName}: ${it.message}") }
            probeHandler.postDelayed(tick, TICK_MS)
        }
        climateJob = scope.launch {
            var initial = true
            carSignals.climate.map { it.value ?: ClimateState() }.distinctUntilChanged().collect { climate ->
                // StateFlow replays its initial value; count subsequent state changes, not raw pushes.
                if (initial) {
                    initial = false
                } else {
                    airPushes++
                }
                log(
                    "climate ac=${climate.acOn} left=${climate.leftTemp} right=${climate.rightTemp} " +
                        "fan=${climate.fanLevel} flow=${climate.airFlow}",
                )
            }
        }
    }

    fun stop() {
        stopped = true
        scope.cancel()
        val oldObserver = observer
        val oldCarObserver = carObserver
        observer = null
        carObserver = null
        val ownerHandler = handler
        val ownerThread = thread
        handler = null
        thread = null
        ownerHandler?.removeCallbacksAndMessages(null)
        ownerHandler?.post {
            for (old in listOfNotNull(oldObserver, oldCarObserver)) {
                try { appContext.contentResolver.unregisterContentObserver(old) } catch (_: Throwable) {}
            }
            lastDump.clear()
            ownerThread?.quitSafely()
        }
    }

    /** New 15-minute chunk: header, a full dump of all three namespaces and the property dump. */
    private fun ensureChunk() {
        val name = logChunkName(Instant.now())
        if (name == chunk) return
        chunk = name
        val boot = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())
        log(probeHeaderLine(BuildConfig.VERSION_NAME, DateTimeFormatter.ISO_INSTANT.format(boot)))
        if (!appLinkProbed) {
            appLinkProbed = true
            probeAppLink()
        }
        PROBE_NAMESPACES.forEach { dumpAll(it) }
        dumpProps()
    }

    /**
     * Once per process, into the first chunk: which transport the app sees and one real request
     * through its own HTTP stack (the weather card's own endpoint). The request runs on [scope]
     * with an 8 s timeout, so a hung DNS never delays the start.
     */
    private fun probeAppLink() {
        val caps = runCatching {
            val manager = appContext.getSystemService(ConnectivityManager::class.java)
            manager?.getNetworkCapabilities(manager.activeNetwork)
        }.getOrNull()
        log(
            appNetLine(
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
            ),
        )
        scope.launch {
            log(appContext.netDiag())
            log(appContext.netDiag2(http))
            log(appContext.netInfo())
            log(netSettingsLine(appContext.netSettings()))
            val started = SystemClock.elapsedRealtime()
            val reply = http.call(APP_PROBE_URL, log = ::log)
            if (reply.failure != null) {
                // The reason a card keeps its cache, in the log: no network, DNS, a 4xx, malformed JSON.
                log(appHttpFailLine(IOException(reply.failure), APP_PROBE_URL))
                log(appContext.netDiag())
                log(appContext.netDiag2(http))
            } else {
                log(appHttpLine(reply.status, SystemClock.elapsedRealtime() - started))
            }
        }
    }

    /** Write every key/value of one namespace and remember it as the diff base. */
    private fun dumpAll(namespace: String) {
        val dump = readNamespace(namespace)
        lastDump[namespace] = dump
        dump.entries
            .filter { it.key.length <= PROBE_KEY_MAX }
            .forEach { (key, value) -> log(probeSettingsLine(namespace, key, value)) }
    }

    /** Write only the keys that changed since the last read of this namespace. */
    private fun writeDelta(namespace: String) {
        val dump = readNamespace(namespace)
        val before = lastDump[namespace].orEmpty()
        lastDump[namespace] = dump
        settingsDelta(before, dump).forEach { (key, value) ->
            log(probeSettingsLine(namespace, key, value))
        }
    }

    /** The namespace's own `name`/`value` rows; empty when the provider refuses or is empty. */
    private fun readNamespace(namespace: String): Map<String, String> = try {
        val uri = when (namespace) {
            "system" -> Settings.System.CONTENT_URI
            "global" -> Settings.Global.CONTENT_URI
            else -> Settings.Secure.CONTENT_URI
        }
        val values = LinkedHashMap<String, String>()
        appContext.contentResolver.query(uri, arrayOf("name", "value"), null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0) ?: continue
                values[name] = cursor.getString(1).orEmpty()
            }
        }
        values
    } catch (e: Exception) {
        // A refused or broken provider must not take the probe thread down with it.
        log("settings ns=$namespace unreadable ${e.javaClass.simpleName}: ${e.message}")
        emptyMap()
    }

    /**
     * One property dump per chunk. Reflection on `SystemProperties.get()` is tried first (it is the
     * vendor's own view); a build that dropped the no-arg method from the hidden API is reported by
     * its exact exception once, then `getprop` is used so the properties still land in the log.
     */
    private fun dumpProps() {
        val viaReflection = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get").invoke(null) as String
        }
        val text = viaReflection.getOrElse { error ->
            if (propError == null) {
                propError = "${error.javaClass.name}: ${error.message}"
                log("props unavailable $propError")
            }
            runCatching {
                val process = Runtime.getRuntime().exec("getprop")
                val output = process.inputStream.bufferedReader().use { it.readText() }
                process.waitFor()
                output
            }.getOrElse {
                log("getprop failed ${it.javaClass.simpleName}: ${it.message}")
                return
            }
        }
        selectProps(text).forEach { log("prop ${it.take(PROBE_PROP_MAX)}") }
    }

    /** One minute with no frame: say how many vendor services were found and how many answered. */
    /**
     * Which vendor decoder this unit's own settings select, so a later log line names it instead of
     * a guess. `hcnhw/can_type_settings` is the bus type, `hcnhw/car_model_settings` the car model
     * (13811 = VF3); the class is only looked up in the vendor's own ClassLoader - never
     * instantiated, never called. When the lookup fails its exact class+message is logged, because
     * `present=false` alone cannot tell a missing class from a broken dex.
     */
    private fun logDecoder() {
        val resolver = appContext.contentResolver
        val type = runCatching {
            Settings.System.getString(resolver, "hcnhw/can_type_settings")
        }.getOrNull().orEmpty()
        val model = runCatching {
            Settings.System.getString(resolver, "hcnhw/car_model_settings")
        }.getOrNull().orEmpty()
        val name = vendorDecoder(type, model)
        var error = "no mapping for type/model"
        val present = name != null && runCatching {
            val loader = appContext.createPackageContext(AUTOCAN_PACKAGE, 0).classLoader
            Class.forName(name, false, loader)
        }.onFailure { error = "${it.javaClass.name}: ${it.message}" }.isSuccess
        log(
            "can decoder=${if (present) name else "none"} type=${type.ifEmpty { "unset" }} " +
                "model=${model.ifEmpty { "unset" }} err=${if (present) "none" else error}",
        )
    }

    private fun readCarSpeed(): Int? = runCatching {
        Settings.System.getInt(appContext.contentResolver, CAR_SYS_KEYS.first(), Int.MIN_VALUE)
    }.getOrNull()?.takeIf { it != Int.MIN_VALUE }

    private fun readCarGear(): Int? = runCatching {
        Settings.System.getInt(appContext.contentResolver, CAR_SYS_KEYS[1], Int.MIN_VALUE)
    }.getOrNull()?.takeIf { it != Int.MIN_VALUE }

    /** One carprobe line; a write failure is logcat-only, it must never stop the probe. */
    private fun log(text: String) {
        Log.i(CAR_PROBE, text)
        appLog.writeProbe(text)
    }
}

/** Logcat tag for the probe; the file copy lives in [AppLog] under `tag=carprobe`. */
internal const val CAR_PROBE = "Za002Probe"

/** Historical descriptor used by pure diagnostics/tests; no runtime data binding. */
internal const val DATA_IFACE = "com.hcn.autocan.aidl.ICustomDataServices"
/** Distinct pushed pairs remembered before the set is dropped whole (a noisy bus stays bounded). */

/**
 * Settings.System keys AutoCan's decoders mirror the bus into (`Settings$System.putInt`, see
 * RaiseChery5XDomesticDataDecoder:8189 and CanService:11906): speed first, then gear and averages.
 */
internal val CAR_SYS_KEYS = listOf(
    "car_speed_value", "key_can_gear", "key_can_average_speed", "key_can_speed_unit",
)

/**
 * The decoder the vendor's own CanService picks for a bus type in `hcnhw/can_type_settings` and a
 * car model in `hcnhw/car_model_settings` (`...->VF3...` or 13811 → `CanService:5477` instantiates
 * XZM_VF3_Decoder). Only VF3 is mapped: it is the type and model this unit reports; anything else
 * logs `none` with its own values instead of guessing a class.
 */
internal fun vendorDecoder(type: String, model: String = ""): String? = when {
    type.contains("VF3") || model == "13811" -> "com.hcn.autocan.XZM.VF3.XZM_VF3_Decoder"
    else -> null
}

/** The weather card's own endpoint, asked once at start from the app process itself. */
private const val APP_PROBE_URL =
    "https://api.open-meteo.com/v1/forecast?latitude=16.0544&longitude=108.2022&current=temperature_2m"

/** Vendor packages whose services the CAN discovery binds once: the launcher's own car suppliers. */


/** One discovery bind waits this long for onServiceConnected. */

/** No CAN frame for this long after start is logged once as `can silent`. */

/** Settings / property keys the discovery logs, capped so a noisy vendor dump cannot flood the file. */
private const val PROBE_CAN_KEYS = 30
