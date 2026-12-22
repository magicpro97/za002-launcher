package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.activitycenter.TripLog
import com.magicpro97.za002launcher.data.Http
import com.magicpro97.za002launcher.detect.Stock360Handover
import com.magicpro97.za002launcher.detect.gl.CameraGlEngine
import javax.inject.Singleton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rounds 15-16 moved static `object`s / companion singletons to Hilt. One instance per process is Hilt's job
 * (`@Singleton` in `SingletonComponent`); this pins the annotation and that the bridge state now
 * lives on the instance, not on a class.
 */
class HiltSingletonsTest {

    @Test
    fun formerObjectsAreHiltSingletons() {
        val types = listOf(
            Http::class.java, TripLog::class.java, CanAccessibilityBridge::class.java,
            Stock360Handover::class.java, CameraGlEngine::class.java,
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
}
