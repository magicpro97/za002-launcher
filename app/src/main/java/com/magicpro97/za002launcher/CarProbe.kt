package com.magicpro97.za002launcher

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TrafficStats
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.hcn.autocan.aidl.ICustomDataCallBack
import com.hcn.autocan.aidl.ICustomDataServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import io.ktor.http.HttpMethod
import java.net.DatagramSocket
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A Settings value is cut at this many chars; a long blob is not worth the log line. */
internal const val PROBE_VALUE_MAX = 64

/** Settings keys longer than this are dropped from the full dump; none of them name a car signal. */
internal const val PROBE_KEY_MAX = 64

/** A raw AIDL frame is logged as at most this many hex chars, then `...`. */
internal const val PROBE_FRAME_MAX = 1024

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

/** Hex of a byte frame, cut at [PROBE_FRAME_MAX] chars when the frame is long. */
internal fun hexFrame(bytes: ByteArray): String {
    val keep = minOf(bytes.size, PROBE_FRAME_MAX / 2)
    val hex = buildString(keep * 2) {
        for (i in 0 until keep) append("%02x".format(bytes[i]))
    }
    return if (bytes.size > keep) "$hex..." else hex
}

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

/**
 * The app's own network standing: its uid, whether the INTERNET permission is granted to it, the
 * active transport, one DNS lookup and one TCP connect. `inet=denied` means the kernel kept the uid
 * out of AID_INET (Android paranoid network); `inet=granted` with a failed tcp means a firewall or
 * SELinux, not this code.
 */
internal fun netDiagLine(uid: Int, inet: Boolean, net: String, dns: String, tcp: String): String =
    "netdiag uid=$uid inet=${if (inet) "granted" else "denied"} net=$net dns=$dns tcp=$tcp"

/** One tap that can open another app: the component and the route inside the launcher. */
internal fun paneTapLine(pkg: String?, act: String?, path: String): String =
    "pane tap ${if (pkg == null) "none" else "$pkg/$act"} path=$path"

/** The failed attempt: exception class, message and the URL it asked, cut at 120 chars. */
internal fun appHttpFailLine(error: Throwable, url: String): String =
    "app http failed ${error.javaClass.name}: ${error.message} url=${url.take(120)}"

/** What the location manager actually offered, written before any fix is attempted. */
internal fun weatherPermLine(
    coarse: Boolean,
    fine: Boolean,
    providers: String,
    locationEnabled: Boolean,
): String =
    "weather perm coarse=$coarse fine=$fine providersAllowed=$providers " +
        "locationEnabled=${if (locationEnabled) 1 else 0}"

/** One good fetch: which source the coordinates came from and how long the whole call took. */
internal fun weatherOkLine(city: String, temp: String, source: String, latencyMs: Long): String =
    "weather ok city=$city temp=$temp source=$source latencyMs=$latencyMs"

/** The failed fetch: exception class, message and the URL it asked, cut at 120 chars. */
internal fun weatherFailLine(error: Throwable, url: String): String =
    "weather failed ${error.javaClass.name}: ${error.message} url=${url.take(120)}"

/** What this build can do with windows, measured once at start instead of assumed. */
internal fun paneFeatureLine(freeform: Boolean, secondaryDisplays: Boolean): String =
    "pane features freeform=$freeform secondaryDisplays=$secondaryDisplays embed=removed:" +
        "ActivityView.StateCallback is an abstract class a Proxy cannot implement"

/**
 * Every open of another app, one line: which app, which route inside the launcher, whether the
 * start call threw, and for a vendor package what the activity resolves to and whether it is
 * exported. A failure carries the exception class and message verbatim.
 */
/** After a minute with no CAN frame: how many vendor services exist and how many answered a bind. */
internal fun canSilentLine(services: Int, bound: Int): String =
    "can silent services=$services bound=$bound"

internal fun openLine(
    pkg: String,
    act: String,
    from: String,
    launch: String,
    resolve: String?,
    exported: Boolean?,
): String =
    "open $pkg/$act from=$from launch=$launch" +
        (resolve?.let { " resolve=$it" } ?: "") +
        (exported?.let { " exported=$it" } ?: "")

