package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.data.adas.AdasInputs
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.signals.TurnSignals
import com.magicpro97.za002launcher.data.speed.UsbSpeed
import com.magicpro97.za002launcher.data.usb.UsbFrameRouter
import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.Vf3CanFrame
import com.magicpro97.za002launcher.activitycenter.ActiveRecording
import com.magicpro97.za002launcher.activitycenter.TpmsDebugOverride
import com.magicpro97.za002launcher.activitycenter.TripLog
import com.magicpro97.za002launcher.data.BugSnapshot
import com.magicpro97.za002launcher.data.Http
import com.magicpro97.za002launcher.data.TrimCallbacks
import com.magicpro97.za002launcher.detect.AdasSource
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.DetectGate
import com.magicpro97.za002launcher.detect.DetectionBus
import com.magicpro97.za002launcher.detect.Frame
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import com.magicpro97.za002launcher.detect.TurnCameraTrial
import com.magicpro97.za002launcher.detect.LauncherWindow
import com.magicpro97.za002launcher.detect.OverlayWindow
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.detect.gl.CameraGlEngine
import com.magicpro97.za002launcher.domain.adas.LaneDeparture
import com.magicpro97.za002launcher.domain.adas.LaneDepartureSide
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rounds 15-21 moved static `object`s / companion singletons to Hilt. One instance per process is Hilt's job
 * (`@Singleton` in `SingletonComponent`); this pins the annotation and that the bridge state now
 * lives on the instance, not on a class.
 */
class HiltSingletonsTest {

    @Test
    fun formerObjectsAreHiltSingletons() {
        val types = listOf(
            Http::class.java, TripLog::class.java, CanAccessibilityBridge::class.java,
            Stock360Handover::class.java, CameraGlEngine::class.java,
            DetectionBus::class.java, LauncherWindow::class.java, CameraPreviewBridge::class.java,
            DetectGate::class.java, UsbFrameRouter::class.java, GearSource::class.java, DrivingLock::class.java,
            UsbSpeed::class.java, TurnSignals::class.java, AdasInputs::class.java,
            BugSnapshot::class.java, TpmsDebugOverride::class.java, OverlayWindow::class.java,
            TrimCallbacks::class.java, ActiveRecording::class.java,
        )
        for (type in types) {
            assertTrue("${type.simpleName} must be @Singleton", type.isAnnotationPresent(Singleton::class.java))
            assertNull("${type.simpleName} must not keep a static INSTANCE", type.declaredFields.firstOrNull { it.name == "INSTANCE" })
            assertNull("${type.simpleName} must not keep a static shared", type.declaredFields.firstOrNull { it.name == "shared\$delegate" })
        }
    }

    @Test
    fun bridgeStateIsPerInstanceAndKeepsLastGoodReading() {
        val a = CanAccessibilityBridge()
        val b = CanAccessibilityBridge()
        val climate = ClimateState(acOn = true, leftTemp = "22", rightTemp = "22", fanLevel = 3)
        a.publish(climate, 80)
        a.publish(ClimateState(), 120)
        assertEquals(climate, a.climate.value)
        assertEquals(80, a.battery.value)
        assertNull(b.climate.value)
        assertNull(b.battery.value)
    }

    @Test
    fun handoverStateLivesOnTheInstanceThroughBeginAndCancel() {
        val handover = Stock360Handover()
        val token = checkNotNull(handover.begin())
        assertTrue(handover.blocked())
        assertTrue(handover.isPending(token))
        assertNull("second begin while blocked", handover.begin())
        assertFalse("state is per instance, not static", Stock360Handover().blocked())
        assertTrue(handover.cancel(token))
        assertFalse(handover.blocked())
        assertFalse(handover.isPending(token))
        assertNotNull("free again after cancel", handover.begin())
    }

    @Test
    fun detectionBusDropsStaleSessionsAndClearsOnBegin() {
        val bus = DetectionBus()
        val frame = Frame(null, emptyList(), emptyList(), null, 0)
        val lane = LaneDeparture(LaneDepartureSide.LEFT, 123L)
        val old = bus.beginSession()
        val next = bus.beginSession()
        assertEquals("generation increases", old + 1, next)
        assertTrue(bus.ownsSession(next))
        assertFalse(bus.ownsSession(old))

        bus.publish(old, frame)
        bus.publishLane(old, lane)
        assertNull("stale session cannot publish a frame", bus.frames.value)
        assertNull("stale session cannot publish a lane warning", bus.laneDeparture.value)

        bus.publish(next, frame)
        bus.publishLane(next, lane)
        assertSame(frame, bus.frames.value)
        assertSame(frame, bus.latest)
        assertSame(lane, bus.laneDeparture.value)

        bus.beginSession()
        assertNull("beginSession resets the frame", bus.frames.value)
        assertNull("beginSession resets the lane warning", bus.laneDeparture.value)
        assertNull("state is per instance, not static", DetectionBus().latest)
    }

