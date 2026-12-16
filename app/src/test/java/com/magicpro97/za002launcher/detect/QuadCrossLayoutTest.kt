package com.magicpro97.za002launcher.detect

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.magicpro97.za002launcher.data.applyLauncherConfig
import com.magicpro97.za002launcher.data.exportLauncherConfig
import com.magicpro97.za002launcher.data.readQuadTileInsets
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuadCrossLayoutTest {
    @Test
    fun `five rectangles tile the viewport with exact shared pixel edges`() {
        for ((width, height) in listOf(536 to 390, 537 to 391, 641 to 403)) {
            val tiles = computeQuadCrossTiles(width, height)
            val (front, left, car, right, rear) = tiles
            assertEquals(0, front.top)
            assertEquals(height, rear.bottom)
            for (band in listOf(front, rear)) {
                assertEquals(0, band.left)
                assertEquals(width, band.right)
            }
            for (tile in listOf(left, car, right)) {
                assertEquals(front.bottom, tile.top)
                assertEquals(rear.top, tile.bottom)
            }
            assertEquals(0, left.left)
            assertEquals(left.right, car.left)
            assertEquals(car.right, right.left)
            assertEquals(width, right.right)
            assertTrue(tiles.all { it.width > 0 && it.height > 0 })
            assertEquals(width * height, tiles.sumOf { it.width * it.height })
        }
    }

    @Test
    fun `insets affect source ROI only and survive config export and import`() {
        val key = "adas_quad_tile_inset_2"
        val other = "adas_quad_tile_inset_3"
        val prefs = mutablePreferencesOf()
        val originalTiles = computeQuadCrossTiles(537, 391)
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
        assertEquals(originalTiles, computeQuadCrossTiles(537, 391))
        applyLauncherConfig(restored, JSONObject().put(key, "26:0:0:0").put(other, JSONObject.NULL))
        assertEquals(mapOf(CameraQuadrant.BOTTOM_LEFT to inset), restored.readQuadTileInsets())
    }
}
