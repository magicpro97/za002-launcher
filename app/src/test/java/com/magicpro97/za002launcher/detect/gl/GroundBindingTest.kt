package com.magicpro97.za002launcher.detect.gl

import com.magicpro97.za002launcher.detect.*
import com.magicpro97.za002launcher.domain.camera.*
import org.junit.Assert.*
import org.junit.Test

class GroundBindingTest {
    @Test fun rejectInvalidOrCroppedTransform() {
        val st = FloatArray(16).apply { this[0]=1f; this[5]=-1f; this[10]=1f; this[13]=1f; this[15]=1f }
        assertTrue(fullGroundFrame(st))
        assertFalse(fullGroundFrame(FloatArray(16)))
        assertFalse(fullGroundFrame(st.copyOf().apply { this[0]=.9f }))
        assertFalse(fullGroundFrame(st.copyOf().apply { this[4]=Float.NaN }))
        assertFalse(fullGroundFrame(st.copyOf().apply { this[13]=0f }))
    }

    private val map = CameraMap.DEFAULT
    private val key = GroundKey("test", "cam", "crop", map, 1280, 720)
    private val profile = GroundProfile(map,1280,720,.8,1.6,
        listOf(0.0,180.0,-90.0,90.0).map {
            GroundEye(0.0,0.0,1.0,Math.toRadians(it),.6,0.0,180.0,180.0,319.5,179.5,1.55,List(4){0.0})
        })

    @Test fun requireLiveMatchingEvidence() {
        val session = GroundSession(key)
        for (wrong in listOf(key.copy(vehicle=""),key.copy(vehicle="other"),key.copy(camera="other"),
            key.copy(crop="other"),key.copy(width=640),key.copy(map=map.withFlipXToggled(CameraViewAngle.LEFT)))) {
            assertNull(GroundBinding.prepare(session,wrong,profile,45.0) { true })
        }
        assertNull(GroundBinding.prepare(session,key,profile,45.0) { false })
        assertNull(GroundBinding.prepare(session,key,profile,45.0) { error("revoked") })
        val blind = profile.copy(eyes=profile.eyes.map { it.copy(maxTheta=.001) })
        assertNull(GroundBinding.prepare(session,key,blind,45.0) { true })
        assertNull(GroundBinding.prepare(session,key,profile.copy(eyes=profile.eyes.take(3)),45.0) { true })
        var valid = true
        val binding = GroundBinding.prepare(session,key,profile,45.0) { valid }!!
        assertTrue(binding.matches(session,1280,720))
        assertFalse(binding.matches(GroundSession(key),1280,720))
        assertFalse(binding.matches(session,640,720))
        valid = false
        assertFalse(binding.matches(session,1280,720))
    }
}
