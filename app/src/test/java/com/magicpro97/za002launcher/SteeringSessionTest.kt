package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.detect.RegionRect
import com.magicpro97.za002launcher.detect.ReverseGuidelineMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SteeringSessionTest {
    private val session = ReverseSteeringSession()
    private val angle get() = session.sample.value?.packet?.rawAngle

    private fun receive(payload: String?, now: Long) = session.accept(SteeringPacket.parse(payload), now)
    private fun receive(angle: Int, now: Long) = receive("""{"angle":$angle,"speed":0}""", now)

    @Test fun angleFromBeforeReverseIsReadyWhenReverseStarts() {
        assertNull(angle)
        receive(120, 1)
        assertEquals(120, angle)
    }

    @Test fun badPacketsKeepTheLastAngle() {
        receive(-430, 1)
        for (bad in listOf(null, "broken", "{}", "[]", """{"angle":"1","speed":1}""", """{"angle":1.0,"speed":1}""",
            """{"angle":32767,"speed":0}""", """{"angle":0,"speed":-1}""", """{"angle":0,"speed":0} x""")) {
            assertNull(bad, SteeringPacket.parse(bad))
            receive(bad, 2)
            assertEquals(bad, -430, angle)
        }
        assertEquals(1L, session.sample.value?.receivedAtMs)
    }

    @Test fun anglePastFullLockDrawsFullLock() {
        val rect = RegionRect(0f, 0f, 640f, 360f)
        for ((over, lock) in listOf(541 to 540, 700 to 540, -560 to -540)) {
            receive(over, 1)
            assertEquals(ReverseGuidelineMath.guides(rect, lock), ReverseGuidelineMath.guides(rect, angle))
        }
    }
}
