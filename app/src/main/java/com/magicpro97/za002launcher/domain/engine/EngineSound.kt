package com.magicpro97.za002launcher.domain.engine

import kotlin.math.PI
import kotlin.math.sin

internal enum class InputKind { PEDAL, LOAD }
internal enum class EngineStyle { SPORT, DEEP }

/** A provider may mark verified only after documenting semantics/access, not value plausibility. */
internal data class EngineInput(
    val kind: InputKind,
    val normalized: Double,
    val acceptedAtMs: Long,
    val sourceEpoch: Long,
    val verified: Boolean,
)

/** All booleans are affirmative fresh qualifications; unknown is false. No production provider yet. */
internal data class EngineContext(
    val nowMs: Long,
    val sourceEpoch: Long,
    val available: Boolean,
    val thermalNormal: Boolean,
    val resourceNormal: Boolean,
    val audioPriorityGranted: Boolean,
    val gear: String?,
    val reverse: Boolean,
    val parked: Boolean,
    val speedKmh: Int?,
    val ready: Boolean,
    val volumePercent: Int,
    val style: EngineStyle,
    val pedal: EngineInput?,
    val load: EngineInput?,
    val enabled: Boolean = false,
    val conflicting: Boolean = false,
)

internal data class EngineTarget(val kind: InputKind, val load: Double, val gainPercent: Int, val style: EngineStyle)

internal object EnginePolicy {
    // Conservative proposal for qualified source cadence; not a measured device threshold.
    const val MAX_AGE_MS = 500L
    const val PREVIEW_MS = 3000L

    private fun eligible(c: EngineContext) = c.enabled && c.available && c.thermalNormal &&
        c.ready && c.resourceNormal && !c.conflicting && c.audioPriorityGranted && !c.reverse && c.volumePercent in 1..100 &&
        c.nowMs >= 0 && c.sourceEpoch > 0

    private fun qualify(c: EngineContext, sample: EngineInput?, kind: InputKind): EngineInput? =
        sample?.takeIf {
            it.kind == kind && it.verified && it.sourceEpoch == c.sourceEpoch &&
                it.acceptedAtMs >= 0 && it.acceptedAtMs <= c.nowMs &&
                c.nowMs - it.acceptedAtMs < MAX_AGE_MS &&
                it.normalized.isFinite() && it.normalized in 0.0..1.0
        }

    private fun source(c: EngineContext) =
        qualify(c, c.pedal, InputKind.PEDAL) ?: qualify(c, c.load, InputKind.LOAD)?.takeIf {
            c.speedKmh != null && c.speedKmh >= 0
        }

    fun target(c: EngineContext): EngineTarget? {
        if (!eligible(c) || c.gear != "D" || c.parked ||
            c.speedKmh == null || c.speedKmh < 0) return null
        val input = source(c) ?: return null
        if (c.speedKmh == 0 && input.normalized == 0.0) return null
        return EngineTarget(input.kind, input.normalized, c.volumePercent, c.style)
    }

    /** Preview needs same real qualification, but uses an artificial short envelope, not pedal input. */
    fun preview(c: EngineContext, startMs: Long): EngineTarget? {
        if (!eligible(c) || !c.parked || c.gear != "P" || c.speedKmh != 0 ||
            startMs < 0 || startMs > c.nowMs || c.nowMs - startMs >= PREVIEW_MS) return null
        val input = source(c) ?: return null
        val elapsed = (c.nowMs - startMs).toDouble() / PREVIEW_MS
        val envelope = sin(PI * elapsed).coerceIn(0.0, 1.0)
        return EngineTarget(input.kind, envelope, c.volumePercent, c.style)
    }
}

/** Original nonmusical engine timbre, fixed PCM size, no allocation in the sample loop. */
internal class EngineSynth {
    private var phase = 0.0
    private var pitch = 36.0
    private var gain = 0.0

    fun reset() {
        phase = 0.0
        pitch = 36.0
        gain = 0.0
    }

    fun fill(out: ShortArray, target: EngineTarget) = fill(out, target.load, target.gainPercent, target.style)
    fun fill(out: ShortArray, target: SyntheticPreviewTarget) = fill(out, target.envelope, target.gainPercent, target.style)

