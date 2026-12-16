package com.magicpro97.za002launcher.detect

import android.view.WindowManager
import com.magicpro97.za002launcher.LiveCanBus
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnSignalCameraControllerTest {

    @Test
    fun calibrationRequiresFreshStationaryParkFrame() {
        try {
            LiveCanBus.clear()
            assertFalse(canCalibrateTurnCamera(LiveCanBus.parkedFrameAtMs, 100L))
            LiveCanBus.updateParkedFrame("P", 0, 100L)
            assertTrue(canCalibrateTurnCamera(LiveCanBus.parkedFrameAtMs, 1_100L))
            assertFalse(canCalibrateTurnCamera(LiveCanBus.parkedFrameAtMs, 1_101L))
            assertFalse(canCalibrateTurnCamera(LiveCanBus.parkedFrameAtMs, 99L))
            for ((gear, speed) in listOf("R" to 0, "D" to 0, "P" to 1, null to 0)) {
                LiveCanBus.updateParkedFrame("P", 0, 100L)
                LiveCanBus.updateParkedFrame(gear, speed, 101L)
                assertFalse(canCalibrateTurnCamera(LiveCanBus.parkedFrameAtMs, 101L))
            }
        } finally {
            LiveCanBus.clear()
        }
    }

    @Test
    fun relayBlinkCycleEvery400MsHoldsOverlaySteadyAndClosesAfter1800MsOff() {
        val controller = TurnSignalCameraController()
        var now = 10_000L

        // 400 ms ON / 400 ms OFF for 5 blink cycles must NEVER flicker off.
        for (cycle in 0 until 5) {
            assertEquals(
                SideCamOverlay.LEFT,
                controller.update(
                    leftSignal = true,
                    rightSignal = false,
                    hazard = false,
                    turnSignalCamEnabled = true,
                    fullScreen360Open = false,
                    nowMs = now,
                ),
            )
            now += 400L
            assertEquals(
                SideCamOverlay.LEFT,
                controller.update(
                    leftSignal = false,
                    rightSignal = false,
                    hazard = false,
                    turnSignalCamEnabled = true,
                    fullScreen360Open = false,
                    nowMs = now,
                ),
            )
            now += 400L
        }

        // Still open at 1,799 ms after the last ON pulse.
        val lastOnMs = now - 800L
        assertEquals(
            SideCamOverlay.LEFT,
            controller.update(
                leftSignal = false,
                rightSignal = false,
                hazard = false,
                turnSignalCamEnabled = true,
                fullScreen360Open = false,
                nowMs = lastOnMs + TURN_SIGNAL_CAMERA_HOLD_MS - 1L,
            ),
        )

        // Continuously OFF for >= 1,800 ms closes overlay cleanly.
        assertEquals(
            SideCamOverlay.NONE,
            controller.update(
                leftSignal = false,
                rightSignal = false,
                hazard = false,
                turnSignalCamEnabled = true,
                fullScreen360Open = false,
                nowMs = lastOnMs + TURN_SIGNAL_CAMERA_HOLD_MS,
            ),
        )
    }

    @Test
    fun switchingLeftToRightFlipsImmediatelyAtZeroMs() {
        val controller = TurnSignalCameraController()
        assertEquals(
            SideCamOverlay.LEFT,
            controller.update(true, false, false, true, false, nowMs = 1_000L),
        )
        // Flip to RIGHT 50 ms later (well inside LEFT's 1800 ms hold) -> instant switch to RIGHT.
        assertEquals(
            SideCamOverlay.RIGHT,
            controller.update(false, true, false, true, false, nowMs = 1_050L),
        )
        // Flip back to LEFT 0 ms later -> instant switch back to LEFT.
        assertEquals(
            SideCamOverlay.LEFT,
            controller.update(true, false, false, true, false, nowMs = 1_050L),
        )
    }

    @Test
    fun hazardOrBothTurnBitsNeverActivateAndImmediatelyCloseActiveSideOverlay() {
        val controller = TurnSignalCameraController()
        // Explicit hazard flag -> stays NONE.
        assertEquals(
            SideCamOverlay.NONE,
            controller.update(true, false, hazard = true, true, false, nowMs = 1_000L),
        )
        // Both left and right together -> stays NONE.
        assertEquals(
            SideCamOverlay.NONE,
            controller.update(true, true, hazard = false, true, false, nowMs = 1_200L),
        )
        // Active LEFT overlay immediately closes when hazard is pressed.
        assertEquals(
            SideCamOverlay.LEFT,
            controller.update(true, false, false, true, false, nowMs = 2_000L),
        )
        assertEquals(
            SideCamOverlay.NONE,
            controller.update(true, true, true, true, false, nowMs = 2_300L),
        )
    }

    @Test
    fun manualDismissSuppressesCurrentTurnUntilOffExceedsHoldThenReArms() {
        val controller = TurnSignalCameraController()
        assertEquals(
            SideCamOverlay.RIGHT,
            controller.update(false, true, false, true, false, nowMs = 5_000L),
        )

        // Driver taps × to dismiss current right turn.
        controller.dismissCurrentTurn(nowMs = 5_200L)
        assertEquals(SideCamOverlay.NONE, controller.activeSide)

        // Subsequent blink pulses of the SAME turn stay suppressed.
        assertEquals(
            SideCamOverlay.NONE,
            controller.update(false, true, false, true, false, nowMs = 5_600L),
        )
        assertEquals(
            SideCamOverlay.NONE,
            controller.update(false, false, false, true, false, nowMs = 6_000L),
        )
        assertEquals(
            SideCamOverlay.NONE,
            controller.update(false, true, false, true, false, nowMs = 6_400L),
        )

        // Once signal stays OFF for >= 1800 ms past 6_400 ms, suppression clears cleanly.
        assertEquals(
            SideCamOverlay.NONE,
            controller.update(false, false, false, true, false, nowMs = 6_400L + TURN_SIGNAL_CAMERA_HOLD_MS),
        )
        // Next turn signal opens RIGHT normally again.
        assertEquals(
            SideCamOverlay.RIGHT,
            controller.update(false, true, false, true, false, nowMs = 9_000L),
        )
    }

    @Test
    fun disabledFeatureOrFullScreen360OpenSuppressesSideOverlay() {
        val controller = TurnSignalCameraController()
        assertEquals(
            SideCamOverlay.NONE,
            controller.update(true, false, false, turnSignalCamEnabled = false, fullScreen360Open = false, nowMs = 1_000L),
        )
        assertEquals(
            SideCamOverlay.LEFT,
            controller.update(true, false, false, turnSignalCamEnabled = true, fullScreen360Open = false, nowMs = 2_000L),
        )
        assertEquals(
            SideCamOverlay.NONE,
            controller.update(true, false, false, turnSignalCamEnabled = true, fullScreen360Open = true, nowMs = 2_200L),
        )
    }

    @Test
    fun reverseClosesSideOverlayEvenWhenStockOwns360() {
        val controller = TurnSignalCameraController()
        assertEquals(SideCamOverlay.LEFT, controller.update(true, false, false, true, false, 1_000, gear = "D"))
        assertEquals(SideCamOverlay.NONE, controller.update(true, false, false, true, false, 1_050, gear = "R"))
        assertEquals(SideCamOverlay.NONE, controller.update(false, true, false, true, true, 1_100, gear = "R"))
        assertEquals(SideCamOverlay.NONE, controller.update(false, false, false, true, false, 1_150, gear = "D"))
        assertEquals(SideCamOverlay.RIGHT, controller.update(false, true, false, true, false, 1_200, gear = "D"))
    }

    @Test
    fun previewOnlyRequiresAdasOffAndAnOpenPreview() {
        // Preview-only mode activates only when ADAS AI is OFF and an overlay/360 needs camera frames.
        assertTrue(shouldRunCameraPreviewOnly(adasEnabled = false, turnSignalOverlayActive = true, fullScreen360Open = false))
        assertTrue(shouldRunCameraPreviewOnly(adasEnabled = false, turnSignalOverlayActive = false, fullScreen360Open = true))
        assertFalse(shouldRunCameraPreviewOnly(adasEnabled = false, turnSignalOverlayActive = false, fullScreen360Open = false))
        assertFalse(shouldRunCameraPreviewOnly(adasEnabled = true, turnSignalOverlayActive = true, fullScreen360Open = true))
    }

    @Test
    fun sideOverlayBoundsMatchAppPaneExactCoordinatesAndFlagsNeverBlockIme() {
        assertArrayEquals(intArrayOf(96, 60, 560, 720), sideCamOverlayBounds(SideCamOverlay.LEFT, 1f, 1600, 720))
        assertArrayEquals(intArrayOf(1040, 60, 1504, 720), sideCamOverlayBounds(SideCamOverlay.RIGHT, 1f, 1600, 720))
        assertNull(sideCamOverlayBounds(SideCamOverlay.NONE, 1f, 1600, 720))

        // Scaled display metrics (1.5x -> 2400x1080) scale identically to AppPane.
        assertArrayEquals(intArrayOf(144, 90, 840, 1080), sideCamOverlayBounds(SideCamOverlay.LEFT, 1.5f, 2400, 1080))
        assertArrayEquals(intArrayOf(1560, 90, 2256, 1080), sideCamOverlayBounds(SideCamOverlay.RIGHT, 1.5f, 2400, 1080))

        // Window flags must NEVER set FLAG_ALT_FOCUSABLE_IM and MUST set NOT_FOCUSABLE | NOT_TOUCH_MODAL.
        assertTrue((TURN_CAM_OVERLAY_WINDOW_FLAGS and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue((TURN_CAM_OVERLAY_WINDOW_FLAGS and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0)
        assertTrue((TURN_CAM_OVERLAY_WINDOW_FLAGS and WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED) != 0)
        assertEquals(0, TURN_CAM_OVERLAY_WINDOW_FLAGS and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
    }

    // ── Phase 2: full-360 priority table ────────────────────────────────────────────────────────

    @Test
    fun reverseBeatsHazardBeatsTurnSignalForFull360() {
        val c = TurnSignalCameraController()
        // Reverse beats hazard: R=true, hazard=true → REAR
        c.update(true, true, hazard = true, true, false, nowMs = 1_000L, gear = "R")
        assertEquals(CameraViewAngle.REAR, c.requestedFull360)
        // Hazard beats single turn signal: no R, hazard=true → ALL_4
        c.update(true, false, hazard = true, true, false, nowMs = 2_000L, gear = "D")
        assertEquals(CameraViewAngle.ALL_4, c.requestedFull360)
        // Turn signal alone → no full360
        c.update(true, false, hazard = false, true, false, nowMs = 3_000L, gear = "D")
        assertEquals(CameraViewAngle.ALL_4, c.requestedFull360) // still in hold from hazard
    }

    @Test
    fun hazardWithOneBlinkerActiveFlagStillOpensAll4() {
        // Owner fires hazard=true even when only one physical bit arrives first.
        val c = TurnSignalCameraController()
        c.update(true, false, hazard = true, true, false, nowMs = 1_000L, gear = "D")
        assertEquals(CameraViewAngle.ALL_4, c.requestedFull360)
        c.update(false, true, hazard = true, true, false, nowMs = 1_200L, gear = "D")
        assertEquals(CameraViewAngle.ALL_4, c.requestedFull360)
        // Both bits without hazard flag also yields ALL_4
        c.update(true, true, hazard = false, true, false, nowMs = 1_400L, gear = "D")
        assertEquals(CameraViewAngle.ALL_4, c.requestedFull360)
    }

    @Test
    fun holdWindowKeepsFull360OpenAcross400MsBlinkTrough() {
        val c = TurnSignalCameraController()
        // Hazard ON
        c.update(true, true, hazard = true, true, false, nowMs = 10_000L, gear = "D")
        assertEquals(CameraViewAngle.ALL_4, c.requestedFull360)
        // Hazard OFF for 400 ms (blink trough) — still in hold
        c.update(false, false, hazard = false, true, false, nowMs = 10_400L, gear = "D")
        assertEquals(CameraViewAngle.ALL_4, c.requestedFull360)
        // Still in hold at 1799 ms
        c.update(false, false, hazard = false, true, false, nowMs = 10_000L + TURN_SIGNAL_CAMERA_HOLD_MS - 1L, gear = "D")
        assertEquals(CameraViewAngle.ALL_4, c.requestedFull360)
        // Closes cleanly at 1800 ms
        c.update(false, false, hazard = false, true, false, nowMs = 10_000L + TURN_SIGNAL_CAMERA_HOLD_MS, gear = "D")
        assertNull(c.requestedFull360)
    }

    @Test
    fun leavingRClosesRear360AfterHoldWindow() {
        val c = TurnSignalCameraController()
        c.update(false, false, hazard = false, true, false, nowMs = 5_000L, gear = "R")
        assertEquals(CameraViewAngle.REAR, c.requestedFull360)
        // Gear goes to D at t=6000
        c.update(false, false, hazard = false, true, false, nowMs = 6_000L, gear = "D")
        assertEquals(CameraViewAngle.REAR, c.requestedFull360) // still in hold
        // Still open at 1799 ms after last R signal
        c.update(false, false, hazard = false, true, false, nowMs = 5_000L + TURN_SIGNAL_CAMERA_HOLD_MS - 1L, gear = "D")
        assertEquals(CameraViewAngle.REAR, c.requestedFull360)
        // Closes at 1800 ms
        c.update(false, false, hazard = false, true, false, nowMs = 5_000L + TURN_SIGNAL_CAMERA_HOLD_MS, gear = "D")
        assertNull(c.requestedFull360)
    }

    @Test
    fun dismissSuppressesOnlySideOverlayNotFull360() {
        val c = TurnSignalCameraController()
        // Start left turn — has both side overlay and no full360 (no hazard/R)
        c.update(true, false, hazard = false, true, false, nowMs = 1_000L, gear = "D")
        assertEquals(SideCamOverlay.LEFT, c.activeSide)
        assertNull(c.requestedFull360)
        // Dismiss clears side overlay
        c.dismissCurrentTurn(nowMs = 1_200L)
        assertEquals(SideCamOverlay.NONE, c.activeSide)
        assertNull(c.requestedFull360) // full360 unaffected (was already null)
        // Now hazard fires — full360 opens to ALL_4; dismiss does not close it
        c.update(true, true, hazard = true, true, false, nowMs = 2_000L, gear = "D")
        assertEquals(CameraViewAngle.ALL_4, c.requestedFull360)
        c.dismissCurrentTurn(nowMs = 2_200L) // dismiss is for side overlay only
        assertEquals(CameraViewAngle.ALL_4, c.requestedFull360) // full360 unaffected
    }

    @Test
    fun autoOpen360ToggleSuppressesHazardAndReverseFullScreen() {
        val c = TurnSignalCameraController()
        c.update(true, true, hazard = true, true, false, nowMs = 1_000L, gear = "R",
            autoOpen360OnHazard = false, autoOpen360OnReverse = false)
        assertNull(c.requestedFull360)
        c.update(false, false, hazard = false, true, false, nowMs = 2_000L, gear = "R",
            autoOpen360OnHazard = true, autoOpen360OnReverse = true)
        assertEquals(CameraViewAngle.REAR, c.requestedFull360)
    }
}
