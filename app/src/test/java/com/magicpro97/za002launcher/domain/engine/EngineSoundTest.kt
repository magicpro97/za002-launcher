package com.magicpro97.za002launcher.domain.engine

import org.junit.Assert.*
import org.junit.Test

class EngineSoundTest {
    private val now = 1000L
    private fun sample(kind: InputKind = InputKind.PEDAL, at: Long = now, epoch: Long = 2,
                       value: Double = .5, verified: Boolean = true) =
        EngineInput(kind, value, at, epoch, verified)
    private fun context() = EngineContext(now, 2, true, true, true, true, "D", false, false, 21,
        true, 20, EngineStyle.SPORT, sample(), null, enabled = true)

    @Test fun verifiedPedalWinsAndVerifiedLoadRequiresSpeed() {
        assertEquals(InputKind.PEDAL, EnginePolicy.target(context().copy(load = sample(InputKind.LOAD)))?.kind)
        assertEquals(InputKind.LOAD, EnginePolicy.target(context().copy(pedal = null, load = sample(InputKind.LOAD)))?.kind)
        assertNull(EnginePolicy.target(context().copy(pedal = null, load = sample(InputKind.LOAD), speedKmh = null)))
        assertNull(EnginePolicy.target(context().copy(pedal = sample(verified = false))))
        assertNull(EnginePolicy.target(context().copy(pedal = sample(at = now - EnginePolicy.MAX_AGE_MS))))
        assertNull(EnginePolicy.target(context().copy(pedal = sample(at = now + 1))))
        assertNull(EnginePolicy.target(context().copy(pedal = sample(epoch = 1))))
        assertNull(EnginePolicy.target(context().copy(pedal = sample(value = Double.NaN))))
        assertNull(EnginePolicy.target(context().copy(pedal = sample(value = 1.1))))
    }

    @Test fun admissionFailsClosed() {
        val c = context()
        listOf(c.copy(available = false), c.copy(thermalNormal = false), c.copy(resourceNormal = false),
            c.copy(audioPriorityGranted = false), c.copy(ready = false), c.copy(enabled = false),
            c.copy(reverse = true), c.copy(conflicting = true), c.copy(gear = "N"), c.copy(gear = "P"), c.copy(gear = null),
            c.copy(parked = true), c.copy(speedKmh = -1), c.copy(volumePercent = 0),
            c.copy(speedKmh = 0, pedal = sample(value = 0.0))).forEach {
            assertNull(EnginePolicy.target(it))
        }
    }

    @Test fun previewRequiresExplicitParkAndExpires() {
        val c = context().copy(gear = "P", parked = true, speedKmh = 0)
        val preview = EnginePolicy.preview(c, now)
        assertNotNull(preview)
        assertNotNull(EnginePolicy.preview(c.copy(nowMs = now + 2999, pedal = sample(at = now + 2999)), now))
        assertNull(EnginePolicy.preview(c.copy(nowMs = now + 3000, pedal = sample(at = now + 3000)), now))
        assertNull(EnginePolicy.preview(c.copy(ready = false), now))
        assertNull(EnginePolicy.preview(c.copy(parked = false), now))
        assertNull(EnginePolicy.preview(c.copy(reverse = true), now))
        assertNull(EnginePolicy.preview(c.copy(audioPriorityGranted = false), now))
        assertNull(EnginePolicy.preview(c, now + 1))
    }

    @Test fun previewReadyLossAndExactDeadlineStopSinkWithoutWriting() {
        val parked = context().copy(gear = "P", parked = true, speedKmh = 0)
        val sink = FakeSink()
        val owner = EngineAudioSession(sink)
        owner.step({ parked.copy(ready = false) }, 1, now)
        assertEquals(0, sink.opens)
        assertEquals(0, sink.writes)
        owner.step({ parked }, 2, now)
        owner.step({ parked.copy(ready = false) }, 2, now)
        assertEquals(1, sink.opens)
        assertEquals(1, sink.writes)
        assertEquals(1, sink.closes)
        owner.step({ parked.copy(nowMs = now + 2999, pedal = sample(at = now + 2999)) }, 3, now)
        assertEquals(2, sink.writes)
        owner.step({ parked.copy(nowMs = now + 3000, pedal = sample(at = now + 3000)) }, 3, now)
        assertEquals(2, sink.writes)
        assertEquals(2, sink.closes)
        owner.close()
    }

    @Test fun synthIsBoundedAndStylesDiffer() {
        val out = ShortArray(EngineSynth.CHUNK_SAMPLES)
        val a = EngineSynth()
        val b = EngineSynth()
        a.fill(out, EngineTarget(InputKind.PEDAL, 1.0, 100, EngineStyle.SPORT))
        val copy = out.copyOf()
        b.fill(out, EngineTarget(InputKind.PEDAL, 1.0, 100, EngineStyle.DEEP))
        assertFalse(copy.contentEquals(out))
        assertTrue(copy.any { it != 0.toShort() })
        assertTrue(copy.all { kotlin.math.abs(it.toInt()) <= EngineSynth.MAX_PCM })
        assertTrue(out.all { kotlin.math.abs(it.toInt()) <= EngineSynth.MAX_PCM })
    }

    @Test fun ownerStopsOnLossFailureAndNeverReopensWithinSameDemand() {
        val sink = FakeSink()
        val owner = EngineAudioSession(sink)
        val c = context()
        owner.step({ c }, 1)
        owner.step({ c.copy(audioPriorityGranted = false) }, 1)
        owner.step({ c }, 1)
        assertEquals(1, sink.opens)
        assertEquals(1, sink.writes)
        assertEquals(1, sink.closes)
        owner.step({ c }, 2)
        sink.fail = true
        owner.step({ c }, 2)
        owner.step({ c }, 2)
        assertEquals(2, sink.opens)
        assertEquals(2, sink.closes)
        owner.close()
        assertEquals(2, sink.closes)
    }

    @Test fun staleDuringOpenDoesNotWriteAndPreviewCannotBeExtended() {
        val sink = FakeSink()
        val owner = EngineAudioSession(sink)
        val c = context()
        var reads = 0
        owner.step({ if (reads++ == 0) c else c.copy(audioPriorityGranted = false) }, 1)
        assertEquals(0, sink.writes)
        assertEquals(1, sink.closes)
        val parked = c.copy(gear = "P", parked = true, speedKmh = 0)
        owner.step({ parked }, 2, now)
        owner.step({ parked }, 2, now - 1)
        assertEquals(1, sink.writes)
        assertEquals(2, sink.closes)
        owner.close()
    }

    @Test fun providerFailureDuringAnActiveSessionReleasesIt() {
        val sink = FakeSink()
        val owner = EngineAudioSession(sink)
        owner.step({ context() }, 1)
        owner.step({ error("unavailable") }, 1)
        assertEquals(1, sink.writes)
        assertEquals(1, sink.closes)
    }

    private class FakeSink : EnginePcmSink {
        var opens = 0
        var writes = 0
        var closes = 0
        var fail = false
        override fun open(): Boolean { opens++; return true }
        override fun write(chunk: ShortArray): Boolean { writes++; return !fail }
        override fun release() { closes++ }
    }
}