    @Test
    fun launcherWindowForegroundUpdatesFlagAndFlow() {
        val window = LauncherWindow()
        assertNull(window.appPane)
        assertNull(window.panePackage)
        window.setForeground(false)
        assertFalse(window.visible)
        assertFalse(window.foreground.value)
        window.setForeground(true)
        assertTrue(window.visible)
        assertTrue(window.foreground.value)
        assertFalse("state is per instance, not static", LauncherWindow().visible)
    }

    @Test
    fun cameraPreviewBridgeKeepsRequestsAndTrialOnTheInstance() {
        val bridge = CameraPreviewBridge()
        assertEquals(SideCamOverlay.NONE, bridge.requestedSideOverlay)
        assertFalse(bridge.fullScreen360Open)
        assertNull(bridge.turnCameraTrial.value)

        bridge.requestedSideOverlay = SideCamOverlay.LEFT
        bridge.fullScreen360Open = true
        val trial = TurnCameraTrial(SideCamOverlay.LEFT)
        bridge.setTurnCameraTrial(trial)
        assertEquals(SideCamOverlay.LEFT, bridge.requestedSideOverlay)
        assertTrue(bridge.fullScreen360Open)
        assertSame(trial, bridge.turnCameraTrial.value)

        val other = CameraPreviewBridge()
        assertEquals("state is per instance, not static", SideCamOverlay.NONE, other.requestedSideOverlay)
        assertFalse(other.fullScreen360Open)
        assertNull(other.turnCameraTrial.value)

        bridge.setTurnCameraTrial(null)
        assertNull(bridge.turnCameraTrial.value)
    }

    @Test
    fun detectGateKeepsFlagsAndSourceStateOnTheInstance() {
        val gate = DetectGate()
        assertFalse(gate.enabled)
        assertFalse(gate.launcherHoldingCamera0)
        assertEquals(AdasSource.NONE, gate.sourceFlow.value)

        gate.enabled = true
        gate.launcherHoldingCamera0 = true
        assertTrue("mirror of adasEnabled", gate.enabled)
        assertTrue(gate.launcherHoldingCamera0)

        gate.live = true
        gate.source = AdasSource.CAMERA
        gate.previewActive = true
        assertTrue(gate.liveFlow.value)
        assertEquals(AdasSource.CAMERA, gate.sourceFlow.value)
        assertTrue(gate.previewActiveFlow.value)

        gate.reportCameraError("no-camera")
        assertEquals(AdasSource.CAMERA_ERROR, gate.sourceFlow.value)
        assertEquals("no-camera", gate.cameraErrorReasonFlow.value)
        assertFalse(gate.previewActive)

        gate.live = false
        assertEquals("going offline resets the source", AdasSource.NONE, gate.source)
        assertNull(gate.cameraErrorReason)

        val other = DetectGate()
        assertFalse("state is per instance, not static", other.enabled)
        assertFalse(other.launcherHoldingCamera0)
    }

    @Test
    fun liveCanBusKeepsReverseAndDrivingStateOnTheInstance() {
        val bus = TestBus()
        assertFalse(bus.reversing)
        assertNull(bus.lock.driving.value)

        bus.setMirroredGear("R")
        assertTrue("Settings mirror alone reverses", bus.reversing)
        bus.gear = "D"
        assertFalse("USB gear supersedes the mirror", bus.reversing)
        bus.setMcuReverse(true)
        assertTrue("MCU reverse is independent of both gears", bus.reversing && bus.mcuReversing)
        assertTrue(runBlocking { bus.reverseChanges.first() })
        bus.setMcuReverse(false)
        assertFalse(runBlocking { bus.reverseChanges.first() })

        bus.lock.updateParkedFrame("P", 0, 100L)
        assertEquals(100L, bus.lock.parkedFrameAtMs.value)
        bus.lock.updateParkedFrame("P", 3, 120L)
        assertEquals(0L, bus.lock.parkedFrameAtMs.value)

        val frame = Vf3CanFrame(
            speedKmh = 4, gear = "D", parkingBrake = false, doorMask = 0, trunkOpen = false,
            seatbeltWarn = false, climateFlow = null, fanLevel = null, acOn = false, ready = true,
            eco = false, batteryPercent = null, rangeKm = null, powerPercent = null, turnLeft = true,
            turnRight = false, hazard = false, highBeam = false, lowBeam = false, fogLight = false,
        )
        bus.lock.updateDriving(frame, null, 200L)
        assertEquals("unconfirmed gear is dropped", null, bus.lock.driving.value?.gear)
        assertEquals(4, bus.lock.driving.value?.speedKmh)
        bus.adas.updateLaneDriving(frame, 200L)
        assertTrue(checkNotNull(bus.adas.laneDriving.value).left)
        bus.updateMotion(4, leftSignal = true, rightSignal = false)

        val other = TestBus()
        assertNull("state is per instance, not static", other.gear)
        assertNull(other.speed.kmh.value)

        bus.clear()
        assertNull(bus.lock.driving.value)
        assertNull(bus.adas.laneDriving.value)
        assertNull(bus.gear)
        assertNull(bus.speed.kmh.value)
        assertFalse(bus.signals.left.value)
        assertEquals(0L, bus.lock.parkedFrameAtMs.value)
        assertTrue("clear keeps the Settings mirror, as before", bus.reversing)
    }
}
