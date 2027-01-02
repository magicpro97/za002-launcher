package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import com.magicpro97.za002launcher.paneSlotEdges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Full360LayoutTest {
    private val front = Full360Ui(CameraViewAngle.FRONT)

    @Test fun splitMatchesTheApprovedDrawing() {
        for (angle in listOf(CameraViewAngle.FRONT, CameraViewAngle.REAR, CameraViewAngle.LEFT, CameraViewAngle.RIGHT)) {
            val panes = full360Panes(Full360View.SPLIT, angle, 1600f, 720f)
            assertEquals(RegionRect(0f, 0f, 532f, 720f), panes.surround)
            assertEquals(listOf(CameraPane(angle, RegionRect(533f, 0f, 1600f, 720f))), panes.cameras)
        }
        assertEquals("a larger panel keeps the proportions", 798f,
            full360Panes(Full360View.SPLIT, CameraViewAngle.FRONT, 2400f, 1080f).surround!!.right, 0.01f)
    }

    @Test fun everyViewReachesAllFourEdgesWithNothingButASeamBetweenPictures() {
        for (view in Full360View.entries) for (angle in CameraViewAngle.entries) {
            val panes = full360Panes(view, angle, 1600f, 720f)
            val rects = (listOfNotNull(panes.surround) + panes.cameras.map { it.rect }).sortedBy { it.left }
            assertEquals(0f, rects.first().left, 0f)
            assertEquals(1600f, rects.last().right, 0f)
            assertTrue(rects.all { it.top == 0f && it.bottom == 720f })
            rects.zipWithNext { a, b -> assertEquals("$view $angle", 1f, b.left - a.right, 0f) }
        }
        val wheels = full360Panes(Full360View.WHEELS, CameraViewAngle.FRONT, 1600f, 720f)
        assertEquals(listOf(CameraViewAngle.LEFT, CameraViewAngle.RIGHT), wheels.cameras.map { it.angle })
        assertNull(full360Panes(Full360View.SIDES, CameraViewAngle.FRONT, 1600f, 720f).surround)
        assertTrue(full360Panes(Full360View.SINGLE, CameraViewAngle.ALL_4, 1600f, 720f).cameras.isEmpty())
    }

    @Test fun everyButtonIsAtLeast64DpAndNoneOverlap() {
        for (d in listOf(1f, 1.5f)) {
            val w = 1600f * d
            val h = 720f * d
            val rects = DockItem.entries.map { dockRect(it, w, h, d) } + MoreItem.entries.map { moreRect(it, w, h, d) } +
                closeTouchRect(w, d)
            for (r in rects) {
                assertTrue("$r", r.width >= 64f * d && r.height >= 64f * d)
                assertTrue("$r", r.left >= 0f && r.top >= 0f && r.right <= w + 0.01f && r.bottom <= h)
            }
            for ((i, a) in rects.withIndex()) for (b in rects.drop(i + 1)) {
                assertFalse("$a $b", a.left < b.right - 0.01f && b.left < a.right - 0.01f && a.top < b.bottom && b.top < a.bottom)
            }
        }
        val drawn = closeRect(1600f, 1f)
        assertEquals("as drawn", RegionRect(1516f, 16f, 1584f, 76f), drawn)
        assertEquals(640f, dockRect(DockItem.FRONT, 1600f, 720f, 1f).top, 0f)
    }

    @Test fun turnSignalMatchesOptionAAndLeavesTheRightColumnFree() {
        val column = paneSlotEdges(PaneSlot.RIGHT, 1f)[0].toFloat()
        assertEquals(TURN_SCREEN_W, column, 0f)
        val panes = turnPanes(column, 720f)
        assertEquals(RegionRect(0f, 0f, 532f, 720f), panes.surround)
        assertEquals(RegionRect(534f, 0f, 939f, 720f), panes.camera)
        // The portrait side camera fits its place exactly, so nothing of the owner's rotation is cropped.
        assertEquals(360f / 640f, panes.camera.width / panes.camera.height, 0.001f)
        val close = closeTouchRect(column, 1f)
        val expand = expandRect(column, 1f)
        assertTrue(close.bottom <= expand.top)
        for (button in listOf(closeRect(column, 1f), expand)) assertTrue(button.left >= panes.camera.right + 4f)
        for (touch in listOf(close, expand)) assertTrue(touch.width >= 64f && touch.height >= 64f)
    }

    @Test fun thereIsNoButtonForAViewThatDoesNotExist() {
        assertFalse(DockItem.entries.any { "3D" in it.label })
        assertEquals(listOf("4 camera", "Căn chỉnh", "App 360 gốc", "Về Home"), MoreItem.entries.map { it.label })
    }

    @Test fun reverseWaitsForAuthorizedAngleAndClearsEveryParkedLayout() {
        val rear = Full360Ui(CameraViewAngle.REAR, Full360View.SPLIT, dock = false, menu = false)
        for (angle in CameraViewAngle.entries) for (view in Full360View.entries) {
            val interrupted = Full360Ui(angle, view, menu = true).reversing()
            assertEquals(rear.copy(angle = angle), interrupted)
            assertEquals(rear, interrupted.reversing(internalRear = true))
            assertEquals(rear, interrupted.reversing(internalRear = true).reversing())
        }
    }

    @Test fun reverseShowsTheSplitViewWithoutAnyButton() {
        for (view in Full360View.entries) {
            val ui = front.copy(view = view, menu = true).show(CameraViewAngle.REAR).reversing()
            assertEquals(Full360Ui(CameraViewAngle.REAR, Full360View.SPLIT, dock = false, menu = false), ui)
        }
    }

    @Test fun buttonsHideWhenIdleAndATapOnThePictureTurnsThemOnAndOff() {
        assertEquals(10_000L, DOCK_IDLE_MS)
        val idle = front.copy(menu = true).idle()
        assertEquals(front.copy(dock = false), idle)
        assertEquals(front, idle.tapPicture())
        assertEquals(idle, front.copy(menu = true).tapPicture())
    }

    @Test fun aNewAngleKeepsOneCameraAndLeavesTheSideViews() {
        assertEquals(Full360View.SINGLE, front.toggle(Full360View.SINGLE).show(CameraViewAngle.LEFT).view)
        assertEquals(Full360View.SPLIT, front.toggle(Full360View.WHEELS).show(CameraViewAngle.FRONT).view)
        assertEquals(Full360View.SPLIT, front.toggle(Full360View.SINGLE).show(CameraViewAngle.ALL_4).view)
        assertEquals(front, front.toggle(Full360View.SIDES).toggle(Full360View.SIDES))
        assertEquals(CameraViewAngle.FRONT, front.show(CameraViewAngle.ALL_4).toggle(Full360View.SINGLE).angle)
    }

    @Test fun aSecondTapOpensOneCameraAndTheNextTwoGoBack() {
        // The first tap may already have changed the angle or the buttons: the state before it counts.
        assertEquals(400L, DOUBLE_TAP_MS)
        val one = front.zoom(CameraViewAngle.LEFT)
        assertEquals(front.copy(angle = CameraViewAngle.LEFT, view = Full360View.SINGLE), one)
        assertEquals(front.copy(angle = CameraViewAngle.LEFT), one.zoom(CameraViewAngle.LEFT))
        assertEquals(Full360View.SINGLE, front.toggle(Full360View.WHEELS).zoom(CameraViewAngle.RIGHT).view)
        assertEquals(Full360View.SINGLE, front.show(CameraViewAngle.ALL_4).zoom(CameraViewAngle.REAR).view)
    }

    @Test fun tappingTheCarPicksTheCameraOfThatPart() {
        val w = SURROUND_W
        val h = 720f
        val car = computeCenterCarRect(w, h)
        fun at(x: Float, y: Float) = surroundAngleAt(x, y, w, h)
        assertEquals(CameraViewAngle.FRONT, at(car.centerX, car.top + 5f))
        assertEquals(CameraViewAngle.REAR, at(car.centerX, car.bottom - 5f))
        assertEquals(CameraViewAngle.LEFT, at(car.left + 5f, car.centerY))
        assertEquals(CameraViewAngle.RIGHT, at(car.right - 5f, car.centerY))
        assertEquals(CameraViewAngle.FRONT, at(w / 2f, 20f))
        assertEquals(CameraViewAngle.REAR, at(w / 2f, h - 20f))
        assertEquals(CameraViewAngle.LEFT, at(20f, h / 2f))
        assertEquals(CameraViewAngle.RIGHT, at(w - 20f, h / 2f))
        assertNull(at(w + 1f, h / 2f))
    }

    @Test fun theBarLightsWhatIsOnScreen() {
        fun on(ui: Full360Ui) = DockItem.entries.filter(ui::isOn)
        assertEquals(listOf(DockItem.FRONT), on(front))
        assertEquals(listOf(DockItem.FRONT, DockItem.SINGLE), on(front.toggle(Full360View.SINGLE)))
        assertEquals(listOf(DockItem.SIDES), on(front.toggle(Full360View.SIDES)))
        assertEquals(listOf(DockItem.MORE), on(front.show(CameraViewAngle.ALL_4).copy(menu = true)))
    }
}