    private fun fill(out: ShortArray, envelope: Double, gainPercent: Int, style: EngineStyle) {
        require(out.size == CHUNK_SAMPLES)
        val load = envelope.coerceIn(0.0, 1.0)
        val desiredPitch = when (style) {
            EngineStyle.SPORT -> 46.0 + 135.0 * load
            EngineStyle.DEEP -> 32.0 + 88.0 * load
        }
        val desiredGain = (0.10 + 0.70 * load) * gainPercent.coerceIn(0, 100) / 100
        for (i in out.indices) {
            pitch += (desiredPitch - pitch) * 0.002
            gain += (desiredGain - gain) * 0.002
            phase += 2 * PI * pitch / SAMPLE_RATE
            if (phase >= 2 * PI) phase -= 2 * PI
            val f = when (style) {
                EngineStyle.SPORT -> 0.48 * sin(phase) + 0.32 * sin(2 * phase) + 0.2 * sin(4 * phase)
                EngineStyle.DEEP -> 0.65 * sin(phase) + 0.25 * sin(2 * phase) + 0.1 * sin(3 * phase)
            }
            out[i] = (MAX_PCM * gain * f).toInt().coerceIn(-MAX_PCM, MAX_PCM).toShort()
        }
    }

    companion object {
        const val SAMPLE_RATE = 48000
        const val CHUNK_SAMPLES = 960
        const val MAX_PCM = 4096 // Digital ceiling proposal only; not an acoustic safety measurement.
        const val MAX_BUFFER_BYTES = 9600
    }
}

/** Calls on one admitted worker only; nonblocking sample writes, no self-scheduling/retry. */
internal interface EnginePcmSink {
    fun open(): Boolean
    fun write(chunk: ShortArray): Boolean
    fun release()
}

/** Bounded one-owner, synchronous session building block. Never instantiated by the application. */
internal class EngineAudioSession(private val sink: EnginePcmSink) : AutoCloseable {
    private val synth = EngineSynth()
    private val buffer = ShortArray(EngineSynth.CHUNK_SAMPLES)
    private var active = false
    private var lastDemand = 0L
    private var blocked = false
    private var closed = false
    private var epoch = 0L
    private var kind: InputKind? = null
    private var previewStart: Long? = null
    private var lastNowMs = 0L

    /** Demand IDs are monotonic and only minted by a fresh authorized lifecycle transition. */
    fun step(readCurrent: () -> EngineContext, demandId: Long, previewStartMs: Long? = null) {
        if (closed || demandId <= 0 || demandId < lastDemand) return
        if (demandId > lastDemand) {
            release()
            lastDemand = demandId
            blocked = false
            kind = null
            previewStart = previewStartMs
            lastNowMs = 0L
        }
        if (blocked) return
        if (previewStart != previewStartMs) { stop(); return }
        fun target(c: EngineContext): EngineTarget? {
            // A provider may synchronously close us. A clock rollback can revive stale input.
            if (closed || c.nowMs < lastNowMs) return null
            lastNowMs = c.nowMs
            return if (previewStartMs == null) EnginePolicy.target(c) else EnginePolicy.preview(c, previewStartMs)
        }
        try {
            val current = readCurrent()
            val wanted = target(current)
            if (wanted == null || (active && (current.sourceEpoch != epoch || wanted.kind != kind))) {
                stop()
                return
            }
            if (!active) {
                // Even a partial open must be released. No retry within this demand.
                active = true
                if (!sink.open()) { stop(); return }
                epoch = current.sourceEpoch
                kind = wanted.kind
            }
            val before = readCurrent()
            val fresh = target(before)
            if (fresh == null || before.sourceEpoch != epoch || fresh.kind != kind) { stop(); return }
            synth.fill(buffer, fresh)
            // Do not submit queued PCM after a qualification loss during synthesis.
            val after = readCurrent()
            val latest = target(after)
            if (latest == null || after.sourceEpoch != epoch || latest.kind != kind ||
                !sink.write(buffer)) stop()
        } catch (_: Exception) {
            stop()
        }
    }

    private fun stop() {
        blocked = true
        release()
    }

    private fun release() {
        if (active) {
            active = false
            try { sink.release() } catch (_: Exception) { /* terminal; no retry */ }
        }
        synth.reset()
        buffer.fill(0)
    }

    override fun close() {
        closed = true
        stop()
    }
}