/** Attempt A, the stock launcher's own path: bounds + FLAG_ACTIVITY_NEW_TASK|LAUNCH_ADJACENT. */
internal fun paneStockLine(l: Int, t: Int, r: Int, b: Int): String =
    "pane A stock bounds=$l,$t,$r,$b flags=10001000"

/** Attempt B: the old path, which also names the @hide freeform windowing mode. */
internal fun paneLaunchLine(l: Int, t: Int, r: Int, b: Int, reflection: String, reason: String?): String =
    "pane B freeform-mode bounds=$l,$t,$r,$b reflection=$reflection" +
        (reason?.let { " reason=$it" } ?: "")

/** 1.5 s after an attempt: still focused means the app sits in a window, not full screen. */
internal fun paneAttemptLine(stage: String, focused: Boolean): String =
    "pane $stage ${if (focused) "ok" else "fullscreen"}"

/** The full-screen launch, with the reason it could not be a pane on this unit. */
internal fun paneFallbackLine(why: String): String = "pane fallback fullscreen why=$why"

/**
 * The vendor window-service broadcast HLauncher's Workspace sends around a pane: `start` before the
 * activity starts, `move` once it is up, `stop` when the launcher comes back with no pane left.
 */
internal fun paneBcastLine(step: String): String = "pane bcast $step"

/** 1.2 s after a pane start the launcher still has focus, so the window never came up. */
internal fun paneNofocusLine(from: String, attempt: Int): String = "pane nofocus try=$attempt from=$from"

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

/** One weather call over the network it was bound to (`bind`) or the default one (`direct`). */
internal fun weatherViaLine(via: String, temp: String): String = "weather via=$via ok=$temp"

/** The same call failed: which transport it went over, and the exception verbatim. */
internal fun weatherViaFailLine(via: String, error: Throwable): String =
    "weather via=$via failed ${error.javaClass.name}: ${error.message}"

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

/**
 * Records everything the launcher can read off the car into the AppLog, as `tag=carprobe` lines:
 *
 * - a full dump of Settings.System/Global/Secure once per 15-minute chunk, then one line per key
 *   whose value changed, from three [ContentObserver]s (no polling, no repeated values);
 * - the `persist.vendor.*`, `persist.sys.*` and `init.svc.*` properties once per chunk, through
 *   `android.os.SystemProperties` by reflection; a hidden-API refusal is logged once with the exact
 *   exception class and never retried;
 * - every AutoCan `ICustomDataServices` frame (byte as hex + length, string cut) with the gap since
 *   the previous frame, so the bus cadence shows even when nobody touches anything;
 * - the climate state from the existing `IAirCtrlServices` binding, one line per change.
 *
 * A chunk header carries the app version and the boot time. Nothing here writes to the car.
 *
 * ponytail: one handler thread and one 60 s tick (chunk roll only); Settings diffs are the observers'
 * job. Move the dumps to a worker queue if a ROM ever notifies per key on thousands of keys.
 */
