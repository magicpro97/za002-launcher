package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.climate.ClimateState
import com.magicpro97.za002launcher.domain.climate.decodeClimate
import com.magicpro97.za002launcher.domain.climate.encodeClimate
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.magicpro97.za002launcher.data.readClimateFrame
import com.magicpro97.za002launcher.data.saveClimateFrame
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Test

/** The cached frame is one pref string; a field that silently shifted would show the wrong temperature. */
class ClimateCacheTest {

    @Test
    fun roundTripsAFullFrame() {
        val frame = ClimateState(acOn = true, leftTemp = "22.5", rightTemp = "24", fanLevel = 3, airFlow = 2)
        assertEquals(frame, decodeClimate(encodeClimate(frame)))
        assertEquals("true|22.5|24|3|2", encodeClimate(frame))
    }

    @Test
    fun keepsDashesEmpty() {
        assertEquals(ClimateState(), decodeClimate(null))
        assertEquals(ClimateState(), decodeClimate(""))
        assertEquals(ClimateState(), decodeClimate("true|22.5"))
        assertEquals(ClimateState(), decodeClimate(encodeClimate(ClimateState())))
    }

    @Test
    fun survivesOneFieldMissing() {
        // A car that reports a temperature but no fan level, the shape a partial frame takes here.
        assertEquals(ClimateState(acOn = false, leftTemp = "18"), decodeClimate("false|18|?|?|?"))
    }

    /** Files and keys are written out here on purpose: an update must read what v244 left on the car. */
    @Test
    fun readsTheFrameAnOlderInstallStoredAndWritesBackToTheSameKey() {
        val stored = mutableMapOf("car_climate_last/frame" to "true|LO|24.0|?|2")
        val context = prefsContext(stored)
        val cached = ClimateState(acOn = true, leftTemp = "LO", rightTemp = "24.0", airFlow = 2)
        assertEquals(cached, decodeClimate(context.readClimateFrame()))

        context.saveClimateFrame(encodeClimate(cached.copy(fanLevel = 3)))
        assertEquals(mapOf("car_climate_last/frame" to "true|LO|24.0|3|2"), stored)
    }

    @Test
    fun firstInstallHasNoFrame() {
        assertEquals(null, prefsContext(mutableMapOf()).readClimateFrame())
    }

    private fun prefsContext(stored: MutableMap<String, String>) = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            assertEquals(Context.MODE_PRIVATE, mode)
            val pending = mutableMapOf<String, String>()
            val editor = fake<SharedPreferences.Editor> { self, method, args ->
                when (method) {
                    "putString" -> self.also { pending["$name/${args[0]}"] = args[1] as String }
                    "apply" -> { stored += pending; null }
                    else -> error("unexpected $method")
                }
            }
            return fake { _, method, args ->
                when (method) {
                    "getString" -> stored["$name/${args[0]}"] ?: args[1]
                    "edit" -> editor
                    else -> error("unexpected $method")
                }
            }
        }
    }

    private inline fun <reified T> fake(crossinline call: (Any, String, Array<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { self, method, args ->
            call(self, method.name, args ?: emptyArray())
        } as T
}
