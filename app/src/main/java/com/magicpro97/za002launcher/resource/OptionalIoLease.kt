package com.magicpro97.za002launcher.resource

import java.io.Closeable
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/** Cross-owner optional bulk/provider IO admission: one token, no queue or waiting producer. */
@Singleton
internal class OptionalIoLease @Inject constructor() {
    private val held = AtomicReference<Token?>()
    val busy: Boolean get() = held.get() != null

    fun tryAcquire(): Token? {
        val token = Token()
        return token.takeIf { held.compareAndSet(null, it) }
    }

    /** Idempotent, cannot release a successor. Owner closes only after actual work quiesces. */
    internal inner class Token : Closeable {
        override fun close() { held.compareAndSet(this, null) }
    }
}
