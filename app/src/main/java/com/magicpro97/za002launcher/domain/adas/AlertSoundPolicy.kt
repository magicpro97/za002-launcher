package com.magicpro97.za002launcher.domain.adas

/** Why an alert was or was not heard; the car log counts these. */
internal enum class SoundOutcome { PLAY, OFF, FAR, ONE_LOOK, STANDING, SAME_CAR, RATE }

/**
 * When an alert makes a sound. A vehicle beside the car beeps once and again only after its side has been empty
 * for [SIDE_CLEAR_MS]; with the turn signal towards it, it beeps like any other danger. What was seen in a
 * single look (oncoming traffic, parked cars going by) is shown but stays silent.
 */
internal class AlertSoundPolicy(private val limiter: AdasAlertRateLimiter = AdasAlertRateLimiter()) {
    private val sideSeenMs = HashMap<SurroundSide, Long>()
    private val sideBeeped = HashSet<SurroundSide>()
    private var lastLaneEpisode: Long? = null

    fun decide(alert: AdasEmergencyAlert, nowMs: Long, soundOn: Boolean, standing: Boolean): SoundOutcome {
        val side = alert.side
        if (side != null) {
            if (nowMs - (sideSeenMs.put(side, nowMs) ?: Long.MIN_VALUE / 2) > SIDE_CLEAR_MS) sideBeeped -= side
        }
        if (!soundOn) return SoundOutcome.OFF
        if (alert.kind == AdasAlertKind.LANE_DEPARTURE) {
            val episode = alert.laneEpisodeAtMs ?: return SoundOutcome.RATE
            if (episode == lastLaneEpisode || nowMs - episode > 1_000L) return SoundOutcome.RATE
            lastLaneEpisode = episode
            return SoundOutcome.PLAY
        }
        if (side != null && !alert.signal) {
            if (side in sideBeeped) return SoundOutcome.SAME_CAR
            if (standing) return SoundOutcome.STANDING
            if (!alert.staying) return SoundOutcome.ONE_LOOK
        }
        if (!limiter.shouldBeep(alert.kind, nowMs)) return SoundOutcome.RATE
        if (side != null) sideBeeped += side
        return SoundOutcome.PLAY
    }

    private companion object {
        const val SIDE_CLEAR_MS = 4_000L
    }
}
