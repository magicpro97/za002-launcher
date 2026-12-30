package com.magicpro97.za002launcher.engine

import com.magicpro97.za002launcher.domain.engine.EngineRect
import com.magicpro97.za002launcher.domain.engine.engineHeaderFits
import com.magicpro97.za002launcher.domain.engine.EnginePreferences
import com.magicpro97.za002launcher.domain.engine.EnginePreferenceAction
import com.magicpro97.za002launcher.domain.engine.enginePreferenceAfter
import com.magicpro97.za002launcher.detect.DetectGate
import org.junit.Assert.*
import org.junit.Test

class EngineUiAdmissionTest {
    @Test fun visibilityDeadlineUsesEarliestExpiryAndNeverStretches() {
        assertEquals(1L, engineAdmissionRemaining(499, 0, 0, 0, 1, 3000))
        assertEquals(0L, engineAdmissionRemaining(500, 0, 0, 0, 1, 3000))
        assertEquals(1L, engineAdmissionRemaining(35000, 34998, 34998, 34998, 1, 3000))
        assertEquals(0L, engineAdmissionRemaining(35001, 35000, 35000, 35000, 1, 3000))
        assertEquals(0L, engineAdmissionRemaining(100, 101, 100, 100, 1, 3000))
        assertEquals(0L, engineAdmissionRemaining(100, 100, 100, 100, 1, 0))
    }

    @Test fun queuedClickCannotBorrowRecoveredParkReverseProofOrForeground() {
        val proof = Any()
        val token = EngineTapEpoch(1, 2, proof, 3, 4, 5, 0)
        assertTrue(token.matches(EngineTapEpoch(1, 2, proof, 3, 4, 5, 0)))
        assertFalse(token.matches(token.copy(readyPark = 2)))
        assertFalse(token.matches(token.copy(reverse = 3)))
        assertFalse(token.matches(token.copy(proof = Any())))
        assertFalse(token.matches(token.copy(foreground = 4)))
        assertFalse(token.matches(token.copy(warning = 5)))
        assertFalse(token.matches(token.copy(stock = 6)))
        assertFalse(token.matches(null))
    }

    @Test fun queuedTapCannotBorrowRecoveredCameraOrAdas() {
        val detect = DetectGate()
        val proof = Any()
        fun capture() = detect.engineInterruption.value.takeIf { !it.blocked }?.let {
            EngineTapEpoch(1, 2, proof, 3, 4, 5, it.generation)
        }
        val admissions: List<(Boolean) -> Unit> = listOf(
            { detect.previewActive = it },
            { detect.setCameraBusy(it) },
            { detect.live = it },
            { detect.setAnalysisLive(it) },
        )
        for (set in admissions) {
            val click = requireNotNull(capture())
            set(false)
            assertTrue(click.matches(capture()))
            set(true)
            assertNull(capture())
            val activeGeneration = detect.engineInterruption.value.generation
            set(true)
            assertEquals(activeGeneration, detect.engineInterruption.value.generation)
            set(false) // No collector runs between these synchronous transitions.
            assertFalse(click.matches(capture()))
        }
        detect.previewActive = true
        detect.setCameraBusy(true)
        detect.previewActive = false
        assertNull(capture())
        detect.setCameraBusy(false)
        assertNotNull(capture())
        val beforeError = requireNotNull(capture())
        detect.previewActive = true
        detect.reportCameraError("fixture")
        assertFalse(detect.previewActiveFlow.value)
        assertFalse(beforeError.matches(capture()))
        val beforeReset = requireNotNull(capture())
        detect.previewActive = true
        detect.source = com.magicpro97.za002launcher.detect.AdasSource.NONE
        assertFalse(detect.previewActiveFlow.value)
        assertFalse(beforeReset.matches(capture()))
    }

