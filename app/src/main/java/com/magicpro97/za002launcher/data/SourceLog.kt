package com.magicpro97.za002launcher.data

import com.magicpro97.za002launcher.domain.Reading
import com.magicpro97.za002launcher.domain.Source

/** Writes `src speed usb->gps value=35` when the source of a value changes, and nothing in between. */
internal class SourceLog(private val probe: (String) -> Unit) {
    private val last = HashMap<String, Source?>()

    @Synchronized
    fun update(name: String, reading: Reading<*>, detail: String = "") {
        val previous = last[name]
        if (reading.source == previous) return
        last[name] = reading.source
        probe("src $name ${previous?.tag ?: "none"}->${reading.source?.tag ?: "none"} value=${reading.value ?: "-"} $detail".trim())
    }
}