internal class CarProbe(
    private val context: Context,
    private val appLog: AppLog,
    private val carSignals: CarSignals,
) {

    private val thread = HandlerThread("carprobe").apply { start() }
    private val handler = Handler(thread.looper)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Last dump per namespace, so only changed values are written. */
    private val lastDump = HashMap<String, Map<String, String>>()

    private var chunk: String? = null
    private var started = false
    private var appLinkProbed = false
    private var propError: String? = null
    private var dataBound = false
    private var dataService: ICustomDataServices? = null
    private var lastFrameAt = 0L
    private var climateJob: Job? = null
    private var frames = 0
    private var canServices = 0
    private var canBound = 0

    private val tick = object : Runnable {
        override fun run() {
            ensureChunk()
            // Heartbeat once a minute: frames seen and the vendor's own speed mirror, so a silent
            // bus and an idle bus are told apart without waiting for a change.
            log("can frames=$frames sys_speed=${readCarSpeed() ?: "unset"}")
            handler.postDelayed(this, TICK_MS)
        }
    }

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            // One bad read must not kill the probe thread; the reason lands in the log instead.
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

    private val dataCallback = object : ICustomDataCallBack.Stub() {
        override fun CallBackDatatEventByte(value: ByteArray?) {
            val bytes = value ?: return
            // First eight bytes are the head of the frame; the cadence shows on the `frame` line.
            log("can cb bytes=${bytes.size} first=${hexFrame(bytes).take(16)}")
            frame("byte", bytes.size, hexFrame(bytes))
        }

        override fun CallBackDatatEventString(value: String?) {
            val text = value ?: return
            frame("string", text.length, text.take(PROBE_VALUE_MAX))
        }
    }

    private val dataConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val descriptor = runCatching { binder?.interfaceDescriptor }.getOrNull() ?: "none"
            log("can action bind ok descriptor=$descriptor")
            val remote = ICustomDataServices.Stub.asInterface(binder)
            if (remote == null) {
                log("data service: binder is not ICustomDataServices")
                return
            }
            try {
                remote.registerDataCallBack(dataCallback)
                dataService = remote
                log("data service bound, callback registered")
            } catch (e: RemoteException) {
                log("data service: registerDataCallBack failed ${e.javaClass.simpleName}")
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            dataService = null
            log("data service disconnected")
        }
    }

    /**
     * The second source. AutoCan's decoders write the bus values into Settings.System
     * (`Settings$System.putInt`, e.g. RaiseChery5XDomesticDataDecoder writing `car_speed_value`),
     * so one observer reports every change without polling and the value is readable by any app.
     */
    private val carObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            val key = uri?.lastPathSegment ?: return
            val value = runCatching { Settings.System.getString(context.contentResolver, key) }.getOrNull()
            log("can sys $key=${value ?: "unset"}")
        }
    }

    fun start() {
        if (started) return
        started = true
        handler.post {
            runCatching {
                ensureChunk()
                PROBE_NAMESPACES.forEach {
                    context.contentResolver.registerContentObserver(
                        Uri.parse("content://${Settings.AUTHORITY}/$it"),
                        true,
                        observer,
                    )
                }
                // One observer per mirrored car key: AutoCan writes them into Settings.System.
                CAR_SYS_KEYS.forEach { key ->
                    runCatching {
                        context.contentResolver.registerContentObserver(
                            Settings.System.getUriFor(key), false, carObserver,
                        )
                    }
                }
                bindDataService()
                logDecoder()
            }.onFailure { log("probe start failed ${it.javaClass.simpleName}: ${it.message}") }
            handler.postDelayed(tick, TICK_MS)
        }
        handler.postDelayed(silentCheck, CAN_SILENT_MS)
        discoverCan()
        climateJob = scope.launch {
            carSignals.climate.collect { climate ->
                log(
                    "climate ac=${climate.acOn} left=${climate.leftTemp} right=${climate.rightTemp} " +
                        "fan=${climate.fanLevel} flow=${climate.airFlow}",
                )
            }
        }
    }

    fun stop() {
        scope.cancel()
        runCatching { context.contentResolver.unregisterContentObserver(observer) }
        runCatching { context.contentResolver.unregisterContentObserver(carObserver) }
        handler.removeCallbacksAndMessages(null)
        runCatching {
            dataService?.unRegisterDataCallBack(dataCallback)
            if (dataBound) context.applicationContext.unbindService(dataConnection)
        }
        dataBound = false
        dataService = null
        thread.quitSafely()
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
            val manager = context.getSystemService(ConnectivityManager::class.java)
            manager?.getNetworkCapabilities(manager.activeNetwork)
        }.getOrNull()
        log(
            appNetLine(
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
            ),
        )
        scope.launch {
            log(context.netDiag())
            log(context.netDiag2())
            log(context.netInfo())
            log(netSettingsLine(context.netSettings()))
            val started = SystemClock.elapsedRealtime()
            val reply = Http.call(APP_PROBE_URL, log = ::log)
            if (reply.failure != null) {
                // The reason a card keeps its cache, in the log: no network, DNS, a 4xx, malformed JSON.
                log(appHttpFailLine(IOException(reply.failure), APP_PROBE_URL))
                log(context.netDiag())
                log(context.netDiag2())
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
        context.contentResolver.query(uri, arrayOf("name", "value"), null, null, null)?.use { cursor ->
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
    private val silentCheck = Runnable {
        if (frames == 0) log(canSilentLine(canServices, canBound))
    }

    /**
     * One-shot CAN discovery, because the bind that was made answered but never delivered a frame:
     * every service of every vendor package is logged and bound once (2 s each, then unbound), and
     * the two other places this unit could mirror car values are read - Settings keys `car_*` /
     * `hcn_*` and `*can*` properties. Runs on its own thread; bindService callbacks land on the main
     * looper, so the wait is a latch and nothing here blocks the UI. No exception escapes.
     */
    private fun discoverCan() {
        Thread({
            runCatching {
                val services = vendorServices()
                services.forEach { log("can svc ${it.packageName}/${it.className}") }
                canServices = services.size
                canBound = services.count { probeBind(it) }
                logCarSettings()
                logCarProps()
                log("can discovery services=$canServices bound=$canBound")
            }.onFailure { log("can discovery failed ${it.javaClass.name}: ${it.message}") }
        }, "can-discovery").start()
    }

    /** Every service of a vendor package; the packages are matched by prefix, not guessed by name. */
    private fun vendorServices(): List<ComponentName> {
        val packages = runCatching {
            context.packageManager.getInstalledPackages(PackageManager.GET_SERVICES)
        }.getOrElse { emptyList() }
        return packages
            .filter { info -> CAN_VENDOR_PREFIXES.any { info.packageName.startsWith(it) } }
            .flatMap { info ->
                info.services.orEmpty().map { ComponentName(info.packageName, it.name) }
            }
    }

    /** One bind, 2 s at most, descriptor read then unbound: what answers on this unit, and how. */
    private fun probeBind(component: ComponentName): Boolean {
        val latch = CountDownLatch(1)
        var descriptor = "none"
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                descriptor = runCatching { binder?.interfaceDescriptor }
                    .getOrNull()?.takeIf { it.isNotBlank() } ?: "none"
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }
        val bound = runCatching {
            context.applicationContext.bindService(
                Intent().setComponent(component), connection, Context.BIND_AUTO_CREATE,
            )
        }.getOrElse { e ->
            log("can bind ${component.className} fail=${e.javaClass.name}: ${e.message}")
            return false
        }
        if (!bound) {
            log("can bind ${component.className} fail=bindService returned false")
            return false
        }
        val answered = runCatching { latch.await(CAN_BIND_MS, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        runCatching { context.applicationContext.unbindService(connection) }
        log(
            if (answered) "can bind ${component.className} ok descriptor=$descriptor"
            else "can bind ${component.className} fail=no callback in ${CAN_BIND_MS}ms",
        )
        return answered
    }

    /** Settings keys this unit could mirror car values in, read-only, first 30 that match. */
    private fun logCarSettings() {
        val all = readNamespace("global") + readNamespace("system")
        val wanted = all.entries
            .filter { (key, _) -> key.startsWith("car_") || key.startsWith("hcn_") }
            .take(PROBE_CAN_KEYS)
        wanted.forEach { log("can settings ${it.key}=${it.value.take(PROBE_VALUE_MAX)}") }
        if (wanted.isEmpty()) log("can settings none")
    }

    /** `*can*` properties from either a `ro.`/`persist.sys.` prefix or an `hcn` package: read-only. */
    private fun logCarProps() {
        val text = runCatching {
            val process = Runtime.getRuntime().exec("getprop")
            process.inputStream.bufferedReader().use { it.readText() }.also { process.waitFor() }
        }.getOrNull() ?: return
        selectProps(text)
            .filter { line ->
                val key = line.substringBefore('=')
                key.contains("can", ignoreCase = true) &&
                    (key.startsWith("hcn") || key.startsWith("persist.sys.can") || key.startsWith("ro."))
            }
            .take(PROBE_CAN_KEYS)
            .forEach { log("can prop ${it.take(PROBE_PROP_MAX)}") }
    }

    /** Bind AutoCan's data binder; the action is what CanService.onBind reads to pick it. */
    private fun bindDataService() {
        val intent = Intent(DATA_CTRL_ACTION)
            .setComponent(ComponentName(AUTOCAN_PACKAGE, AUTOCAN_SERVICE))
        if (context.packageManager.resolveService(intent, 0) == null) {
            log("data service: no $AUTOCAN_SERVICE on this build")
            return
        }
        dataBound = runCatching {
            context.applicationContext.bindService(intent, dataConnection, Context.BIND_AUTO_CREATE)
        }.getOrElse {
            log("data service bind refused ${it.javaClass.simpleName}: ${it.message}")
            false
        }
    }

    /**
     * Which vendor decoder this unit's own type selects, so a later log line names it instead of a
     * guess. `hcnhw/can_type_settings` is what AutoCan's CanApp parses (Settings.System string),
     * and CanService instantiates `XZM_VF3_Decoder` for the VF3 bus. The class is only looked up in
     * the vendor's own ClassLoader - never instantiated, never called.
     */
    private fun logDecoder() {
        val type = runCatching {
            Settings.System.getString(context.contentResolver, "hcnhw/can_type_settings")
        }.getOrNull().orEmpty()
        val name = vendorDecoder(type)
        val present = name != null && runCatching {
            val loader = context.createPackageContext(AUTOCAN_PACKAGE, 0).classLoader
            Class.forName(name, false, loader)
        }.isSuccess
        log("can decoder=${if (present) name else "none"} type=${type.ifEmpty { "unset" }}")
    }

    private fun readCarSpeed(): Int? = runCatching {
        Settings.System.getInt(context.contentResolver, CAR_SYS_KEYS.first(), Int.MIN_VALUE)
    }.getOrNull()?.takeIf { it != Int.MIN_VALUE }

    /** One frame line, with the gap since the previous frame so the idle cadence is visible. */
    private fun frame(kind: String, length: Int, data: String) {
        val now = SystemClock.elapsedRealtime()
        val since = if (lastFrameAt == 0L) -1L else now - lastFrameAt
        lastFrameAt = now
        frames++
        log(probeFrameLine(kind, length, since, data))
    }

    /** One carprobe line; a write failure is logcat-only, it must never stop the probe. */
    private fun log(text: String) {
        Log.i(CAR_PROBE, text)
        appLog.writeProbe(text)
    }
}

/** Logcat tag for the probe; the file copy lives in [AppLog] under `tag=carprobe`. */
internal const val CAR_PROBE = "Za002Probe"

/** CanService.onBind hands back the data binder only for this action. */
private const val DATA_CTRL_ACTION = "com.hcn.autocan.action.DATA_CTRL_SERVICE"

/**
 * Settings.System keys AutoCan's decoders mirror the bus into (`Settings$System.putInt`, see
 * RaiseChery5XDomesticDataDecoder:8189 and CanService:11906): speed first, then gear and averages.
 */
internal val CAR_SYS_KEYS = listOf(
    "car_speed_value", "key_can_gear", "key_can_average_speed", "key_can_speed_unit",
)

/**
 * The decoder the vendor's own CanService picks for a bus type in `hcnhw/can_type_settings`
 * (`...->VF3...` → `CanService:5477` instantiates XZM_VF3_Decoder). Only VF3 is mapped: it is the
 * type both the unit's setting and the vendor smali name; anything else logs its type and `none`
 * instead of guessing a class.
 */
internal fun vendorDecoder(type: String): String? = when {
    type.contains("VF3") -> "com.hcn.autocan.XZM.VF3.XZM_VF3_Decoder"
    else -> null
}

/** The weather card's own endpoint, asked once at start from the app process itself. */
private const val APP_PROBE_URL =
    "https://api.open-meteo.com/v1/forecast?latitude=16.0544&longitude=108.2022&current=temperature_2m"

/** The name `netdiag` resolves, and the address it opens a TCP handshake to. */
private const val NETDIAG_HOST = "api.open-meteo.com"
private const val NETDIAG_TCP_HOST = "1.1.1.1"
private const val NETDIAG_TCP_MS = 4_000

/** Vendor packages whose services the CAN discovery binds once: the launcher's own car suppliers. */
private val CAN_VENDOR_PREFIXES = listOf(
    "com.hcn.autocan",
    "com.hcn.autofloatwindow",
    "com.hcn.swc",
    "com.hcn.autosetting",
    "com.tmas.",
    "com.rambo.tmas",
    "com.ahzc.",
    "com.autochips.",
    "ivicar.cn.ivicaravm",
)

/** One discovery bind waits this long for onServiceConnected. */
private const val CAN_BIND_MS = 2_000L

/** No CAN frame for this long after start is logged once as `can silent`. */
private const val CAN_SILENT_MS = 60_000L

/** Settings / property keys the discovery logs, capped so a noisy vendor dump cannot flood the file. */
private const val PROBE_CAN_KEYS = 30

/**
 * Measures why this process can or cannot reach the network, for one `netdiag` line: the INTERNET
 * grant held by the app's own uid, the active transport, one DNS lookup and one TCP connect (opened
 * and closed at once, no data). Every step catches its own exception and reports class + message.
 *
 * Blocking: DNS and the connect take up to [NETDIAG_TCP_MS], so call it from an IO coroutine.
 */
internal fun Context.netDiag(): String {
    val uid = Process.myUid()
    val inet = checkPermission(Manifest.permission.INTERNET, Process.myPid(), uid) ==
        PackageManager.PERMISSION_GRANTED
    val caps = runCatching {
        val manager = getSystemService(ConnectivityManager::class.java)
        manager?.getNetworkCapabilities(manager.activeNetwork)
    }.getOrNull()
    val net = when {
        caps == null -> "none"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
        else -> "other"
    }
    val dns = runCatching {
        InetAddress.getByName(NETDIAG_HOST)
        "ok"
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }
    val tcp = runCatching {
        Socket().use { it.connect(InetSocketAddress(NETDIAG_TCP_HOST, 443), NETDIAG_TCP_MS) }
        "ok"
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }
    return netDiagLine(uid, inet, net, dns, tcp)
}

/** `ok`, or the exception that stopped the step, verbatim and short. */
private fun step(block: () -> Unit): String = runCatching { block(); "ok" }
    .getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }

/** One connect to [host]:[port], closed at once: the socket() itself is what a ROM firewall denies. */
private fun tcpTo(host: String, port: Int): String = step {
    Socket().use { it.connect(InetSocketAddress(host, port), NETDIAG_TCP_MS) }
}

/**
 * The second pass behind a `netdiag` whose TCP fails with EPERM even though `inet=granted` and DNS
 * works - the case the unit logs. It separates a per-uid ROM firewall from a missing network handle:
 * kernel interfaces, the active network and its caps, a UDP socket (needs no route), TCP by name to
 * 443 and 80, a ping (any app may exec it) and one HTTP HEAD over the default route.
 * Every step reports its own exception; nothing here throws to the caller. Blocking: call from IO.
 */
internal suspend fun Context.netDiag2(): String {
    val ifaces = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { n -> runCatching { n.isUp }.getOrDefault(false) }
            .joinToString(",") { n ->
                val ips = n.inetAddresses.toList().joinToString("+") { it.hostAddress ?: "?" }
                "${n.name}:$ips"
            }
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }

    val manager = runCatching { getSystemService(ConnectivityManager::class.java) }.getOrNull()
    val network = runCatching { manager?.activeNetwork }.getOrNull()
    val caps = runCatching { network?.let { manager?.getNetworkCapabilities(it) } }.getOrNull()
    val active = when {
        network == null -> "none"
        caps == null -> "unknown"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
        else -> "other"
    }
    val capList = caps?.let { c ->
        listOf(
            "INTERNET" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            "VALIDATED" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            "NOT_RESTRICTED" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED),
            "NOT_VPN" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN),
            "CAPTIVE_PORTAL" to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
        ).filter { it.second }.joinToString("+") { it.first }
    } ?: "none"

    val udp = step { DatagramSocket().use { } }
    val tcp443 = tcpTo(NETDIAG_HOST, 443)
    val tcp80 = tcpTo(NETDIAG_HOST, 80)
    val ping = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("/system/bin/ping", "-c", "1", "8.8.8.8"))
        if (p.waitFor(4, TimeUnit.SECONDS)) "exit=${p.exitValue()}" else {
            p.destroy()
            "timeout"
        }
    }.getOrElse { "fail:${it.javaClass.simpleName}: ${it.message}" }
    // ponytail: HEAD on the default route only; a redirecting CDN answer is still an answer. The
    // engine has no per-request Network pin, so `netdiag2` reports what the route did, not a bind.
    val head = Http.call("https://$NETDIAG_HOST/", method = HttpMethod.Head, timeoutMs = NETDIAG_TCP_MS.toLong())
    val http = head.failure ?: head.status.toString()

    return "netdiag2 interfaces=$ifaces active=$active caps=$capList " +
        "udp=$udp tcp443=$tcp443 tcp80=$tcp80 ping=$ping http=$http"
}

