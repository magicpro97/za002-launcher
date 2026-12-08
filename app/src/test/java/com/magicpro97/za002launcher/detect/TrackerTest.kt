package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ids by IoU, velocity sign and the ghost fade: the rules the ghost/arrow overlay stands on. */
class TrackerTest {

    private fun box(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        objectClass: ObjectClass = ObjectClass.FOUR_WHEEL,
    ) = Warning(objectClass, 0.8f, left, top, right, bottom, 12f, WarnLevel.YELLOW)

    @Test
    fun overlappingBoxKeepsItsIdAndMeasuredMotion() {
        val tracker = Tracker()
        val first = tracker.update(listOf(box(100f, 40f, 160f, 100f)), nowMs = 0)
        assertEquals(1, first.tracks.single().id)
        assertEquals(0f, first.tracks.single().vxPxPerS)

        // 30 px right in one second: the arrow must point +x and the trail must hold the old box.
        val second = tracker.update(listOf(box(130f, 40f, 190f, 100f)), nowMs = 1000)
        val track = second.tracks.single()
        assertEquals(1, track.id)
        assertEquals(30f, track.vxPxPerS, 0.01f)
        assertEquals(0f, track.vyPxPerS, 0.01f)
        assertEquals(1, track.trail.size)
        assertEquals(100f, track.trail.first().left, 0.01f)

        // Third frame: the trail grows, older box first, capped at TRAIL_LEN.
        var scene = second
        repeat(4) { i ->
            scene = tracker.update(listOf(box(130f + 10f * (i + 1), 40f, 190f + 10f * (i + 1), 100f)), 2000L + i * 333)
        }
        assertEquals(TRAIL_LEN, scene.tracks.single().trail.size)
        assertTrue(scene.tracks.single().trail.first().left < scene.tracks.single().warning.left)
    }

    @Test
    fun aDifferentClassNeverInheritsTheId() {
        val tracker = Tracker()
        tracker.update(listOf(box(100f, 40f, 160f, 100f)), nowMs = 0)
        val scene = tracker.update(
            listOf(box(100f, 40f, 160f, 100f, ObjectClass.PEDESTRIAN)),
            nowMs = 333,
        )
        assertEquals(2, scene.tracks.single().id)
    }

    @Test
    fun aBoxThatLeftBecomesAGhostThatFadesOut() {
        val tracker = Tracker(ghostMs = 1000)
        tracker.update(listOf(box(100f, 40f, 160f, 100f)), nowMs = 0)
        val gone = tracker.update(emptyList(), nowMs = 333)
        assertTrue(gone.tracks.isEmpty())
        val ghost = gone.ghosts.single()
        assertTrue("alpha must already be fading: ${ghost.alpha}", ghost.alpha < 1f)
        // Its death is lastSeen + ghostMs, so the frame after that draws nothing at all.
        assertTrue(tracker.update(emptyList(), nowMs = 1000).ghosts.isEmpty())
    }

    @Test
    fun iouIsZeroForTouchingBoxesAndOneForTheSameBox() {
        val a = box(0f, 0f, 100f, 100f)
        assertEquals(1f, iou(a, a), 0.001f)
        assertEquals(0f, iou(a, box(100f, 0f, 200f, 100f)), 0.001f)
        // Half overlap: 50*100 / (10000 + 10000 - 5000)
        assertEquals(5000f / 15000f, iou(a, box(50f, 0f, 150f, 100f)), 0.001f)
    }
}
