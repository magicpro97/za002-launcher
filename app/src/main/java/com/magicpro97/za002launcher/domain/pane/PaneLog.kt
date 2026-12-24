package com.magicpro97.za002launcher.domain.pane

import kotlinx.coroutines.launch

/** One tap that can open another app: the component and the route inside the launcher. */
internal fun paneTapLine(pkg: String?, act: String?, path: String): String =
    "pane tap ${if (pkg == null) "none" else "$pkg/$act"} path=$path"

/** What this build can do with windows, measured once at start instead of assumed. */
internal fun paneFeatureLine(freeform: Boolean, secondaryDisplays: Boolean): String =
    "pane features freeform=$freeform secondaryDisplays=$secondaryDisplays embed=removed:" +
        "ActivityView.StateCallback is an abstract class a Proxy cannot implement"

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
