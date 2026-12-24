package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source

/** Writes `src speed usb->gps value=35` when the source of [name] changes, and nothing in between. */
internal class SourceLog(private val name: String, private val probe: (String) -> Unit) {
    private var last: Source? = null

    @Synchronized
    fun update(reading: Reading<*>, detail: String = "") {
        val previous = last
        if (reading.source == previous) return
        last = reading.source
        probe("src $name ${previous?.tag ?: "none"}->${reading.source?.tag ?: "none"} value=${reading.value ?: "-"} $detail".trim())
    }
}
