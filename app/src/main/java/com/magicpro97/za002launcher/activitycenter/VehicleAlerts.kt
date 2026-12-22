package com.magicpro97.za002launcher.activitycenter

internal object VehicleAlerts {
    const val DISK_BYTES = 2L * 1024 * 1024 * 1024
    private const val WINDOW_MS = 300_000L
    private const val CLEAR_MS = 30_000L

    enum class Id { TPMS_DROP, BATTERY_12V, THERMAL, DISK_LOW }
    enum class Severity { WARN, CRITICAL }
    data class Alert(val id: Id, val title: String, val body: String, val severity: Severity)

    // A missing poll breaks both streaks. It cannot prove recovery.
    data class Streak(val count: Int = 0, val latched: Boolean = false, val normalSince: Long? = null) {
        fun active(now: Long) = latched && (normalSince == null || now - normalSince < CLEAR_MS)

        fun next(now: Long, bad: Boolean?): Streak = when (bad) {
            true -> Streak((count + 1).coerceAtMost(3), latched || count >= 2)
            false -> Streak(0, active(now), normalSince ?: now)
            null -> Streak(0, latched)
        }
    }

    data class Sample(val at: Long, val kPa: Map<WheelPosition, Int>)

    data class Readings(
        val history: List<Sample> = emptyList(),
        val tires: Map<WheelPosition, Streak> = emptyMap(),
        val battery: Streak = Streak(),
        val thermal: Streak = Streak(),
        val disk: Streak = Streak(),
    ) {
        fun poll(now: Long, health: VehicleHealthSnapshot, kPa: Map<WheelPosition, Int>, free: Long?): Readings {
            val prior = history.filter { now - it.at <= WINDOW_MS }
            val valid = kPa.filterValues { it > 0 }
            val wheels = WheelPosition.entries.associateWith { wheel ->
                val bad = valid[wheel]?.let { pressure ->
                    val mean = prior.mapNotNull { it.kPa[wheel] }.average()
                    pressure < 180 || mean - pressure > 30
                }
                (tires[wheel] ?: Streak()).next(now, bad)
            }
            return Readings(
                prior + Sample(now, valid),
                wheels,
                battery.next(now, health.battery12v.level.takeUnless { it == Battery12vLevel.UNKNOWN }
                    ?.let { it == Battery12vLevel.LOW }),
                thermal.next(now, health.thermal.level.takeUnless { it == ThermalLevel.UNKNOWN }
                    ?.let { it == ThermalLevel.HOT }),
                disk.next(now, free?.takeIf { it >= 0 }?.let { it < DISK_BYTES }),
            )
        }
    }

    fun evaluate(now: Long, readings: Readings): List<Alert> = buildList {
        val tires = readings.tires.filterValues { it.active(now) }.keys
        if (tires.isNotEmpty()) add(Alert(Id.TPMS_DROP, "Áp suất lốp thấp hoặc giảm nhanh",
            tires.joinToString { it.labelVi }, Severity.CRITICAL))
        if (readings.battery.active(now)) add(Alert(Id.BATTERY_12V, "Ắc quy 12 V yếu",
            "Kiểm tra điện áp ắc quy.", Severity.WARN))
        if (readings.thermal.active(now)) add(Alert(Id.THERMAL, "Màn hình trung tâm quá nóng",
            "Nhiệt độ thiết bị cao.", Severity.CRITICAL))
        if (readings.disk.active(now)) add(Alert(Id.DISK_LOW, "Bộ nhớ sắp đầy",
            "Còn dưới 2 GB trống. Tạm dừng ghi hành trình.", Severity.WARN))
    }
}
