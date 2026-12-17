package com.magicpro97.za002launcher.camera

internal data class CameraPresentation(val epoch: Long, val sequence: Long, val atMs: Long)

internal enum class CameraFreshness { WAITING, LIVE, LOST }

internal class CameraFreshnessWatchdog {
    private var requestedAt = 0L
    private var target: Any? = null
    private var epoch = -1L
    private var last = 0L
    private var sequence = 0L
    private var recoveryFrames = 0
    private var status = CameraFreshness.WAITING

    fun update(now: Long, generation: Any?, cameraEpoch: Long, frame: CameraPresentation?): CameraFreshness {
        if (target !== generation || epoch != cameraEpoch) {
            val keepLoss = target === generation && status == CameraFreshness.LOST
            target = generation
            epoch = cameraEpoch
            requestedAt = now
            last = now
            sequence = 0L
            recoveryFrames = 0
            status = if (keepLoss) CameraFreshness.LOST else CameraFreshness.WAITING
        }
        if (now - last > 1_500) {
            status = CameraFreshness.LOST
            recoveryFrames = 0
        }
        if (frame != null && frame.epoch == epoch && frame.sequence > sequence &&
            frame.atMs >= requestedAt && now - frame.atMs <= 1_500
        ) {
            recoveryFrames += (frame.sequence - sequence).coerceIn(1, 2).toInt().takeIf { sequence != 0L } ?: 1
            sequence = frame.sequence
            last = frame.atMs
            if (status != CameraFreshness.LOST || recoveryFrames >= 2) status = CameraFreshness.LIVE
        }
        return status
    }
}
