package com.magicpro97.za002launcher.detect

/** One slot belongs to the consumer while one receives the latest producer frame. */
internal class CameraFrameMailbox<T : Any>(private val slot: () -> T) {
    private val slots = listOf(slot(), slot())
    private var reading = -1
    private var pending = -1
    private var scheduled = false
    var drops = 0L
        private set

    @Synchronized fun offer(copy: (T) -> Unit): Boolean {
        val index = if (reading == 0) 1 else 0
        if (pending >= 0) drops++
        pending = -1
        copy(slots[index])
        pending = index
        return (!scheduled).also { scheduled = true }
    }

    fun take(consume: (T) -> Unit): Boolean {
        val frame = synchronized(this) {
            if (pending < 0) {
                scheduled = false
                return false
            }
            reading = pending
            pending = -1
            slots[reading]
        }
        try {
            consume(frame)
        } finally {
            synchronized(this) { reading = -1 }
        }
        return true
    }

    @Synchronized fun clear() {
        pending = -1
    }
}
