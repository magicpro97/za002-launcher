package com.magicpro97.za002launcher.domain.pane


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

/** Attempt B: the old path, which also names the @hide freeform windowing mode. */
internal fun paneLaunchLine(l: Int, t: Int, r: Int, b: Int, reflection: String, reason: String?): String =
    "pane B freeform-mode bounds=$l,$t,$r,$b reflection=$reflection" +
        (reason?.let { " reason=$it" } ?: "")

/** 1.5 s after an attempt: still focused means the app sits in a window, not full screen. */
internal fun paneAttemptLine(stage: String, focused: Boolean): String =
    "pane $stage ${if (focused) "ok" else "fullscreen"}"

/** The full-screen launch, with the reason it could not be a pane on this unit. */
internal fun paneFallbackLine(why: String): String = "pane fallback fullscreen why=$why"

/** The route one pane launch took, its rect and, behind `why`, the reason or the @hide verdict. */
internal fun paneModeLine(mode: String, why: String, l: Int, t: Int, r: Int, b: Int): String =
    "pane mode=$mode why=$why rect=$l,$t,$r,$b"

/**
 * The vendor window-service broadcast HLauncher's Workspace sends around a pane: `start` before the
 * activity starts, `move` once it is up, `stop` when the launcher comes back with no pane left.
 */
internal fun paneBcastLine(step: String): String = "pane bcast $step"

/** 1.2 s after a pane start the launcher still has focus, so the window never came up. */
internal fun paneNofocusLine(from: String, attempt: Int): String = "pane nofocus try=$attempt from=$from"