    @Test fun fixedHomeSlotRequiresFullMeasuredGeometryAndIndependentGuards() {
        val header = EngineRect(1040f, 0f, 1504f, 64f)
        assertTrue(engineHeaderFits(1600, 720, 1f, header, 1210f, 1290f, false, null))
        assertFalse(engineHeaderFits(1600, 720, 1f, header, 1210.1f, 1290f, false, null))
        assertFalse(engineHeaderFits(1600, 720, 1f, header, 1210f, 1289.9f, false, null))
        assertFalse(engineHeaderFits(1600, 720, 1f, header, null, 1496f, false, null))
        assertFalse(engineHeaderFits(1600, 720, 1f, header, 1183f, null, false, null))
        assertFalse(engineHeaderFits(1600, 720, 1f, header, 1183f, 1496f, true, null))
        assertFalse(engineHeaderFits(1600, 720, 1f, header, 1183f, 1496f, false, EngineRect(1200f, 0f, 1256f, 56f)))
        assertFalse(engineHeaderFits(1600, 720, 1f, header, 1183f, 1496f, false, EngineRect(Float.NaN, 0f, 1256f, 56f)))
        assertFalse(engineHeaderFits(1600, 720, 1.25f, header, 1183f, 1496f, false, null))
        assertFalse(engineHeaderFits(1599, 720, 1f, header, 1183f, 1496f, false, null))
        assertFalse(engineHeaderFits(1600, 720, 1f, header.copy(left = 1039f), 1183f, 1496f, false, null))
    }

    @Test fun documentedAaosPropertySeamRejectsWrongPropertyOrAreaAndUnapprovedRoute() {
        val token = Any()
        val e = com.magicpro97.za002launcher.domain.engine.EngineSourceEvidence(
            com.magicpro97.za002launcher.domain.engine.EngineSourceSemantic.AAOS_PEDAL_PERCENT, token, 1, true, true, true)
        val s = com.magicpro97.za002launcher.domain.engine.AaosPedalPropertySample(291504911, 0, true, 100_000_000L, 50f)
        assertEquals(.5, requireNotNull(com.magicpro97.za002launcher.domain.engine.qualifyAaosPedal(e, s, 100)).normalized, .0001)
        assertNull(com.magicpro97.za002launcher.domain.engine.qualifyAaosPedal(e, s.copy(propertyId = 1), 100))
        assertNull(com.magicpro97.za002launcher.domain.engine.qualifyAaosPedal(e, s.copy(areaId = 1), 100))
        assertNull(com.magicpro97.za002launcher.domain.engine.qualifyAaosPedal(e, s.copy(available = false), 100))
        assertNull(com.magicpro97.za002launcher.domain.engine.qualifyAaosPedal(e.copy(existingAccess = false), s, 100))
        val route = com.magicpro97.za002launcher.domain.engine.EngineAudioRouteGrant(token, 1, 100, true, true, true)
        assertTrue(route.qualified(100))
        assertFalse(route.copy(nonPreemptivePriority = false).qualified(100))
        assertFalse(route.copy(warningPrecedenceVerified = false).qualified(100))
        assertFalse(route.qualified(600))
    }

    @Test fun previewConsentIsIndependentAndNoMutationWithoutFreshAdmission() {
        val off = EnginePreferences()
        assertNull(enginePreferenceAfter(off, EnginePreferenceAction.ConsentPreview, false))
        assertNull(enginePreferenceAfter(off, EnginePreferenceAction.ToggleDrive, false))
        val preview = requireNotNull(enginePreferenceAfter(off, EnginePreferenceAction.ConsentPreview, true))
        assertTrue(preview.previewConsented)
        assertFalse(preview.driveEnabled)
        val on = requireNotNull(enginePreferenceAfter(preview, EnginePreferenceAction.ToggleDrive, true))
        assertTrue(on.previewConsented)
        assertTrue(on.driveEnabled)
        val disabled = requireNotNull(enginePreferenceAfter(on, EnginePreferenceAction.ToggleDrive, true))
        assertTrue(disabled.previewConsented)
        assertFalse(disabled.driveEnabled)
    }
}
