package com.magicpro97.za002launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toBitmap
import com.magicpro97.za002launcher.SKIN_ACTIVITIES
import com.magicpro97.za002launcher.domain.quickapps.NAV_PACKAGES
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

/**
 * One grid tile: a package, its launching component, and its pre-decoded [iconBitmap] (decoded once
 * on `Dispatchers.IO` so Compose never runs `Drawable.toBitmap()` on the main thread during
 * scrolling or recomposition).
 */
data class AppEntry(
    val packageName: String,
    val label: String,
    val component: ComponentName?,
    val icon: Drawable? = null,
    val iconBitmap: Bitmap? = null,
)

interface AppGridRepository {
    suspend fun loadTiles(): List<AppEntry>
    fun mainActivity(pkg: String): ActivityInfo?
    fun findNavigationComponent(): ComponentName?
    fun findCalendarComponent(): ComponentName?
    fun find360Component(): ComponentName?
    fun isLaunchable(pkg: String): Boolean
}

internal class DefaultAppGridRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AppGridRepository {

    private val appContext = context.applicationContext
    private val pm = appContext.packageManager

    override suspend fun loadTiles(): List<AppEntry> = withContext(ioDispatcher) {
        PINNED.mapNotNull { (pkg, label) -> pinnedTile(pkg, label).takeIf { it.component != null } } +
            installedApps().filter { entry -> PINNED.none { it.first == entry.packageName } }
    }

    override fun mainActivity(pkg: String): ActivityInfo? {
        val all = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg),
            0,
        ).map { it.activityInfo }
        val chosen = mainScreen(all.map { it.name }) ?: return null
        return all.first { it.name == chosen }
    }

    override fun findNavigationComponent(): ComponentName? {
        for (pkg in NAV_PACKAGES) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
            val info = pm.queryIntentActivities(intent, 0).firstOrNull()?.activityInfo
            if (info != null) return ComponentName(info.packageName, info.name)
        }
        return null
    }

    override fun findCalendarComponent(): ComponentName? =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR).resolveActivity(pm)

    override fun find360Component(): ComponentName? {
        val info = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(CAM360_PACKAGE),
            0,
        ).firstOrNull()?.activityInfo
            ?: pm.queryIntentActivities(
                Intent(Intent.ACTION_VIEW).setPackage(CAM360_PACKAGE),
                0,
            ).firstOrNull()?.activityInfo
        return info?.let { ComponentName(it.packageName, it.name) }
    }

    override fun isLaunchable(pkg: String): Boolean = pm.getLaunchIntentForPackage(pkg) != null

    private fun pinnedTile(pkg: String, label: String): AppEntry {
        val component = pm.getLaunchIntentForPackage(pkg)?.component
        val raw = component?.let { runCatching { pm.getApplicationIcon(pkg) }.getOrNull() }
        val bmp = raw?.toScaledIconBitmap()
        return AppEntry(pkg, label, component, icon = null, iconBitmap = bmp)
    }

    private fun installedApps(): List<AppEntry> {
        val collator = Collator.getInstance(Locale.forLanguageTag("vi-VN"))
            .apply { strength = Collator.PRIMARY }
        val seen = HashSet<String>()
        val candidates = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            0,
        ).asSequence()
            .map { it.activityInfo }
            .filter { it.packageName != appContext.packageName && seen.add(it.packageName) }
            .map { info ->
                val rawIcon = runCatching { info.loadIcon(pm) }.getOrNull()
                val bmp = rawIcon?.toScaledIconBitmap()
                DecodedEntry(
                    entry = AppEntry(
                        packageName = info.packageName,
                        label = info.loadLabel(pm).toString().ifBlank { info.packageName },
                        component = ComponentName(info.packageName, info.name),
                        icon = null,
                        iconBitmap = bmp,
                    ),
                    bitmap = bmp,
                )
            }
            .sortedWith(compareBy(collator) { it.entry.label })
            .toList()
        return candidates.oneTilePerApp()
    }

    private fun List<DecodedEntry>.oneTilePerApp(): List<AppEntry> {
        val kept = mutableListOf<DecodedEntry>()
        for (candidate in this) {
            val icon = candidate.bitmap
            val twin = kept.any { prev ->
                prev.entry.label == candidate.entry.label && icon != null && prev.bitmap != null && icon.sameAs(prev.bitmap)
            }
            if (!twin) kept.add(candidate)
        }
        return kept.map { it.entry }
    }

    private fun Drawable.toScaledIconBitmap(): Bitmap? = runCatching {
        toBitmap(width = ICON_DECODE_PX, height = ICON_DECODE_PX, config = Bitmap.Config.ARGB_8888)
    }.getOrNull()

    private class DecodedEntry(val entry: AppEntry, val bitmap: Bitmap?)

    internal companion object {
        private const val ICON_DECODE_PX = 96
        const val CAM360_PACKAGE = "ivicar.cn.ivicaravm"
        val PINNED = listOf(
            "com.google.android.apps.youtube.music" to "YouTube Music",
            "com.apple.android.music" to "Apple Music",
        )
    }
}

/**
 * Which of a package's MAIN+LAUNCHER activities to open: the app's own screen, i.e. the first whose
 * class name is not a skin / widget / config screen.
 */
internal fun mainScreen(names: List<String>): String? =
    names.firstOrNull { name -> SKIN_ACTIVITIES.none { name.contains(it, ignoreCase = true) } }
        ?: names.firstOrNull()
