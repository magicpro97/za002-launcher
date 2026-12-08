package com.magicpro97.za002launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.lang.reflect.Proxy
import kotlin.math.roundToInt

/**
 * One app running inside the launcher pane.
 *
 * The host is the platform's own embedded activity container, `android.app.ActivityView` - the same
 * view the stock launchers use - reached by reflection because it is @SystemApi and not in the
 * public SDK, even though it has shipped since API 29. The launching activity has to be resizable;
 * this app never falls back to a full-screen launch, because the owner asked for the app to stay
 * inside the pane.
 */
internal class AppHost(val view: View, private val start: (Intent) -> Unit, private val release: () -> Unit) {

    private var ready = false
    private var pending: Intent? = null

    /** Called from the ActivityView's StateCallback, on the main thread, once the display exists. */
    internal fun onReady() {
        ready = true
        pending?.let { intent ->
            pending = null
            start(intent)
        }
    }

    /** Hand the pane's own launch intent to the host; it waits for the display when not up yet. */
    fun launch(intent: Intent) {
        if (ready) start(intent) else pending = intent
    }

    fun close() = release()
}

/** What the pane shows while the host is being built, and when the platform refuses it. */
internal sealed interface PaneState {
    data object Starting : PaneState

    /** The refusal, verbatim: class name and message of what the platform threw. */
    data class Refused(val reason: String) : PaneState

    data class Ready(val host: AppHost) : PaneState
}

/**
 * Builds an ActivityView for this app and points it at [component].
 *
 * Everything is guarded: the same virtual-display call the view makes internally is tried first, so
 * a platform that refuses a non-system app is reported with its own exception instead of crashing
 * later inside the framework's surface callback.
 */
internal fun Context.startAppHost(component: ComponentName): PaneState {
    paneRefusal()?.let { reason ->
        Log.w(CAR_LOG, "app pane unavailable: $reason")
        return PaneState.Refused(reason)
    }
    val host = try {
        val cls = Class.forName("android.app.ActivityView")
        val view = cls.getConstructor(Context::class.java).newInstance(this) as View
        val callbackClass = Class.forName("android.app.ActivityView\$StateCallback")
        var pending: AppHost? = null
        val callback = Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { _, method, _ ->
            if (method.name == "onActivityViewReady") pending?.onReady()
            null
        }
        cls.getMethod("setCallback", callbackClass).invoke(view, callback)
        val startMethod = cls.getMethod("startActivity", Intent::class.java)
        val releaseMethod = cls.getMethod("release")
        AppHost(
            view,
            start = { intent -> startMethod.invoke(view, intent) },
            release = { runCatching { releaseMethod.invoke(view) } },
        ).also { pending = it }
    } catch (e: Throwable) {
        val reason = "${e.javaClass.name}: ${e.message}"
        Log.w(CAR_LOG, "app pane unavailable: $reason", e)
        return PaneState.Refused(reason)
    }
    host.launch(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(component)
            // The host starts the activity on its own virtual display, which is a new task.
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    return PaneState.Ready(host)
}

/**
 * Why this app cannot host another app in [AppPane], or null when it can. Two gates:
 *
 * - the platform class: `android.app.ActivityView` is @SystemApi, and some images (the API 36
 *   emulator) do not ship it at all;
 * - the permission gate it hits when it creates its display: DisplayManager refuses a
 *   projection-less public virtual display to an app without CAPTURE_VIDEO_OUTPUT, and that throw
 *   happens inside a surface callback the app cannot catch, so it is probed here as a value.
 */
internal fun Context.paneRefusal(): String? {
    try {
        Class.forName("android.app.ActivityView")
    } catch (e: Throwable) {
        return "${e.javaClass.name}: ${e.message}"
    }
    return probeRefusal()
}

private fun Context.probeRefusal(): String? = try {
    val manager = getSystemService(DisplayManager::class.java)
    when {
        manager == null -> "no DisplayManager"
        else -> {
            val probe = manager.createVirtualDisplay(
                "za002-app-pane-probe", 8, 8, resources.displayMetrics.densityDpi, null,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
            )
            probe?.release()
            if (probe == null) "createVirtualDisplay returned null" else null
        }
    }
} catch (e: Throwable) {
    "${e.javaClass.name}: ${e.message}"
}

/**
 * The grid pane in physical pixels, for a freeform launch. [Home] geometry is in dp at the panel's
 * density (160 on the unit), and `setLaunchBounds` wants real pixels, so scale by the running
 * display's density rather than assuming the unit's.
 *
 * x from the rail's right edge to the grid's, y over the whole panel height: the same rect the
 * Compose pane occupies, so the window lands exactly on the empty column and the rail/chrome stay
 * visible around it.
 */
internal fun paneEdges(density: Float): IntArray = intArrayOf(
    (Home.RAIL * density).roundToInt(),
    0,
    ((Home.RAIL + Home.GRID) * density).roundToInt(),
    (Home.H * density).roundToInt(),
)

/** [paneEdges] as the Rect `setLaunchBounds` takes. */
internal fun paneBounds(density: Float): Rect =
    paneEdges(density).let { Rect(it[0], it[1], it[2], it[3]) }

/**
 * The widget column in physical pixels: the same rect the Compose widget column occupies
 * (`Home.RAIL + Home.GRID + Home.CAR` wide, [Home.COL] across, full height), so an app opened from
 * the grid takes that column whole and the car pane stays visible beside it.
 * Same density scaling as [paneEdges].
 */
internal fun columnEdges(density: Float): IntArray = intArrayOf(
    ((Home.RAIL + Home.GRID + Home.CAR) * density).roundToInt(),
    0,
    ((Home.RAIL + Home.GRID + Home.CAR + Home.COL) * density).roundToInt(),
    (Home.COLUMN_H * density).roundToInt(),
)

/** [columnEdges] as the Rect `setLaunchBounds` takes. */
internal fun columnBounds(density: Float): Rect =
    columnEdges(density).let { Rect(it[0], it[1], it[2], it[3]) }

/**
 * A pane-sized window onto another app. Compose draws nothing here when the platform refuses; it
 * prints the refusal and leaves the grid underneath intact.
 */
@Composable
internal fun AppPane(component: ComponentName, modifier: Modifier, onExit: () -> Unit) {
    val context = LocalContext.current
    var state by remember(component) { mutableStateOf<PaneState>(PaneState.Starting) }
    LaunchedEffect(component) { state = context.startAppHost(component) }
    DisposableEffect(component) {
        onDispose { (state as? PaneState.Ready)?.host?.close() }
    }
    Box(modifier.background(Color(AndroidColor.rgb(17, 26, 43)))) {
        when (val pane = state) {
            PaneState.Starting -> Unit
            is PaneState.Refused -> Text(
                "Không nhúng được ${component.packageName}:\n${pane.reason}",
                color = Color(0xFFE6E8EC), fontSize = 14.sp,
                modifier = Modifier.padding(12.dp),
            )
            is PaneState.Ready -> AndroidView(factory = { pane.host.view }, modifier = Modifier.matchParentSize())
        }
        // A small exit chip in the corner: the app itself never draws one for us.
        Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp)
                .background(Color(0xCC3E4759), RoundedCornerShape(6.dp))
                .clickable(onClick = onExit)
                .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text("✕", color = Color.White, fontSize = 16.sp)
        }
    }
}
