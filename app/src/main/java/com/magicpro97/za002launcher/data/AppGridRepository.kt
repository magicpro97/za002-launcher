package com.magicpro97.za002launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.drawable.Drawable
import androidx.compose.runtime.Immutable
import androidx.core.graphics.drawable.toBitmap
import com.magicpro97.za002launcher.mainScreen
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

/** One grid tile: a package, its launching component, and its icon. */
@Immutable
internal data class AppEntry(
    val packageName: String,
    val label: String,
    val component: ComponentName?,
    val icon: Drawable?,
)

internal interface AppGridRepository {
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
        val icon = component?.let { runCatching { pm.getApplicationIcon(pkg) }.getOrNull() }
        return AppEntry(pkg, label, component, icon)
    }

    private fun installedApps(): List<AppEntry> {
        val collator = Collator.getInstance(Locale.forLanguageTag("vi-VN"))
            .apply { strength = Collator.PRIMARY }
        val seen = HashSet<String>()
        return pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            0,
        ).asSequence()
            .map { it.activityInfo }
            .filter { it.packageName != appContext.packageName && seen.add(it.packageName) }
            .map {
                AppEntry(
                    packageName = it.packageName,
                    label = it.loadLabel(pm).toString().ifBlank { it.packageName },
                    component = ComponentName(it.packageName, it.name),
                    icon = it.loadIcon(pm),
                )
            }
            .sortedWith(compareBy(collator) { it.label })
            .toList()
            .oneTilePerApp()
    }

    private fun List<AppEntry>.oneTilePerApp(): List<AppEntry> {
        val bitmaps = associateWith { entry ->
            entry.icon?.let { runCatching { it.toBitmap() }.getOrNull() }
        }
        val tiles = mutableListOf<AppEntry>()
        for (entry in this) {
            val icon = bitmaps[entry]
            val twin = tiles.any { kept -> kept.label == entry.label && icon != null && icon.sameAs(bitmaps[kept]) }
            if (!twin) tiles.add(entry)
        }
        return tiles
    }

    internal companion object {
        const val RADIO_PACKAGE = "com.hcn.autoradio"
        const val CAM360_PACKAGE = "ivicar.cn.ivicaravm"
        val NAV_PACKAGES = listOf("com.autonavi.amapauto", "com.google.android.apps.maps")
        val PINNED = listOf(
            "com.google.android.apps.youtube.music" to "YouTube Music",
            "com.apple.android.music" to "Apple Music",
        )
    }
}
