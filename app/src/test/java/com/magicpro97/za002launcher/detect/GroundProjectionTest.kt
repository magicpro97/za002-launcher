package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.camera.CameraMap
import org.junit.Assert.*
import org.junit.Test

class GroundProjectionTest {
    private val map = CameraMap.from(listOf(0,1,2,3), listOf(0,0,270,90))
    private val eyes = listOf(0.0,180.0,-90.0,90.0).map {
        GroundEye(0.0,0.0,1.0, Math.toRadians(it), Math.PI/4,0.0,
            100.0,100.0,160.0,100.0,1.5,listOf(0.0,0.0,0.0,0.0))
    }
    private val profile = GroundProfile(map,640,400,0.3,0.5,eyes)
    private fun make(p: GroundProfile?) = groundLookup(p,map,640,400,101,101,40.0) { true }

    @Test fun opticalAxesAndMaskedBody() {
        val grid = make(profile)!!
        assertEquals(-1,grid.index(50,50))
        assertEquals(100*640+160,grid.index(50,10))
        assertEquals(100*640+480,grid.index(50,90))
        assertEquals(300*640+160,grid.index(10,50))
        assertEquals(300*640+480,grid.index(90,50))
    }

    @Test fun offAxisDistortionAndVisibility() {
        // At (0.75,1) the horizontal angle is atan(0.75/sqrt(2)) = 0.488 rad.
        assertEquals(100*640+209,make(profile)!!.index(80,10))
        val distorted = eyes.map { it.copy(k=listOf(-0.1,0.0,0.0,0.0)) }
        assertEquals(100*640+208,make(profile.copy(eyes=distorted))!!.index(80,10))
        assertEquals(-1,make(profile.copy(eyes=eyes.map { it.copy(maxTheta=0.4) }))!!.index(80,10))
        assertNull(make(profile.copy(eyes=eyes.map { it.copy(k=listOf(-1.0,0.0,0.0,0.0)) })))
    }

    @Test fun rejectMismatchAndCancel() {
        assertNull(make(null))
        assertNull(make(profile.copy(map = CameraMap.DEFAULT)))
        assertNull(make(profile.copy(width=1280)))
        assertNull(make(profile.copy(eyes=eyes.take(3))))
        assertNull(make(profile.copy(eyes=eyes.map { it.copy(fx=Double.NaN) })))
        assertNull(make(profile.copy(eyes=eyes.map { it.copy(height=0.0) })))
        var n = 0
        assertNull(groundLookup(profile,map,640,400,101,101,40.0) { ++n < 3 })
        assertEquals(3,n)
    }
}
