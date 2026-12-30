package com.magicpro97.za002launcher.domain

import java.util.concurrent.atomic.AtomicReference

/** No frame-age in identity: refreshes of the same uninterrupted park do not restart gestures. */
internal data class HomeEditEpoch(
    val park: Long, val reverse: Long, val overlay: Long, val stock: Long, val foreground: Long,
)

internal fun homeEditEpoch(sample: DrivingSample?, now: Long, reversing: Boolean, fake: Boolean,
                           foreground: Long, overlayBlocked: Boolean, stockBlocked: Boolean,
                           reverseGeneration: Long, overlayGeneration: Long, stockGeneration: Long,
                           visible: Boolean): HomeEditEpoch? {
    if (sample == null || fake || foreground <= 0 || !visible || reversing || overlayBlocked || stockBlocked ||
        sample.parkGeneration <= 0 || !sample.parkedConfirmed || sample.gear != "P" || sample.speedKmh != 0 ||
        sample.atMs !in 0..now || now - sample.atMs >= USB_CAN_STALE_TIMEOUT_MS) return null
    return HomeEditEpoch(sample.parkGeneration, reverseGeneration, overlayGeneration, stockGeneration, foreground)
}

/** Captured from one specific focused window. Its atomic owner epoch is read at
 * persistence admission; losing and regaining focus cannot restore this ticket. */
internal class HomeEditFocus(private val epoch: Long, private val current: () -> Long?) {
    fun valid() = current() == epoch
}

/** One explicit interaction only. A submitted selection stays tied to its actual focused
 * window until the serialized preference transaction finishes. */
internal class HomeEditPermit(private val epoch: HomeEditEpoch) {
    private sealed interface Phase {
        data object Active : Phase
        data class Submitted(val focus: HomeEditFocus) : Phase
        data object Revoked : Phase
    }
    private val phase = AtomicReference<Phase>(Phase.Active)
    fun active(current: HomeEditEpoch?) = current == epoch && phase.get() == Phase.Active
    fun visible(current: HomeEditEpoch?) = current == epoch && phase.get() != Phase.Revoked
    fun cancel() { phase.set(Phase.Revoked) }
    fun cancelUnsubmitted() { phase.compareAndSet(Phase.Active, Phase.Revoked) }
    fun submit(current: HomeEditEpoch?, focus: HomeEditFocus) =
        current == epoch && focus.valid() && phase.compareAndSet(Phase.Active, Phase.Submitted(focus))
    fun admitWrite(current: HomeEditEpoch?): Boolean {
        val submitted = phase.get() as? Phase.Submitted ?: return false
        return current == epoch && submitted.focus.valid() && phase.get() === submitted
    }
}
