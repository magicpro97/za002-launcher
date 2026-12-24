package com.magicpro97.za002launcher.domain.weather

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

/** The app's own uid was denied a socket by the ROM; one line per chunk, not one per retry. */
internal fun weatherOfflineLine(uid: Int, noGid: Boolean = false): String =
    if (noGid) "weather net=no_aid_inet uid=$uid" else "weather net=eperm uid=$uid"

/** One weather call over the network it was bound to (`bind`) or the default one (`direct`). */
internal fun weatherViaLine(via: String, temp: String): String = "weather via=$via ok=$temp"

/** The same call failed: which transport it went over, and the exception verbatim. */
internal fun weatherViaFailLine(via: String, error: Throwable): String =
    "weather via=$via failed ${error.javaClass.name}: ${error.message}"

/** How old a cached reading is, in the card's own words. */
internal fun cacheNote(ageMs: Long): String = when {
    ageMs < 120_000L -> "vừa xong"
    ageMs < 3_600_000L -> "${ageMs / 60_000L} phút trước"
    ageMs < 24 * 3_600_000L -> "${ageMs / 3_600_000L} giờ trước"
    else -> "${ageMs / (24 * 3_600_000L)} ngày trước"
}
