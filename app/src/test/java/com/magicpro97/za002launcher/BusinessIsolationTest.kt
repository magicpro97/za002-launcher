package com.magicpro97.za002launcher

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Each business area owns `domain/<area>` and `data/<area>`. The numbers are the debt left in
 * docs/review/isolation-plan.md: a round that pays some of it lowers them, and nothing may raise them.
 */
class BusinessIsolationTest {
    private val root = File(System.getProperty("user.dir"), "src/main/java/com/magicpro97/za002launcher")
    private val files = root.walkTopDown().filter { it.extension == "kt" }
        .associate { it.relativeTo(root).invariantSeparatorsPath to it.readText() }

    /** Area -> the areas it may read. */
    private val mayRead = mapOf(
        // A failed forecast is explained by probing the same network.
        "weather" to setOf("network"),
        // Which detections are the car itself depends on the body line drawn for that camera.
        "adas" to setOf("camera"),
        // The scan counts what the climate channels deliver, so it parses the same broadcast.
        "diagnostics" to setOf("climate"),
        // One USB frame carries every signal; the router writes them and reads none back but gear.
        "usb" to setOf("adas", "driving", "gear", "signals", "speed"),
    )

    private fun imports(text: String) =
        Regex("""^import com\.magicpro97\.za002launcher\.(\S+)""", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1] }

    private fun area(path: String): String? = Regex("""^(?:domain|data)[./]([a-z]\w*)[./]""").find(path)?.groupValues?.get(1)

    @Test fun areasOnlyReadTheAreasTheyDeclare() {
        val crossings = files.flatMap { (path, text) ->
            val own = area(path) ?: return@flatMap emptyList()
            imports(text).mapNotNull(::area).filter { it != own && it !in mayRead[own].orEmpty() }.map { "$path -> $it" }.toList()
        }
        assertEquals(emptyList<String>(), crossings)
    }

    private fun importsFrom(layer: String, target: Regex) =
        files.filterKeys { it.startsWith("$layer/") }.values.sumOf { text -> imports(text).count(target::containsMatchIn) }

    @Test fun debtOnlyShrinks() {
        assertEquals("files using LiveCanBus", 0, files.values.count { Regex("""\b[lL]iveCanBus\b""").containsMatchIn(it) })
        assertEquals("data imports detect", 0, importsFrom("data", Regex("""^detect\.""")))
        assertEquals("data imports the root package", 4, importsFrom("data", Regex("""^[A-Za-z]\w*$""")))
        for ((path, limit) in mapOf("CarSignals.kt" to 425, "Vf3UsbCan.kt" to 760, "MainActivity.kt" to 2080, "CarProbe.kt" to 1397)) {
            val lines = files.getValue(path).trimEnd().lines().size
            assertTrue("$path grew to $lines lines, limit $limit", lines <= limit)
        }
    }
}
