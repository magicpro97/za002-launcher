package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.carModel
import androidx.compose.runtime.Immutable
import java.io.File

/** Hard ceiling on one imported model; larger files are refused rather than risking a 4 GB unit. */
internal const val MODEL_MAX_BYTES = 8L * 1024 * 1024

/** Long side an imported image is subsampled to (the slot is ~240 px; 512 keeps it crisp). */
internal const val MODEL_TARGET_PX = 512

/** How long both speed tiles keep the last reading after both sources go quiet. */
internal const val SPEED_HOLD_MS = 10_000L

/** An image the owner imported: [id] names the stored file, [name] is shown back to the owner. */
@Immutable
data class ImportedModel(val id: String, val name: String)

/** File name on disk for an imported model, under the app's own `filesDir/models/`. */
internal fun importedFileName(id: String): String = "$id.img"

/** True when [size] bytes fits the model ceiling; empty files are refused too. */
internal fun modelSizeOk(size: Long): Boolean = size in 1..MODEL_MAX_BYTES

/**
 * Power-of-two `inSampleSize` that brings a [w]x[h] image to roughly [target] px on its long side,
 * so a huge camera photo decodes small instead of OOM-killing a 4 GB unit whose slot is ~240 px.
 */
internal fun inSampleSizeFor(w: Int, h: Int, target: Int = MODEL_TARGET_PX): Int {
    if (w <= 0 || h <= 0 || target <= 0) return 1
    var s = 1
    while (maxOf(w, h) / (s * 2) >= target) s *= 2
    return s
}

/**
 * The saved model id when it names a still-imported model, else the built-in model for the id
 * (unknown ids fall back to the first). Keeps the selection valid across deletes and reboots.
 */
internal fun resolveModelId(saved: String?, imported: List<ImportedModel>): String =
    saved?.takeIf { id -> imported.any { it.id == id } } ?: carModel(saved ?: "").id

/** The stored file for an imported model under [dir]. */
internal fun importedFile(dir: File, model: ImportedModel): File = File(dir, importedFileName(model.id))

/** One import per line: `<id>\t<base64 name>`. Pure so a JVM test pins the round trip. */
internal fun encodeImportedModels(models: List<ImportedModel>): String =
    models.joinToString("\n") { it.id + "\t" + b64(it.name) }

/** Parse [raw] back into the list; a corrupt line is dropped, never thrown. */
internal fun decodeImportedModels(raw: String?): List<ImportedModel> =
    raw.orEmpty().lineSequence().mapNotNull { line ->
        val tab = line.indexOf('\t')
        if (tab <= 0) return@mapNotNull null
        val id = line.substring(0, tab)
        val name = b64d(line.substring(tab + 1)) ?: return@mapNotNull null
        if (id.isBlank()) null else ImportedModel(id, name)
    }.toList()

private fun b64(s: String): String =
    java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))

private fun b64d(s: String): String? = try {
    String(java.util.Base64.getUrlDecoder().decode(s), Charsets.UTF_8)
} catch (e: IllegalArgumentException) {
    null
}

/**
 * The one speed both tiles read: CAN wins, GPS is only the fallback, and the last number stays for
 * [holdMs] after both sources go quiet, then the tiles draw nothing - never a fabricated 0.
 *
 * Pure: the caller passes the clock, so the hold rule is unit-tested without an Android runtime.
 */
internal class SpeedHold(private val holdMs: Long = SPEED_HOLD_MS) {
    private var last: Int? = null
    private var lastAtMs = 0L

    /** Feed the newest CAN/GPS pair at [nowMs]; returns the number to render now. */
    fun sample(can: Int?, gps: Int?, nowMs: Long): Int? {
        (can ?: gps)?.let {
            last = it
            lastAtMs = nowMs
        }
        return display(nowMs)
    }

    /** The number to render at [nowMs]; null once the held value is older than the hold window. */
    fun display(nowMs: Long): Int? = last?.takeIf { nowMs - lastAtMs <= holdMs }
}
