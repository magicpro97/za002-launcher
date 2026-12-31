package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.magicpro97.za002launcher.data.diagnostics.AirScanRounds

class AirScanRoundsTest {
    @Test fun finalSummaryStaysOnLastRound() {
        val rounds = AirScanRounds()
        rounds.reset(2)
        assertEquals(1, rounds.current)
        assertFalse(rounds.advance())
        assertEquals(2, rounds.current)
        assertTrue(rounds.advance())
        assertEquals(2, rounds.current)
    }

    @Test fun restartClearsProgressAndEnforcesOneRoundMinimum() {
        val rounds = AirScanRounds()
        rounds.advance()
        rounds.reset(0)
        assertEquals(1, rounds.limit)
        assertEquals(1, rounds.current)
        assertTrue(rounds.advance())
        rounds.reset(3)
        assertEquals(1, rounds.current)
        assertFalse(rounds.advance())
        rounds.reset(Int.MAX_VALUE)
        assertEquals(15, rounds.limit)
    }
}
