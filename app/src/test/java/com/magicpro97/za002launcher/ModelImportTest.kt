package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.CAR_MODELS
import com.magicpro97.za002launcher.domain.carmodel.ImportedModel
import com.magicpro97.za002launcher.domain.carmodel.MODEL_MAX_BYTES
import com.magicpro97.za002launcher.domain.carmodel.MODEL_TARGET_PX
import com.magicpro97.za002launcher.domain.carmodel.decodeImportedModels
import com.magicpro97.za002launcher.domain.carmodel.encodeImportedModels
import com.magicpro97.za002launcher.domain.carmodel.importedFile
import com.magicpro97.za002launcher.domain.carmodel.inSampleSizeFor
import com.magicpro97.za002launcher.domain.carmodel.modelSizeOk
import com.magicpro97.za002launcher.domain.carmodel.resolveModelId
import com.magicpro97.za002launcher.domain.speed.SpeedHold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Guards the imported-model rules and the single speed resolver. Pure JVM, no Android runtime. */
class ModelImportTest {

    @Test
    fun importedModelsRoundTripThroughStorage() {
        val models = listOf(
            ImportedModel("a1", "VF5 của tôi"),
            ImportedModel("b2", "xe\tcó\ttab và xuống dòng\n"),
            ImportedModel("c3", "plain.png"),
        )
        assertEquals(models, decodeImportedModels(encodeImportedModels(models)))
        // Empty list encodes to nothing and decodes back to nothing.
        assertEquals(emptyList<ImportedModel>(), decodeImportedModels(encodeImportedModels(emptyList())))
    }

    @Test
    fun corruptImportLinesAreDroppedNotThrown() {
        assertTrue(decodeImportedModels(null).isEmpty())
        assertTrue(decodeImportedModels("").isEmpty())
        // No tab, blank id, and a bad base64 body are each skipped; the good line survives.
        val raw = "no-tab-line\n\tbm9uYW1l\nx1\t!!!not-base64\nok\t${enc("tên")}"
        assertEquals(listOf(ImportedModel("ok", "tên")), decodeImportedModels(raw))
    }

    @Test
    fun modelFilesOverEightMegabytesAreRefused() {
        assertFalse(modelSizeOk(0))
        assertTrue(modelSizeOk(1))
        assertTrue(modelSizeOk(MODEL_MAX_BYTES))
        assertFalse(modelSizeOk(MODEL_MAX_BYTES + 1))
    }

    @Test
    fun hugeImagesAreSubsampledTowardTheSlot() {
        assertEquals(1, inSampleSizeFor(240, 190))
        assertEquals(1, inSampleSizeFor(0, 0))
        // A 6000 px photo lands in [target, 2*target) on its long side after subsampling.
        val s = inSampleSizeFor(6000, 4000)
        assertTrue(s >= 2)
        val longSide = 6000 / s
        assertTrue(longSide in MODEL_TARGET_PX until MODEL_TARGET_PX * 2 + 1)
        // Non-power-of-two sources still produce a power-of-two sample size.
        val t = inSampleSizeFor(4000, 4000)
        assertEquals(0, t and (t - 1))
    }

    @Test
    fun selectionResolvesToImportedElseBuiltIn() {
        val imported = listOf(ImportedModel("imp", "mine"))
        assertEquals("imp", resolveModelId("imp", imported))
        // A known built-in and an unknown id both fall to a real built-in.
        assertEquals("vf3", resolveModelId("vf3", imported))
        assertEquals(CAR_MODELS.first().id, resolveModelId("missing", imported))
        assertEquals(CAR_MODELS.first().id, resolveModelId(null, imported))
    }

    @Test
    fun importedFileLivesUnderDir() {
        val dir = File("/tmp/models")
        val f = importedFile(dir, ImportedModel("abc", "x"))
        assertEquals(File(dir, "abc.img").path, f.path)
    }

    @Test
    fun speedPrefersCanThenGpsThenHoldsTenSeconds() {
        val hold = SpeedHold(holdMs = SPIKE)
        // CAN wins over GPS while both are present.
        assertEquals(42, hold.sample(can = 42, gps = 7, nowMs = 0))
        // CAN gone: GPS is the fallback.
        assertEquals(7, hold.sample(can = null, gps = 7, nowMs = 1_000))
        // Both quiet: the last number is held up to the window...
        assertEquals(7, hold.sample(can = null, gps = null, nowMs = 5_000))
        // ...and the very edge of the window still shows it (inclusive)...
        assertEquals(7, hold.display(1_000 + SPIKE))
        // ...then it turns into a dash, and it is never a fabricated 0.
        assertNull(hold.display(1_000 + SPIKE + 1))
    }

    @Test
    fun aRealZeroIsShownButSilenceIsNot() {
        val hold = SpeedHold(holdMs = SPIKE)
        // CAN reports a genuine standstill: zero is data, so it shows.
        assertEquals(0, hold.sample(can = 0, gps = null, nowMs = 0))
        // Then silence past the window: dash, not a stale 0.
        assertNull(hold.sample(can = null, gps = null, nowMs = SPIKE + 1))
    }

    private companion object {
        const val SPIKE = 10_000L
        fun enc(s: String): String =
            java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(s.toByteArray(Charsets.UTF_8))
    }
}
