package com.magicpro97.za002launcher.activitycenter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ScreenToolsStateTest {

    @Test
    fun screenshotLifecycleRejectsOverlapAndCompletesCleanly() {
        val sm = ScreenToolsStateMachine()
        assertEquals(ScreenToolsMode.IDLE, sm.state().mode)
        assertTrue(sm.startScreenshot())
        assertEquals(ScreenToolsMode.CAPTURING_SCREENSHOT, sm.state().mode)
        assertFalse("cannot start second screenshot while busy", sm.startScreenshot())
        assertTrue("cannot start recording while capturing screenshot", sm.startRecording(500L * 1024 * 1024).isFailure)

        sm.beginSaving()
        assertEquals(ScreenToolsMode.SAVING, sm.state().mode)

        sm.complete("Đã lưu ảnh chụp màn hình")
        assertEquals(ScreenToolsMode.IDLE, sm.state().mode)
        assertEquals("Đã lưu ảnh chụp màn hình", sm.state().lastMessage)
    }

    @Test
    fun recordingEnforcesLowStorageGuardAnd10MinuteSafetyCap() {
        val sm = ScreenToolsStateMachine(maxRecordSeconds = 600)
        assertTrue("below 100 MB must be blocked", sm.startRecording(50L * 1024 * 1024).isFailure)
        assertEquals(ScreenToolsMode.IDLE, sm.state().mode)

        assertTrue(sm.startRecording(250L * 1024 * 1024).isSuccess)
        assertEquals(ScreenToolsMode.RECORDING, sm.state().mode)
        assertEquals("00:00", sm.state().formattedElapsed)

        repeat(599) {
            assertFalse("must not hit cap before 600s", sm.tickRecordingSecond())
        }
        assertEquals("09:59", sm.state().formattedElapsed)
        assertTrue("must trigger auto-stop at 600s", sm.tickRecordingSecond())
        assertEquals("10:00", sm.state().formattedElapsed)

        sm.complete("Đã dừng quay")
        assertEquals(ScreenToolsMode.IDLE, sm.state().mode)
        assertEquals(0, sm.state().elapsedSeconds)
    }

    @Test
    fun computesThermalFriendlyEvenRecordingResolutionForZa002() {
        assertEquals(1280 to 576, computeRecordingSize(1600, 720))
        val (w, h) = computeRecordingSize(1920, 1080)
        assertEquals(1280, w)
        assertEquals(720, h)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test
    fun formatsDurationsAndMediaStoreFileNames() {
        assertEquals("00:00", 0.formatRecordDuration())
        assertEquals("01:05", 65.formatRecordDuration())
        assertEquals("10:00", 600.formatRecordDuration())

        val ts = LocalDateTime.of(2026, 12, 14, 9, 5, 3)
        assertEquals("ZA002_20261214_090503.png", ts.screenshotFileName())
        assertEquals("ZA002_REC_20261214_090503.mp4", ts.recordingFileName())
    }
}
