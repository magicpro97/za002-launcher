package com.magicpro97.za002launcher.data.usb

import com.magicpro97.za002launcher.data.adas.AdasInputs
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.signals.TurnSignals
import com.magicpro97.za002launcher.data.speed.UsbSpeed
import com.magicpro97.za002launcher.domain.Vf3CanFrame
import com.magicpro97.za002launcher.domain.Vf3Plausibility
import javax.inject.Inject
import javax.inject.Singleton

/** Hands each decoded USB frame to the owner of every signal it carries, always in the same order. */
@Singleton
internal class UsbFrameRouter @Inject constructor(
    private val speed: UsbSpeed,
    private val signals: TurnSignals,
    private val lock: DrivingLock,
    private val adas: AdasInputs,
    private val gear: GearSource,
) {
    /** The reader whose frames are with the owners now. Only it may clear them; null once cleared. */
    @Volatile private var writer: Any? = null

    /** One per USB reader: its frames are confirmed against each other, never against another reader's. */
    inner class Session {
        private val plausibility = Vf3Plausibility()
        private var lastRawGear: String? = null

        /** True while the owners hold this reader's data. */
        val live: Boolean get() = writer === this
        val rejects: Long get() = plausibility.rejects

        /** Returns the filtered frame, or null while a single frame is not yet confirmed. The first raw R reverses at once. */
        fun accept(raw: Vf3CanFrame, radarFront: Int, radarRear: Int, now: Long, onGear: (String?) -> Unit): Vf3CanFrame? {
            val filtered = plausibility.accept(raw, now)
            writer = this
            lock.updateDriving(raw, filtered, now)
            val previousRawGear = lastRawGear
            lastRawGear = raw.gear
            if (raw.gear == "R") gear.gear = "R"
            val parsed = filtered ?: return null
            lock.updateParkedFrame(parsed.gear.takeIf { raw.gear == it }, maxOf(raw.speedKmh, parsed.speedKmh), now)
            adas.updateLaneDriving(parsed, now)
            speed.update(parsed.speedKmh)
            signals.update(left = parsed.turnLeft && !parsed.hazard, right = parsed.turnRight && !parsed.hazard)
            if (raw.gear != "R" && (gear.gear != "R" || previousRawGear == raw.gear)) {
                gear.gear = parsed.gear
            }
            onGear(if (gear.reversing) "R" else parsed.gear)
            adas.updateNearField(
                radarFront,
                radarRear,
                if (gear.reversing) "R" else parsed.gear,
                maxOf(raw.speedKmh, parsed.speedKmh),
                now,
            )
            return parsed
        }

        /** The next frame has to be confirmed again. */
        fun restart() {
            plausibility.reset()
            lastRawGear = null
        }

        fun clear() {
            if (live) this@UsbFrameRouter.clear()
        }
    }

    fun clear() {
        writer = null
        adas.clear()
        lock.clear()
        speed.update(null)
        signals.update(left = false, right = false)
        gear.gear = null
    }
}
