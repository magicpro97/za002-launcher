package com.magicpro97.za002launcher

import android.content.ContextWrapper
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.magicpro97.za002launcher.domain.USB_CAN_STALE_TIMEOUT_MS
import com.magicpro97.za002launcher.domain.VF3_USB_HEADER_BYTES
import com.magicpro97.za002launcher.domain.VF3_USB_MIN_FRAME
import com.magicpro97.za002launcher.domain.Vf3FrameAssembler
import com.magicpro97.za002launcher.domain.hasVf3Checksum
import com.magicpro97.za002launcher.domain.vf3Sync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy

/** v244 on the car: two readers shared one bus, and the starved one wiped it about ten times a second. */
class Vf3UsbCanSharedBusTest {
    private var now = 1_000L
    private val bus = TestBus()
    private val log = mutableListOf<String>()
    private val staleLines get() = log.count { it.startsWith("usb can stale") }

    private fun reader() = Vf3UsbCan(ContextWrapper(null), bus.router, { synchronized(log) { log += it } }, { now })

    /** Runs the real read loop until [read] throws; it returns the bytes of one USB read. */
    private fun Vf3UsbCan.pump(read: () -> ByteArray?) {
        val port = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(UsbSerialPort::class.java)) { _, method, args ->
            check(method.name == "read") { method.name }
            val bytes = read() ?: ByteArray(0)
            bytes.copyInto(args[0] as ByteArray)
            bytes.size
        } as UsbSerialPort
        try {
            readStream(1L, port, ByteArray(128), Vf3FrameAssembler(), "test")
        } catch (_: EndOfStream) {
        }
    }

    private class EndOfStream : IOException()

    private fun Vf3UsbCan.receive(frames: Int) {
        var left = frames
        pump { if (left-- > 0) FRAME else throw EndOfStream() }
    }

    @Test
    fun starvedReaderNeverClearsWhatAnotherReaderWrote() {
        val fed = reader().apply { start() }
        val starved = reader().apply { start() }
        starved.receive(3)
        var reads = 0
        starved.pump {
            // The read result of the previous round must have left the bus alone.
            if (reads > 0) assertNotNull("wiped after ${reads - 1} reads", bus.lock.driving.value)
            if (reads++ == 100) throw EndOfStream()
            now += 100
            fed.receive(2)
            null
        }
        assertEquals("D", bus.gear)
        assertEquals(12, bus.speed.kmh.value)
        assertEquals(0, staleLines)
    }

    @Test
    fun staleIsLoggedOncePerTransitionAndStillClearsItsOwnData() {
        val usb = reader().apply { start() }
        repeat(2) { round ->
            usb.receive(3)
            assertEquals("D", bus.gear)
            var reads = 0
            usb.pump {
                if (reads++ == 100) throw EndOfStream()
                now += USB_CAN_STALE_TIMEOUT_MS / 4
                null
            }
            assertNull(bus.lock.driving.value)
            assertNull(bus.gear)
            assertEquals(round + 1, staleLines)
        }
    }

    @Test
    fun readerRunsUntilItsLastOwnerStops() {
        val usb = reader()
        val old = Any()
        val new = Any()
        usb.start(old)
        usb.start(new)
        usb.receive(3)
        usb.stop(old)
        usb.receive(1)
        assertEquals("the new owner keeps its data", "D", bus.gear)
        assertNotNull(usb.frame.value)
        usb.stop(old)
        assertEquals("a repeated stop counts once", "D", bus.gear)
        usb.stop(new)
        assertNull(bus.gear)
        assertNull(usb.frame.value)
    }

    private companion object {
        /** Gear D, 12 km/h, READY. */
        val FRAME = ByteArray(VF3_USB_MIN_FRAME).also { frame ->
            vf3Sync.copyInto(frame)
            frame[VF3_USB_HEADER_BYTES] = 0x30
            frame[VF3_USB_HEADER_BYTES + 2] = 12
            frame[VF3_USB_HEADER_BYTES + 6] = 0x80.toByte()
            frame[frame.lastIndex] = (0..255).first {
                frame[frame.lastIndex] = it.toByte()
                frame.hasVf3Checksum()
            }.toByte()
        }
    }
}
