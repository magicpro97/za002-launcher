package com.magicpro97.za002launcher.ui

import com.magicpro97.za002launcher.domain.CAR_MODELS
import com.magicpro97.za002launcher.domain.CarColor
import com.magicpro97.za002launcher.domain.DEFAULT_PLATE
import com.magicpro97.za002launcher.domain.PLATE_MAX
import com.magicpro97.za002launcher.domain.carColor
import com.magicpro97.za002launcher.domain.carModel
import com.magicpro97.za002launcher.domain.clampBubble
import com.magicpro97.za002launcher.domain.sanitizePlate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the car pane's pure rules: plate cleaning, bubble clamping, two distinct models. */
class CarLayoutTest {

    @Test
    fun plateIsOneLineAtMostTwelveChars() {
        assertEquals("TMAS", sanitizePlate("TMAS"))
        assertEquals("XE CUA TOI", sanitizePlate("  XE CUA TOI  "))
        // A newline is folded to a space, never kept, and the result is capped at PLATE_MAX.
        assertEquals("AB CDEFGHIJK", sanitizePlate("AB\nCDEFGHIJKLMNOP"))
        assertEquals(PLATE_MAX, sanitizePlate("1234567890123456").length)
    }

    @Test
    fun emptyPlateFallsBackToDefault() {
        assertEquals(DEFAULT_PLATE, sanitizePlate(""))
        assertEquals(DEFAULT_PLATE, sanitizePlate("   "))
        assertEquals(DEFAULT_PLATE, sanitizePlate("\n\r"))
    }


    @Test
    fun bubbleClampsToPanelBounds() {
        val size = 56f
        // top-left corner of each edge stays on the panel
        assertEquals(0f, clampBubble(-40f, -40f, size).first)
        assertEquals(0f, clampBubble(-40f, -40f, size).second)
        assertEquals(1600f - size, clampBubble(9999f, 9999f, size).first)
        assertEquals(720f - size, clampBubble(9999f, 9999f, size).second)
        // an in-bounds point is untouched
        assertEquals(300f to 200f, clampBubble(300f, 200f, size))
    }

    @Test
    fun atLeastTwoDistinctModels() {
        assertTrue("need two models to pick between", CAR_MODELS.size >= 2)
        assertNotEquals(CAR_MODELS[0].id, CAR_MODELS[1].id)
        // same camera, different body: the two models must not share proportions
        assertNotEquals(CAR_MODELS[0].width, CAR_MODELS[1].width)
        // an unknown saved id resolves to a real model
        assertEquals(CAR_MODELS[0].id, carModel("no-such-model").id)
    }

    @Test
    fun vf3ShipsAPhotoAndVf5StillDraws() {
        // The photo model must point at a resource; the vector-only model must not.
        assertNotNull(carModel("vf3").photo)
        assertNull(carModel("vf5").photo)
    }

    @Test
    fun fivePaintsMapToFiveDistinctDrawables() {
        val ids = CarColor.entries.map { carDrawable(it) }
        assertEquals(5, CarColor.entries.size)
        // No colour may share another's render, and none may be the "unset" resource id 0.
        assertEquals(5, ids.toSet().size)
        assertTrue(ids.none { it == 0 })
        assertEquals(CarColor.YELLOW.res, carModel("vf3").photo)
    }

    @Test
    fun savedPaintWinsAndUnknownPaintFallsBackToYellow() {
        CarColor.entries.forEach { assertEquals(it, carColor(it.id)) }
        assertEquals(CarColor.YELLOW, carColor("no-such-colour"))
        assertEquals(CarColor.YELLOW, carColor(""))
    }
}