/** Settings a vendor ROM writes to keep one uid off the network. Read only, never written. */
internal val NET_BLOCK_SETTINGS = listOf(
    "restrict_network_type0", "net_uidfw", "mobile_data", "hcn_AirplaneMode", "data_saver_mode",
)

/** One INTERNET request waits this long before reporting `net req onUnavailable`. */
private const val NET_REQ_MS = 10_000L

/** Transport and the two caps that matter, as one short `wifi+INTERNET+VALIDATED` token list. */
internal fun capText(caps: NetworkCapabilities?): String {
    if (caps == null) return "none"
    val parts = mutableListOf<String>()
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) parts += "wifi"
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) parts += "mobile"
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) parts += "ethernet"
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) parts += "vpn"
    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) parts += "INTERNET"
    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) parts += "VALIDATED"
    return parts.joinToString("+").ifEmpty { "none" }
}

/**
 * The network a request should go through, and one line on what the app was handed: the active
 * Network, its caps and whether a socket binds to it; when there is none, one INTERNET request is
 * made and waited on for up to [NET_REQ_MS]. The unit logs `active=none caps=none` while a Termux
 * shell on the same ROM pings fine, so the request path is asked, not assumed. Blocking: IO only.
 */
internal fun Context.wantedNetwork(log: (String) -> Unit): Network? {
    val manager = runCatching { getSystemService(ConnectivityManager::class.java) }.getOrNull()
    val active = runCatching { manager?.activeNetwork }.getOrNull()
    val caps = runCatching { active?.let { manager?.getNetworkCapabilities(it) } }.getOrNull()
    val bindOk = active != null && step { active.bindSocket(Socket()) } == "ok"
    log(netApiLine(active?.networkHandle?.toString() ?: "none", capText(caps), bindOk))
    if (active != null) return active
    if (manager == null) return null
    val latch = CountDownLatch(1)
    var found: Network? = null
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            found = network
            latch.countDown()
        }

        override fun onUnavailable() = latch.countDown()
    }
    val asked = runCatching {
        manager.requestNetwork(
            NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
            callback,
            NET_REQ_MS.toInt(),
        )
    }.isSuccess
    if (!asked) {
        log(netReqLine(null))
        return null
    }
    latch.await(NET_REQ_MS + 1, TimeUnit.SECONDS)
    runCatching { manager.unregisterNetworkCallback(callback) }
    log(netReqLine(found?.networkHandle))
    return found
}

/** Every network the unit reports, with its type and state, plus the app uid's received bytes. */
internal fun Context.netInfo(): String {
    val manager = runCatching { getSystemService(ConnectivityManager::class.java) }.getOrNull()
    val nets = runCatching { manager?.allNetworks?.toList().orEmpty() }.getOrDefault(emptyList())
    val rows = nets.joinToString(",") { network ->
        val info = runCatching { manager?.getNetworkInfo(network) }.getOrNull()
        "${network.networkHandle}:${info?.typeName ?: "?"}:${info?.state ?: "?"}"
    }.ifEmpty { "none" }
    val rx = runCatching { TrafficStats.getUidRxBytes(Process.myUid()) }.getOrDefault(-1L)
    return netInfoLine(rows, rx)
}

/** The blocking-network settings, from Global first and System second; unset reads as empty. */
internal fun Context.netSettings(): Map<String, String> = NET_BLOCK_SETTINGS.associateWith { key ->
    runCatching { Settings.Global.getString(contentResolver, key) }.getOrNull()
        ?: runCatching { Settings.System.getString(contentResolver, key) }.getOrNull()
        ?: ""
}
