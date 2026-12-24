package com.magicpro97.za002launcher.domain

import com.magicpro97.za002launcher.data.SourceLog
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingTest {
    @Test fun theFirstCandidateWithAValueWins() {
        assertEquals(Reading(0, Source.SETTINGS), firstReading(Source.USB to null, Source.SETTINGS to 0, Source.GPS to 7))
        assertEquals(Reading<Int>(null, null), firstReading<Int>(Source.USB to null))
    }

    @Test fun onlyAChangeOfSourceIsLogged() {
        val lines = mutableListOf<String>()
        val log = SourceLog("speed") { lines += it }
        log.update(Reading(null, null))
        log.update(Reading(40, Source.USB))
        log.update(Reading(41, Source.USB))
        log.update(Reading(35, Source.GPS), "age=1")
        log.update(Reading(null, null))
        assertEquals(
            listOf("src speed none->usb value=40", "src speed usb->gps value=35 age=1", "src speed gps->none value=-"),
            lines,
        )
    }
}
