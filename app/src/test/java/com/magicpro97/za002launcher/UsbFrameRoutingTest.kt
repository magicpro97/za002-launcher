package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.VF3_USB_HEADER_BYTES
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Test

/** What one USB frame writes, and in which order: reverse must be known before anything that depends on it. */
class UsbFrameRoutingTest {
    private val events = mutableListOf<String>()
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())

    private fun <T> watch(name: String, flow: Flow<T>, text: (T) -> Any? = { it }) {
        scope.launch { flow.collect { events += "$name=${text(it)}" } }
    }

    private fun bytes(gear: Int, speed: Int, turn: Int = 0, front: Int = 0) = ByteArray(20).also {
        byteArrayOf(0x2e, 3, 0x10).copyInto(it)
        it[VF3_USB_HEADER_BYTES] = (gear shl 4).toByte()
        it[VF3_USB_HEADER_BYTES + 1] = turn.toByte()
        it[VF3_USB_HEADER_BYTES + 2] = speed.toByte()
        it[VF3_USB_HEADER_BYTES + 4] = front.toByte()
        it[VF3_USB_HEADER_BYTES + 6] = 0x80.toByte()
        it[19] = (0xec - (3..18).sumOf { i -> it[i].toInt() and 0xff }).toByte()
    }

    @Test
    fun eachFrameWritesInAFixedOrder() {
        CarSignalsHarness().use { car ->
            val bus = car.bus
            val usb = Vf3UsbCan(car.context, bus.router, {})
            val emit = Vf3UsbCan::class.java.getDeclaredMethod("emitDecoded", ByteArray::class.java, Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
            fun send(vararg frame: ByteArray) = frame.forEach { emit.invoke(usb, it, it.size) }
            fun took(): List<String> = events.toList().also { events.clear() }

            watch("driving", bus.lock.driving) { s -> s?.let { "${it.gear} ${it.speedKmh} ${it.parkedConfirmed}" } }
            watch("parkedAt", bus.lock.parkedFrameAtMs)
            watch("lane", bus.adas.laneDriving) { s -> s?.let { "${it.gear} ${it.speedKmh} ${it.left}${it.right}${it.hazard}" } }
            watch("speed", bus.speed.kmh)
            watch("left", bus.signals.left)
            watch("right", bus.signals.right)
            watch("reverse", bus.reverseChanges)
            watch("near", bus.adas.nearField) { it.front }
            watch("frame", usb.frame) { it?.gear }
            took()

            send(bytes(gear = 3, speed = 30))
            assertEquals("one frame alone only moves the driving lock", listOf("driving=null 30 false"), took())
            send(bytes(gear = 3, speed = 30))
            assertEquals(listOf("driving=D 30 false", "lane=D 30 falsefalsefalse", "speed=30", "frame=D"), took())
            assertEquals("D", bus.gear)

            send(bytes(gear = 1, speed = 30))
            assertEquals("the first raw R reverses before the filter agrees", listOf("driving=null 30 false", "reverse=true"), took())
            send(bytes(gear = 1, speed = 30))
            assertEquals(listOf("driving=R 30 false", "lane=R 30 falsefalsefalse", "frame=R"), took())

            send(bytes(gear = 3, speed = 30))
            assertEquals("one D frame does not leave reverse", listOf("driving=null 30 false"), took())
            assertEquals("R", bus.gear)
            send(bytes(gear = 3, speed = 30))
            assertEquals(listOf("driving=D 30 false", "lane=D 30 falsefalsefalse", "reverse=false", "frame=D"), took())

            send(bytes(gear = 3, speed = 5, turn = 1), bytes(gear = 3, speed = 5, turn = 1))
            assertEquals(
                "a turn signal is not filtered; the speed drop waits for its second frame",
                listOf("lane=D 30 truefalsefalse", "left=true", "frame=D", "driving=D 5 false", "lane=D 5 truefalsefalse", "speed=5", "frame=D"),
                took(),
            )
            send(bytes(gear = 3, speed = 5, turn = 5))
            assertEquals("hazard mutes the turn signal", listOf("lane=D 5 truefalsetrue", "left=false", "frame=D"), took())
            repeat(3) { send(bytes(gear = 3, speed = 5, front = 1)) }
            assertEquals(listOf("lane=D 5 falsefalsefalse", "frame=D", "near=1"), took())

            bus.setMirroredGear("R")
            bus.clear()
            assertEquals(
                "losing the bus clears everything and falls back to the mirrored gear",
                listOf("near=0", "lane=null", "driving=null", "speed=null", "reverse=true"),
                took(),
            )
        }
        scope.cancel()
    }
}
