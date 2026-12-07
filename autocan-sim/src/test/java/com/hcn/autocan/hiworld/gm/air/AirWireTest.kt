package com.hcn.autocan.hiworld.gm.air

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Guards the copied [AirWire] against drift from app/: the writer must emit the vendor's 103 slots and
 * a value written must read back identical. If Air.kt in app/ changes, copy it over and this fails
 * until the two line up again.
 */
class AirWireTest {

    @Test
    fun writerEmits103SlotsAndRoundTrips() {
        val parcel = FakeParcel()
        val source = AIR(
            powerFlag = 1,
            windLevel = 3,
            windMode = 2,
            leftTempNum = "22.5",
            rightTempNum = "24.0",
            leftTempValue = 22.5f,
            rightTempValue = 24.0f,
        )

        AirWire.write(parcel, source)
        assertEquals("AIR writer must keep the vendor's 103-slot layout", 103, parcel.writes)

        val read = AirWire.read(parcel)
        assertEquals(1, read.powerFlag)
        assertEquals(3, read.windLevel)
        assertEquals(2, read.windMode)
        assertEquals("22.5", read.leftTempNum)
        assertEquals("24.0", read.rightTempNum)
        assertEquals(22.5f, read.leftTempValue, 0.0f)
        assertEquals(24.0f, read.rightTempValue, 0.0f)
    }

    /** A flat FIFO that stands in for android.os.Parcel (a stub on the JVM). */
    private class FakeParcel : AirParcel {
        private val ops = ArrayDeque<Any?>()
        var writes = 0

        override fun writeString(value: String?) { ops.addLast(value); writes++ }
        override fun writeInt(value: Int) { ops.addLast(value); writes++ }
        override fun writeFloat(value: Float) { ops.addLast(value); writes++ }
        override fun writeIntArray(value: IntArray?) { ops.addLast(value); writes++ }

        override fun readString(): String? = ops.removeFirst() as String?
        override fun readInt(): Int = ops.removeFirst() as Int
        override fun readFloat(): Float = ops.removeFirst() as Float
        override fun readIntArray(): IntArray? = ops.removeFirst() as IntArray?
    }
}
