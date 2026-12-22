package com.magicpro97.za002launcher.domain

import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/**
 * Vietnamese lunar date (âm lịch) for a solar day, computed locally with Hồ Ngọc Đức's algorithm
 * (the one behind lichvan.vn / "Âm lịch Việt Nam"): new moons from Meeus' approximation, the leap
 * month taken from the sun's longitude at each new moon, and UTC+7 as the meridian - Vietnam's own,
 * not the UTC+8 the Chinese calendar uses. No network, no table.
 */
internal data class LunarDate(val day: Int, val month: Int, val year: Int, val leap: Boolean)

/** Vietnam's meridian, the timezone the month boundaries are drawn in. */
private const val TZ = 7.0

/** The month-start day number used by the algorithm's epoch (JD of 1900-01-01 + 0.5 days). */
private const val EPOCH = 2415021.076998695

private const val SYNODIC_MONTH = 29.530588853

internal fun LocalDate.toLunar(): LunarDate {
    val dayNumber = jdFromDate(dayOfMonth, monthValue, year)
    val k = floor((dayNumber - EPOCH) / SYNODIC_MONTH).toInt()
    var monthStart = newMoonDay(k + 1)
    if (monthStart > dayNumber) monthStart = newMoonDay(k)

    var a11 = lunarMonth11(year)
    var b11 = a11
    var lunarYear = year
    if (a11 >= monthStart) {
        a11 = lunarMonth11(year - 1)
    } else {
        lunarYear = year + 1
        b11 = lunarMonth11(year + 1)
    }

    val lunarDay = dayNumber - monthStart + 1
    val diff = (monthStart - a11) / 29
    var leap = false
    var lunarMonth = diff + 11
    if (b11 - a11 > 365) {
        val leapMonthDiff = leapMonthOffset(a11)
        if (diff >= leapMonthDiff) {
            lunarMonth = diff + 10
            if (diff == leapMonthDiff) leap = true
        }
    }
    if (lunarMonth > 12) lunarMonth -= 12
    if (lunarMonth >= 11 && diff < 4) lunarYear -= 1
    return LunarDate(lunarDay, lunarMonth, lunarYear, leap)
}

/**
 * The calendar card prints the lunar day under the solar one; on the first of a lunar month it also
 * names the month, so a month boundary is visible without counting.
 */
internal fun LocalDate.lunarLabel(): String {
    val lunar = toLunar()
    return if (lunar.day == 1) "1/${lunar.month}${if (lunar.leap) "n" else ""}" else lunar.day.toString()
}

private fun jdFromDate(dd: Int, mm: Int, yy: Int): Int {
    val a = (14 - mm) / 12
    val y = yy + 4800 - a
    val m = mm + 12 * a - 3
    var jd = dd + (153 * m + 2) / 5 + 365 * y + y / 4 - y / 100 + y / 400 - 32045
    if (jd < 2299161) jd = dd + (153 * m + 2) / 5 + 365 * y + y / 4 - 32083
    return jd
}

/** The Julian day of the k-th new moon after 1900-01-01, Meeus chapter 49. */
private fun newMoon(k: Int): Double {
    val t = k / 1236.85
    val t2 = t * t
    val t3 = t2 * t
    val dr = PI / 180
    var jd = 2415020.75933 + SYNODIC_MONTH * k + 0.0001178 * t2 - 0.000000155 * t3
    jd += 0.00033 * sin((166.56 + 132.87 * t - 0.009173 * t2) * dr)
    val m = 359.2242 + 29.10535608 * k - 0.0000333 * t2 - 0.00000347 * t3
    val mpr = 306.0253 + 385.81691806 * k + 0.0107306 * t2 + 0.00001236 * t3
    val f = 21.2964 + 390.67050646 * k - 0.0016528 * t2 - 0.00000239 * t3
    var c1 = (0.1734 - 0.000393 * t) * sin(m * dr) + 0.0021 * sin(2 * dr * m)
    c1 -= 0.4068 * sin(mpr * dr) + 0.0161 * sin(2 * dr * mpr)
    c1 -= 0.0004 * sin(3 * dr * mpr) - 0.0104 * sin(2 * dr * f)
    c1 -= 0.0051 * sin(dr * (m + mpr)) + 0.0074 * sin(dr * (m - mpr))
    c1 -= 0.0004 * sin(dr * (2 * f + m)) - 0.0004 * sin(dr * (2 * f - m))
    c1 -= 0.0006 * sin(dr * (2 * f + mpr)) + 0.0010 * sin(dr * (2 * f - mpr))
    c1 += 0.0005 * sin(dr * (2 * mpr + m))
    val deltaT = if (t < -11) {
        0.001 + 0.000839 * t + 0.0002261 * t2 - 0.00000845 * t3 - 0.000000081 * t * t3
    } else {
        -0.000278 + 0.000265 * t + 0.000262 * t2
    }
    return jd + c1 - deltaT
}

private fun newMoonDay(k: Int): Int = floor(newMoon(k) + 0.5 + TZ / 24).toInt()

/** Sun's longitude at the start of a lunar day, in 1/12 of a circle (0 = xuân phân). */
private fun sunLongitude(dayNumber: Int): Int {
    val jdn = dayNumber - 0.5 - TZ / 24
    val t = (jdn - 2451545.0) / 36525
    val t2 = t * t
    val dr = PI / 180
    val m = 357.52910 + 35999.05030 * t - 0.0001559 * t2 - 0.00000048 * t * t2
    val l0 = 280.46645 + 36000.76983 * t + 0.0003032 * t2
    var dl = (1.914600 - 0.004817 * t - 0.000014 * t2) * sin(dr * m)
    dl += (0.019993 - 0.000101 * t) * sin(2 * dr * m) + 0.000290 * sin(3 * dr * m)
    var l = (l0 + dl) * dr
    l -= 2 * PI * floor(l / (2 * PI))
    return floor(l / PI * 6).toInt()
}

/** Julian day of the first day of lunar month 11 of the given solar year. */
private fun lunarMonth11(year: Int): Int {
    val off = jdFromDate(31, 12, year) - 2415021
    val k = floor(off / SYNODIC_MONTH).toInt()
    var nm = newMoonDay(k)
    if (sunLongitude(nm) >= 9) nm = newMoonDay(k - 1)
    return nm
}

/** Offset of the leap month after the month 11 whose start is [a11]; 14 means no leap month. */
private fun leapMonthOffset(a11: Int): Int {
    val k = floor((a11 - EPOCH) / SYNODIC_MONTH + 0.5).toInt()
    var last = 0
    var i = 1
    var arc = sunLongitude(newMoonDay(k + i))
    do {
        last = arc
        i++
        arc = sunLongitude(newMoonDay(k + i))
    } while (arc != last && i < 14)
    return i - 1
}
