package com.hcn.autocan.hiworld.gm.air

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * Guards the AIR wire format: the reader has to consume the writer's 103 slots in the same order,
 * so swapping two fields - or dropping one - fails here instead of on the unit.
 */
class AirWireTest {

    @Test
    fun roundTripKeepsWireOrder() {
        val sent = AIR(
            powerFlag = 1,
            windLevel = 5,
            windMode = 3,
            leftTempNum = "22.5",
            rightTempNum = "LO",
            leftTempValue = 22.5f,
            rightTempValue = 0f,
        )
        val parcel = FakeParcel()
        AirWire.write(parcel, sent)
        assertEquals("slot count changed: re-check AIR.writeToParcel in the vendor APK", 103, parcel.slots)

        val got = AirWire.read(parcel.rewind())
        assertEquals(1, got.powerFlag)
        assertEquals(5, got.windLevel)
        assertEquals(3, got.windMode)
        assertEquals("22.5", got.leftTempNum)
        assertEquals("LO", got.rightTempNum)
        assertEquals(22.5f, got.leftTempValue, 0f)
        assertEquals(0, parcel.remaining())
    }

    /** android.os.Parcel is a stub on the JVM, so the codec runs against a byte buffer instead. */
    private class FakeParcel : AirParcel {
        private val bytes = ByteArrayOutputStream()
        private val writer = DataOutputStream(bytes)
        private lateinit var reader: DataInputStream
        var slots = 0
            private set

        override fun writeString(value: String?) {
            slots++
            if (value == null) {
                writer.writeInt(0)
            } else {
                writer.writeInt(1)
                writer.writeUTF(value)
            }
        }

        override fun writeInt(value: Int) {
            slots++
            writer.writeInt(value)
        }

        override fun writeFloat(value: Float) {
            slots++
            writer.writeFloat(value)
        }

        override fun writeIntArray(value: IntArray?) {
            slots++
            if (value == null) {
                writer.writeInt(-1)
            } else {
                writer.writeInt(value.size)
                value.forEach { writer.writeInt(it) }
            }
        }

        fun rewind(): FakeParcel {
            reader = DataInputStream(ByteArrayInputStream(bytes.toByteArray()))
            return this
        }

        fun remaining(): Int = reader.available()

        override fun readString(): String? {
            if (reader.readInt() == 0) return null
            return reader.readUTF()
        }

        override fun readInt(): Int = reader.readInt()

        override fun readFloat(): Float = reader.readFloat()

        override fun readIntArray(): IntArray? {
            val size = reader.readInt()
            if (size < 0) return null
            return IntArray(size) { reader.readInt() }
        }
    }
}
