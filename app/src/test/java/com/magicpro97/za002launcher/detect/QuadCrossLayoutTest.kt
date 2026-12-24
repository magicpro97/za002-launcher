package com.magicpro97.za002launcher.detect

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.magicpro97.za002launcher.data.applyLauncherConfig
import com.magicpro97.za002launcher.data.exportLauncherConfig
import com.magicpro97.za002launcher.data.camera.readQuadTileInsets
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.NormalizedRoi
import com.magicpro97.za002launcher.domain.camera.QuadTileInset
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuadCrossLayoutTest {
    @Test
    fun `two-piece layout covers full viewport with valid draw bounds on odd sizes`() {
        for ((width, height) in listOf(536 to 390, 537 to 391, 641 to 403)) {
            val layout = quadTwoPieceLayout(width.toFloat(), height.toFloat())
            assertEquals(0f, layout.front.bounds.top, 1e-3f)
            assertEquals(height.toFloat(), layout.rear.bounds.bottom, 1e-3f)
            assertEquals(0f, layout.left.bounds.left, 1e-3f)
            assertEquals(width.toFloat(), layout.right.bounds.right, 1e-3f)
            assertTrue(layout.regionsInPaintOrder.all { it.bounds.width > 0f && it.bounds.height > 0f })
            assertTrue(layout.centerCar.width > 0f && layout.centerCar.height > 0f)
        }
    }

    @Test
    fun `insets affect source ROI only and survive config export and import`() {
        val key = "adas_quad_tile_inset_2"
        val other = "adas_quad_tile_inset_3"
        val prefs = mutablePreferencesOf()
        val originalLayout = quadTwoPieceLayout(537f, 391f)
        val source = NormalizedRoi.FULL
        assertEquals(source, QuadTileInset.NONE.crop(source))
        applyLauncherConfig(prefs, JSONObject().put(key, "10:5:20:25").put(other, "0:0:0:5"))
        val restored = mutablePreferencesOf()
        applyLauncherConfig(restored, JSONObject(exportLauncherConfig(prefs).toString()))
        val insets = restored.readQuadTileInsets()
        assertEquals(prefs.readQuadTileInsets(), insets)
        val inset = insets.getValue(CameraQuadrant.BOTTOM_LEFT)
        assertEquals(NormalizedRoi(0.1f, 0.05f, 0.8f, 0.75f), inset.crop(source))
        assertNotEquals(source, inset.crop(source))
        assertEquals(originalLayout, quadTwoPieceLayout(537f, 391f))
        applyLauncherConfig(restored, JSONObject().put(key, "26:0:0:0").put(other, JSONObject.NULL))
        assertEquals(mapOf(CameraQuadrant.BOTTOM_LEFT to inset), restored.readQuadTileInsets())
    }
}
