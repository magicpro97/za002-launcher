package com.magicpro97.za002launcher.detect

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.data.applyLauncherConfig
import com.magicpro97.za002launcher.data.exportLauncherConfig
import com.magicpro97.za002launcher.data.camera.readBodyLines
import com.magicpro97.za002launcher.data.camera.writeBodyLine
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.camera.BodyLine
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.adas.bodyShare
import com.magicpro97.za002launcher.domain.adas.onBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BodyLineTest {
    private val box = Warning(ObjectClass.CAR, .9f, 0f, 0f, 100f, 100f, 1f, WarnLevel.RED)
    private val half = BodyLine(List(7) { 50 })

    @Test fun aboveBelowAndBisected() {
        assertEquals(0f, bodyShare(box.copy(bottom = 50f), half, 100, 100), 0f)
        assertEquals(1f, bodyShare(box.copy(top = 50f), half, 100, 100), 0f)
        assertEquals(.5f, bodyShare(box, half, 100, 100), 0f)
        assertEquals(0f, bodyShare(box.copy(right = 0f), half, 100, 100), 0f)
    }

    @Test fun frontSlopeAndFlatExtension() {
        val front = BodyLine.samples.getValue(CameraViewAngle.FRONT)
        val corner = box.copy(left = 5f, right = 20f, top = 60f, bottom = 80f)
        assertEquals(.5f, bodyShare(corner, front, 100, 100), .00001f)
        assertEquals(1f, bodyShare(corner.copy(left = 0f, right = 5f), front, 100, 100), 0f)
    }

    @Test fun inclusiveThresholdAndOff() {
        assertFalse(box.onBody(BodyLine(List(7) { 51 }), 100, 100))
        assertTrue(box.onBody(half, 100, 100))
        assertFalse(box.copy(top = 95f).onBody(null, 100, 100))
    }

    @Test fun heartbeatCountsBodyOutsideNms() {
        val stats = DetectionStats()
        stats.frame(false, 2)
        stats.bodyReject(box)
        stats.afterNms(null, box)
        assertTrue(stats.drain().contains("/2/1/1 drop=0/0/0/0/1"))
    }

    @Test fun codec() {
        for (line in BodyLine.samples.values) assertEquals(line, BodyLine.decode(line.encode()))
        assertEquals("0:1:2:3:4:5:100", BodyLine.decode("0:1:2:3:4:5:100")?.encode())
        for (bad in listOf("", "1:2:3:4:5:6", "x", "-1", "101", "1:2", "+1", " ")) {
            assertNull(BodyLine.decode("1:2:3:4:5:6:$bad"))
        }
        assertNull(BodyLine.decode("1:2:3:4:5:6"))
    }

    @Test fun isolatedByAngleAndOffAfterRemoval() {
        val prefs = mutablePreferencesOf()
        val rear = CameraViewAngle.REAR
        val front = CameraViewAngle.FRONT
        prefs[stringPreferencesKey("adas_body_line_FRONT")] = "broken"
        assertTrue(prefs.readBodyLines().isEmpty())
        prefs.writeBodyLine(rear, half)
        prefs.writeBodyLine(front, BodyLine.samples.getValue(front))
        assertEquals(half, prefs.readBodyLines()[rear])
        prefs.writeBodyLine(front, null)
        assertEquals(mapOf(rear to half), prefs.readBodyLines())
        assertNull(prefs[stringPreferencesKey("adas_body_line_FRONT")])
    }

    @Test fun backupRestoresAllFour() {
        val source = mutablePreferencesOf()
        BodyLine.samples.forEach { (angle, line) -> source.writeBodyLine(angle, line) }
        val json = JSONObject(exportLauncherConfig(source).toString())
        val target = mutablePreferencesOf()
        applyLauncherConfig(target, json)
        assertEquals(4, target.readBodyLines().size)
        assertEquals(BodyLine.samples, target.readBodyLines())
    }
}
