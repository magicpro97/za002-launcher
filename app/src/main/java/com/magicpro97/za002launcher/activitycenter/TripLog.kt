package com.magicpro97.za002launcher.activitycenter

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.work.OwnedMedia
import android.os.SystemClock
import android.util.Log
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.domain.USB_CAN_STALE_TIMEOUT_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import javax.inject.Inject
import javax.inject.Singleton

internal data class TripSample(
    val elapsed: Long, val epoch: Long, val gear: String?, val speed: Int,
    val volts: Float? = null, val pressures: List<Int>? = null,
) {
    fun line(): String = JSONObject().apply {
        put("e", elapsed)
        put("t", epoch)
        put("g", gear ?: JSONObject.NULL)
        put("s", speed)
        volts?.let { put("v12", it) }
        pressures?.let { put("tp", JSONArray(it)) }
    }.toString() + "\n"
}

internal data class TripSummary(
    val start: TripSample, val end: TripSample, val seconds: Long, val speedSum: Long,
    val maxSpeed: Int, val v12Min: Float?, val v12Max: Float?,
    val tpMin: List<Int>, val tpMax: List<Int>, val canDrops: Int,
) {
    // Each fresh sample represents exactly one second. Compare before rounding.
    val qualifies get() = speedSum >= 180L
    val km get() = (speedSum / 36.0).roundToInt() / 100.0

    fun json(appVersion: Int): JSONObject = JSONObject().apply {
        put("start", start.epoch)
        put("startElapsed", start.elapsed)
        put("end", end.epoch + 1000)
        put("endElapsed", end.elapsed + 1000)
        put("minutes", seconds / 60.0)
        put("km", km)
        put("maxSpeed", maxSpeed)
        put("avgSpeed", speedSum.toDouble() / seconds)
        put("v12Min", v12Min ?: JSONObject.NULL)
        put("v12Max", v12Max ?: JSONObject.NULL)
        put("tpMin", JSONArray(tpMin))
        put("tpMax", JSONArray(tpMax))
        put("canDrops", canDrops)
        put("appVersion", appVersion)
    }
}

// Same bounded fold for live logging and replay. Zero denotes a missing wheel.
private fun TripSummary?.append(sample: TripSample): TripSummary {
    fun pressures(minimum: Boolean) = List(4) { i ->
        val old = (if (minimum) this?.tpMin else this?.tpMax)?.get(i) ?: 0
        val value = sample.pressures?.get(i) ?: 0
        when {
            value == 0 -> old
            old == 0 -> value
            minimum -> minOf(old, value)
            else -> maxOf(old, value)
        }
    }
    return TripSummary(
        this?.start ?: sample, sample, (this?.seconds ?: 0L) + 1,
        (this?.speedSum ?: 0L) + sample.speed, maxOf(this?.maxSpeed ?: 0, sample.speed),
        listOfNotNull(this?.v12Min, sample.volts).minOrNull(),
        listOfNotNull(this?.v12Max, sample.volts).maxOrNull(),
        pressures(true), pressures(false),
        (this?.canDrops ?: 0) + if (this != null && sample.elapsed - end.elapsed > USB_CAN_STALE_TIMEOUT_MS) 1 else 0,
    )
}

internal fun summarizeTrip(samples: List<TripSample>): TripSummary? =
    samples.fold<TripSample, TripSummary?>(null) { trip, sample -> trip.append(sample) }

internal class TripTracker {
    private var trip: TripSummary? = null
    private var lastFrame: Long? = null
    private var parkedSince: Long? = null
    private var drops = 0
    val active get() = trip != null

    private fun finish(): TripSummary? {
        val summary = trip?.takeIf { it.qualifies }?.copy(canDrops = drops)
        trip = null
        parkedSince = null
        drops = 0
        return summary
    }

    fun tick(now: Long, frame: DrivingSample?, sample: (DrivingSample) -> TripSample): TripSummary? {
        // Never integrate the same StateFlow value twice after USB disconnect.
        val fresh = frame?.takeIf { now - it.atMs in 0 until 1000 && it.atMs != lastFrame }
        val gap = (fresh?.atMs ?: now) - (lastFrame ?: now)
        if (fresh == null || gap > USB_CAN_STALE_TIMEOUT_MS) parkedSince = null
        if (active && gap > USB_CAN_STALE_TIMEOUT_MS && (fresh != null || gap > 60_000)) drops++
        val completed = if (gap > 60_000) finish() else null
        if (fresh == null) return completed
        lastFrame = fresh.atMs
        if (fresh.gear == "P" && fresh.speedKmh == 0) {
            val since = parkedSince ?: fresh.atMs
            parkedSince = since
            if (active && fresh.atMs - since >= 30_000) return finish()
        } else {
            parkedSince = null
            if (fresh.gear != null || fresh.speedKmh > 0) trip = trip.append(sample(fresh))
        }
        return completed
    }
}

internal const val TRIP_RESERVE = 4L * 1024 * 1024 * 1024
internal const val TRIP_LIMIT = 30L * 1024 * 1024

internal fun tripBytesToFree(free: Long, logs: Long, incoming: Long, raw: Boolean): Long =
    maxOf(0L, TRIP_RESERVE + incoming - free, logs + (if (raw) incoming else 0L) - TRIP_LIMIT)

