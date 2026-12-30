package com.magicpro97.za002launcher.update

import kotlinx.coroutines.Job

/** Generation-specific local recovery demand. A rejected/obsolete caller cannot
 * clear a newer owner's demand. All transitions are tiny synchronous state changes. */
internal class RecoveryDemandGate(private val demand: (Boolean) -> Unit) {
    private val lock = Any()
    private var current: Token? = null

    fun claim(): Token? = synchronized(lock) {
        if (current != null) null else Token(null).also { current = it }
    }

    /** A distinct durable handoff transition is retained even if a flow wake is
     * conflated at the exact terminal readback boundary. Duplicate requests don't spin. */
    fun claimOrRequest(identity: Any): Token? = synchronized(lock) {
        val active = current
        if (active == null) Token(identity).also { current = it }
        else { active.markLocked(identity); null }
    }

    inner class Token internal constructor(private var inspecting: Any?) : AutoCloseable {
        private var pending: Any? = null
        internal fun markLocked(identity: Any) {
            if (identity != inspecting && identity != pending) pending = identity
        }

        /** Atomic terminal decision with release. True consumes exactly one distinct
         * pending identity and retains ownership for immediate re-read. */
        fun releaseOrContinue(): Boolean = synchronized(lock) {
            if (this@RecoveryDemandGate.current !== this) return@synchronized false
            val next = pending
            if (next != null) {
                inspecting = next
                pending = null
                true
            } else {
                this@RecoveryDemandGate.current = null
                demand(false)
                false
            }
        }

        internal var job: Job? = null
        fun current(): Boolean = synchronized(lock) { this@RecoveryDemandGate.current === this }
        /** Fence only short in-memory projection/retry bookkeeping, never IO. */
        fun ifCurrent(action: () -> Unit): Boolean = synchronized(lock) {
            if (this@RecoveryDemandGate.current !== this) false else { action(); true }
        }
        fun set(wanted: Boolean): Boolean = synchronized(lock) {
            if (this@RecoveryDemandGate.current !== this) false else { demand(wanted); true }
        }
        fun attach(value: Job) {
            val accepted = synchronized(lock) {
                if (this@RecoveryDemandGate.current !== this) false else { job = value; true }
            }
            if (accepted) value.invokeOnCompletion { close() } else value.cancel()
        }
        override fun close() {
            synchronized(lock) {
                if (this@RecoveryDemandGate.current === this) {
                    this@RecoveryDemandGate.current = null
                    demand(false)
                }
            }
        }
    }

    fun cancelActive() {
        val prior = synchronized(lock) {
            val token = current ?: return
            current = null
            demand(false)
            token.job
        }
        prior?.cancel()
    }
}
