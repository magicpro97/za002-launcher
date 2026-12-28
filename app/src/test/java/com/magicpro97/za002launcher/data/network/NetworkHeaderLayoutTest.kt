package com.magicpro97.za002launcher.data.network

import org.junit.Assert.*
import org.junit.Test

class NetworkHeaderLayoutTest {
    @Test fun measuredWorstCaseBellAndClockDetermineFixedSlotBounds() {
        val result = networkHeaderLayout(464, 96, 128, true, false, true, false)
        assertNotNull(result)
        assertEquals(8, result!!.clockStart)
        assertEquals(128, result.clockWidth)
        assertEquals(144, result.wifiStart)
        assertEquals(216, result.mobileStart)
        assertEquals(288, result.airplaneStart)
        assertEquals(360, result.bellStart)
        assertEquals(96, result.bellWidth)
    }

    @Test fun measuredTextCannotBeClippedToForceLayout() {
        assertNull(networkHeaderLayout(464, 96, 129, true, true, true, true))
        assertNull(networkHeaderLayout(464, 97, 128, true, true, true, true))
        assertNull(networkHeaderLayout(464, 63, 128, true, true, true, true))
        assertNull(networkHeaderLayout(464, 96, -1, true, true, true, true))
    }

    @Test fun lossHidesAffectedControlWithoutChangingReservedGeometryUntilPark() {
        val original = networkHeaderLayout(464, 96, 128, true, true, true, false)
        val lossOfOne = networkHeaderLayout(464, 96, 128, false, true, false, true)
        val lossOfAllWhileUnconfirmed = networkHeaderLayout(464, 96, 128, false, false, false, true)
        assertEquals(original, lossOfOne)
        assertEquals(original, lossOfAllWhileUnconfirmed)
        assertNull(networkHeaderLayout(464, 96, 128, false, false, true, true))
    }

    @Test fun zeroSupportPreservesOriginalAndCannotIntroduceGroupWhileUnconfirmed() {
        assertNull(networkHeaderLayout(464, 96, 128, false, false, false, false))
        assertNull(networkHeaderLayout(464, 96, 128, true, false, false, false))
        assertNotNull(networkHeaderLayout(464, 96, 128, false, true, true, false))
    }
}
