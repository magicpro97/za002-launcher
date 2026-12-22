package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.activitycenter.TripLog
import com.magicpro97.za002launcher.data.Http
import javax.inject.Singleton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round 15 moved three static `object`s to Hilt. One instance per process is Hilt's job
 * (`@Singleton` in `SingletonComponent`); this pins the annotation and that the bridge state now
 * lives on the instance, not on a class.
 */
class HiltSingletonsTest {

    @Test
    fun formerObjectsAreHiltSingletons() {
        for (type in listOf(Http::class.java, TripLog::class.java, CanAccessibilityBridge::class.java)) {
            assertTrue("${type.simpleName} must be @Singleton", type.isAnnotationPresent(Singleton::class.java))
            assertNull("${type.simpleName} must not keep a static INSTANCE", type.declaredFields.firstOrNull { it.name == "INSTANCE" })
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
}
