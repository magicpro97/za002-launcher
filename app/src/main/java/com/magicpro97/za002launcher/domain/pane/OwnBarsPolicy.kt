package com.magicpro97.za002launcher.domain.pane

/** Own-window visibility/control only. A missing IME observation is never "hidden". */
internal data class OwnBarsObservation(
    val resumed: Boolean,
    val focused: Boolean,
    val launcherVisible: Boolean,
    val cameraPriority: Boolean,
    val reverseGeneration: Long,
    val paneActive: Boolean,
    val imeVisible: Boolean?,
    val statusVisible: Boolean?,
    val navigationVisible: Boolean?,
    val statusControl: Boolean,
    val navigationControl: Boolean,
) {
    val eligible: Boolean
        get() = resumed && focused && launcherVisible && !cameraPriority && imeVisible == false
    val hiddenMask: Int
        get() = (if (statusVisible == false) 1 else 0) or (if (navigationVisible == false) 2 else 0)
    val mask: Int
        get() = (if (statusVisible == true && statusControl) 1 else 0) or
            (if (!paneActive && navigationVisible == true && navigationControl) 2 else 0)
}

internal enum class OwnBarsRequest(val status: Boolean, val navigation: Boolean) {
    STATUS(true, false), NAVIGATION(false, true), BOTH(true, true),
}

/** Identity, not structural equality, fences an old Handler delivery after cancel/re-arm. */
internal class OwnBarsTicket(val deadline: Long, internal val mask: Int)

/**
 * Main-thread, Activity-owned reveal episodes. One attempt per type, never retry that type until
 * definitely hidden or a real authorization epoch change. Both share one earliest deadline.
 */
internal class OwnBarsPolicy {
    private var paneActive: Boolean? = null
    private var reverseGeneration = -1L
    private var attemptedMask = 0
    var pending: OwnBarsTicket? = null
        private set

    fun cancel() {
        pending = null
        attemptedMask = 0
        paneActive = null
        reverseGeneration = -1L
    }

    private fun sameEpoch(state: OwnBarsObservation): Boolean =
        paneActive == state.paneActive && reverseGeneration == state.reverseGeneration

    fun observe(state: OwnBarsObservation, now: Long, delay: Long): OwnBarsTicket? {
        if (!state.eligible) {
            cancel()
            return null
        }
        if (!sameEpoch(state)) {
            cancel()
            paneActive = state.paneActive
            reverseGeneration = state.reverseGeneration
        }
        // Each type can clear its own consumed reveal independently, even if another bar is
        // visible, unobservable or uncontrollable. Unknown never clears a consumed type.
        attemptedMask = attemptedMask and state.hiddenMask.inv()
        val mask = state.mask and attemptedMask.inv()
        if (mask == 0) {
            pending = null
            return null
        }
        val current = pending
        val deadline = minOf(current?.deadline ?: Long.MAX_VALUE, now + delay.coerceIn(0L, 1200L))
        if (current != null && current.deadline == deadline && current.mask == mask) return current
        return OwnBarsTicket(deadline, mask).also { pending = it }
    }

    fun take(ticket: OwnBarsTicket, state: OwnBarsObservation, now: Long): OwnBarsRequest? {
        if (pending !== ticket || now < ticket.deadline) return null
        pending = null
        if (!state.eligible || !sameEpoch(state)) {
            cancel()
            return null
        }
        attemptedMask = attemptedMask and state.hiddenMask.inv()
        // No new scope becomes eligible just because an old delayed callback finally fired.
        val written = ticket.mask and state.mask and attemptedMask.inv()
        attemptedMask = attemptedMask or written
        return when (written) {
            1 -> OwnBarsRequest.STATUS
            2 -> OwnBarsRequest.NAVIGATION
            3 -> OwnBarsRequest.BOTH
            else -> null
        }
    }
}

internal enum class BoundedDispatch { SENT, CANCELED, UNCERTAIN }

/** A bounded notification can launch a pane without populating Home's tracked pane state.
 * Only positive foreign absence could clear it; no such observation exists in this phase. */
internal class PaneBarScopeFence {
    var unknownPane: Boolean = false
        private set
    fun recordBoundedDispatch(outcome: BoundedDispatch) {
        if (outcome != BoundedDispatch.CANCELED) unknownPane = true
    }
}
