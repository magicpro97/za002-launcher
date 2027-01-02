package com.magicpro97.za002launcher.camera

internal enum class CameraSourceBranch { NONE, OES, FALLBACK }

internal data class CameraPresentation(
    val epoch: Long,
    val sequence: Long,
    val atMs: Long,
    val branch: CameraSourceBranch = CameraSourceBranch.NONE,
    // Identity of the submitted image. A successful EGL swap is not a display fence.
    val targetGeneration: Long = 0L,
    val routeGeneration: Long = 0L,
    val sourceSerial: Long = 0L,
    val sensorNs: Long = 0L,
    // MONOTONIC bounds for correlating SurfaceTexture timestamps in local traces.
    val swapStartNs: Long = 0L,
    val swapEndNs: Long = 0L,
    val rear: Boolean = false,
)

internal enum class CameraFreshness { IDLE, WAITING, LIVE, LOST }

internal const val CAMERA_SIGNAL_TIMEOUT_MS = 1_500L
internal const val CAMERA_RECOVERY_FRAMES = 2

internal class CameraFreshnessWatchdog {
    private var target: Any? = null
    private var epoch = -1L
    private var lastActivityMs = 0L
    private var lastPresentedAtMs = 0L
    private var lastSequence = 0L
    private var lostAtMs = 0L
    private var recoveryFrames = 0
    var status = CameraFreshness.IDLE
        private set

    fun update(
        now: Long,
        generation: Any?,
        cameraEpoch: Long,
        frame: CameraPresentation?,
        demanded: Boolean = true,
    ): CameraFreshness {
        if (!demanded || generation == null) {
            reset(CameraFreshness.IDLE)
            return status
        }
        if (target !== generation || epoch != cameraEpoch) {
            val keepLoss = target === generation && status == CameraFreshness.LOST
            target = generation
            epoch = cameraEpoch
            lastActivityMs = now
            lastPresentedAtMs = 0L
            lastSequence = 0L
            recoveryFrames = 0
            status = if (keepLoss) CameraFreshness.LOST else CameraFreshness.WAITING
            if (keepLoss && lostAtMs == 0L) lostAtMs = now
        }
        val freshFrame = frame != null &&
            frame.epoch == epoch &&
            frame.sequence > lastSequence &&
            now - frame.atMs in 0..CAMERA_SIGNAL_TIMEOUT_MS
        if (freshFrame) {
            val delta = (frame.sequence - lastSequence).coerceIn(1L, CAMERA_RECOVERY_FRAMES.toLong()).toInt()
            lastSequence = frame.sequence
            lastPresentedAtMs = frame.atMs
            lastActivityMs = frame.atMs
            if (status == CameraFreshness.LOST) {
                if (frame.atMs >= lostAtMs) {
                    recoveryFrames = (recoveryFrames + delta).coerceAtMost(CAMERA_RECOVERY_FRAMES)
                }
                if (recoveryFrames >= CAMERA_RECOVERY_FRAMES) {
                    status = CameraFreshness.LIVE
                    recoveryFrames = 0
                    lostAtMs = 0L
                }
            } else {
                status = CameraFreshness.LIVE
                recoveryFrames = 0
            }
        } else if (now - lastActivityMs > CAMERA_SIGNAL_TIMEOUT_MS) {
            if (status != CameraFreshness.LOST) {
                status = CameraFreshness.LOST
                lostAtMs = now
                if (frame != null && frame.epoch == epoch && frame.sequence > lastSequence) {
                    lastSequence = frame.sequence
                }
            } else {
                lostAtMs = now
            }
            recoveryFrames = 0
        }
        return status
    }

    /** Nothing is drawn while another camera screen covers this one: that time is not a lost signal. */
    fun hold(now: Long) {
        lastActivityMs = now
    }

    fun ageMs(now: Long): Long = if (lastPresentedAtMs > 0L) (now - lastPresentedAtMs).coerceAtLeast(0L) else -1L

    private fun reset(next: CameraFreshness) {
        target = null
        epoch = -1L
        lastActivityMs = 0L
        lastPresentedAtMs = 0L
        lastSequence = 0L
        lostAtMs = 0L
        recoveryFrames = 0
        status = next
    }
}