internal data class TripFile(val modified: Long, val privateBytes: Long, val delete: () -> Boolean)

internal interface TripReports {
    fun entries(): List<TripFile>
    fun publish(name: String, bytes: ByteArray)
}

private class DownloadReports(context: Context) : TripReports {
    private val path = "Download/za002-launcher/trips/"
    private val resolver = context.contentResolver
    private val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val owned = OwnedMedia(path, context.packageName, pending = false)
    private val summaryName = Regex("""[0-9]+\.json""")

    override fun entries() = buildList {
        resolver.query(collection, arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.DATE_MODIFIED),
            owned.where, owned.args, null)?.use { rows ->
            while (rows.moveToNext()) {
                val name = rows.getString(1) ?: continue
                if (!summaryName.matches(name)) continue
                val uri = ContentUris.withAppendedId(collection, rows.getLong(0))
                add(TripFile(rows.getLong(2) * 1000, 0) { owned.delete(resolver, uri, name) })
            }
        }
    }

    override fun publish(name: String, bytes: ByteArray) {
        val values = ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, name)
            put(MediaColumns.MIME_TYPE, "application/json")
            put(MediaColumns.RELATIVE_PATH, path)
            put(MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Cannot create $name")
        try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IOException("Cannot write $name")
            values.clear()
            values.put(MediaColumns.IS_PENDING, 0)
            if (resolver.update(uri, values, null, null) != 1) throw IOException("Cannot publish $name")
        } catch (failure: Exception) {
            resolver.delete(uri, null, null)
            throw failure
        }
    }
}

internal class TripStorage(private val logs: File, private val summaries: TripReports, private val free: () -> Long) {
    private val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    private val logName = Regex("[0-9]{8}\\.jsonl")

    fun prune(incoming: Long = 0, raw: Boolean = false): Boolean {
        val files = logs.listFiles().orEmpty().filter { it.isFile && logName.matches(it.name) }
        var size = files.sumOf { it.length() }
        var available = free()
        // An unmounted volume can report zero. Do not erase history in that case.
        if (available <= 0) return false
        if (tripBytesToFree(available, size, incoming, raw) == 0L) return true
        val reports = if (available < TRIP_RESERVE + incoming) summaries.entries() else emptyList()
        val rawFiles = files.map { TripFile(it.lastModified(), it.length(), it::delete) }
        for (file in (rawFiles + reports).sortedBy { it.modified }) {
            if (file.privateBytes == 0L && available >= TRIP_RESERVE + incoming) continue
            if (!file.delete()) continue
            size -= file.privateBytes
            available = free()
            if (available <= 0) return false
            if (tripBytesToFree(available, size, incoming, raw) == 0L) return true
        }
        return false
    }

    fun write(sample: TripSample) {
        val bytes = sample.line().toByteArray()
        if (!prune(bytes.size.toLong(), true)) return
        logs.mkdirs()
        File(logs, day.format(Date(sample.epoch)) + ".jsonl").appendBytes(bytes)
    }

    fun write(summary: TripSummary) {
        val bytes = summary.json(BuildConfig.VERSION_CODE).toString().toByteArray()
        if (!prune(bytes.size.toLong())) return
        summaries.publish("${summary.start.epoch}.json", bytes)
    }
}

/** One Hilt `@Singleton`; [HomeViewModel][com.magicpro97.za002launcher.ui.HomeViewModel] gets it injected. */
@Singleton
internal class TripLog @Inject constructor(private val drivingLock: DrivingLock) {
    fun start(ctx: Context, scope: CoroutineScope, health: StateFlow<VehicleHealthSnapshot>,
              tpms: TpmsRepository, diskLow: () -> Boolean): StateFlow<Boolean> {
        val active = MutableStateFlow(false)
        scope.launch(Dispatchers.IO) {
            val sd = File("/sdcard")
            val storage = TripStorage(File(ctx.filesDir, "trips"), DownloadReports(ctx)) { sd.usableSpace }
            val tracker = TripTracker()
            var nextPrune = 0L
            var nextTick = SystemClock.elapsedRealtime()
            while (isActive) {
                val frame = drivingLock.driving.value
                val now = SystemClock.elapsedRealtime()
                var row: TripSample? = null
                val completed = tracker.tick(now, frame) {
                    val wheels = tpms.state.value.wheels
                    val pressures = WheelPosition.entries.map { pos ->
                        wheels[pos]?.pressureBar?.let { bar -> (bar * 100).roundToInt() } ?: 0
                    }.takeIf { values -> values.any { it > 0 } }
                    TripSample(now, System.currentTimeMillis(), it.gear, it.speedKmh,
                        health.value.battery12v.volts, pressures).also { row = it }
                }
                active.value = tracker.active
                try {
                    if (now >= nextPrune) {
                        nextPrune = now + 600_000
                        storage.prune()
                    }
                    if (!diskLow()) {
                        completed?.let(storage::write)
                        row?.let(storage::write)
                    }
                } catch (error: IOException) {
                    Log.w("TripLog", "Trip storage unavailable", error)
                } catch (error: RuntimeException) {
                    Log.w("TripLog", "Trip storage provider failed", error)
                }
                nextTick = if (now - nextTick >= 1000) now + 1000 else nextTick + 1000
                delay((nextTick - SystemClock.elapsedRealtime()).coerceAtLeast(1))
            }
        }
        return active
    }
}
