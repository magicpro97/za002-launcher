package com.magicpro97.za002launcher.detect.gl

import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.RearCameraTrim
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraGlTextureViewTest {
    private val base = GlRenderSpec(
        layoutMode = GlLayoutMode.FULL360_SPLIT,
        feedMode = CameraFeedMode.QUAD_2X2,
        cameraMap = CameraMap.DEFAULT,
        primaryAngle = CameraViewAngle.FRONT,
    )

    @Test
    fun refreshesTextureLayerOnlyOnRouteOrLayoutTransitions() {
        assertFalse(shouldRefreshTextureLayer(null, base))
        assertFalse(shouldRefreshTextureLayer(base, base))
        assertFalse(
            shouldRefreshTextureLayer(
                base,
                base.copy(rearTrim = RearCameraTrim.of(0.05f, 0.05f, 3f)),
            ),
        )
        assertFalse(
            shouldRefreshTextureLayer(
                base,
                base.copy(calibrations = mapOf(CameraViewAngle.FRONT to QuadTileCalibration(1.1f, 2f, 0.01f, 0f))),
            ),
        )

        assertTrue(shouldRefreshTextureLayer(base, base.copy(reverseZoom = true)))
        assertTrue(shouldRefreshTextureLayer(base, base.copy(primaryAngle = CameraViewAngle.REAR)))
        assertTrue(shouldRefreshTextureLayer(base, base.copy(layoutMode = GlLayoutMode.QUAD_TWO_PIECE_VIEW)))
        assertTrue(
            shouldRefreshTextureLayer(
                base.copy(primaryAngle = CameraViewAngle.LEFT),
                base.copy(primaryAngle = CameraViewAngle.REAR, reverseZoom = true),
            ),
        )
    }
}
