package com.magicpro97.za002launcher.detect.gl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GlbMeshLoaderTest {

    private fun assetFile(relPath: String): File {
        val candidates = listOf(
            File("src/main/assets/$relPath"),
            File("app/src/main/assets/$relPath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate asset $relPath from ${File(".").absolutePath}")
    }

    @Test
    fun parsesVf3BodyGlbWithRealDimensions() {
        val scene = assetFile("3d/vf3_body.glb").inputStream().use { GlbMeshLoader.parse(it) }
        assertTrue("Expected multiple VF3 material primitives", scene.primitives.size >= 5)
        assertTrue("Expected vertices > 100", scene.totalVertices > 100)
        assertTrue("Expected triangles > 100", scene.totalTriangles > 100)

        // Check approximate VF3 dimensions (1.679m width, 1.622m height, 3.190m length in glTF Y-up)
        val sizeX = scene.maxBounds[0] - scene.minBounds[0]
        val sizeY = scene.maxBounds[1] - scene.minBounds[1]
        val sizeZ = scene.maxBounds[2] - scene.minBounds[2]
        assertTrue("VF3 width ~1.6-1.8m (incl. mirrors), got $sizeX", sizeX in 1.5f..1.9f)
        assertTrue("VF3 height ~1.55-1.70m, got $sizeY", sizeY in 1.50f..1.75f)
        assertTrue("VF3 length ~3.1-3.3m, got $sizeZ", sizeZ in 3.0f..3.3f)
    }

    @Test
    fun parsesSurroundBowlAndUltraCloseRingGlb() {
        val bowl = assetFile("3d/surround_bowl.glb").inputStream().use { GlbMeshLoader.parse(it) }
        assertEquals(1, bowl.primitives.size)
        assertTrue("Bowl should have >500 triangles", bowl.totalTriangles > 500)
        val bowlSpanX = bowl.maxBounds[0] - bowl.minBounds[0]
        assertTrue("Bowl diameter ~10.6m, got $bowlSpanX", bowlSpanX in 10.0f..11.0f)

        val ring = assetFile("3d/ultra_close_ring.glb").inputStream().use { GlbMeshLoader.parse(it) }
        assertEquals(1, ring.primitives.size)
        assertTrue("Ring should have >100 triangles", ring.totalTriangles > 100)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidGlbMagic() {
        GlbMeshLoader.parse(ByteArray(24) { 0x42 })
    }
}
