package com.magicpro97.za002launcher

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainImportsTest {
    @Test
    fun domainHasNoAndroidImports() {
        val domain = File(System.getProperty("user.dir"), "src/main/java/com/magicpro97/za002launcher/domain")
        val sources = domain.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("No Kotlin sources found in $domain", sources.isNotEmpty())
        val androidImport = Regex("""^\s*import\s+android""")
        val violations = sources.filter { file ->
            file.useLines { lines -> lines.any(androidImport::containsMatchIn) }
        }
        assertTrue("Android imports in $violations", violations.isEmpty())
    }

    @Test
    fun domainImportsNoOtherProjectLayer() {
        val domain = File(System.getProperty("user.dir"), "src/main/java/com/magicpro97/za002launcher/domain")
        val sources = domain.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("No Kotlin sources found in $domain", sources.isNotEmpty())
        // Any project import outside domain: data.*, ui.*, a root-package class (no dot), or another package.
        val projectImport = Regex("""^\s*import\s+com\.magicpro97\.za002launcher\.(?!domain\.)(\S+)""")
        val imports = sources.flatMap { file ->
            val path = file.relativeTo(domain).invariantSeparatorsPath
            file.useLines { lines -> lines.mapNotNull { projectImport.find(it)?.groupValues?.get(1) }.map { path to it }.toList() }
        }
        // ponytail: known debt since round 8, domain/adas reads detect.* types; shrink this set, never grow it.
        val (adasDetect, violations) = imports.partition { (path, target) ->
            path.startsWith("adas/") && target.startsWith("detect.")
        }
        assertTrue("domain imports another layer: $violations", violations.isEmpty())
        assertEquals(
            sortedSetOf("adas/AdasHudLogic.kt", "adas/Tracker.kt", "adas/Warning.kt"),
            adasDetect.map { it.first }.toSortedSet(),
        )
    }

    @Test
    fun dataHasNoComposeImports() {
        val data = File(System.getProperty("user.dir"), "src/main/java/com/magicpro97/za002launcher/data")
        val sources = data.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("No Kotlin sources found in $data", sources.isNotEmpty())
        val composeImport = Regex("""^\s*import\s+androidx\.compose\.""")
        val offenders = sources.filter { file ->
            file.useLines { lines -> lines.any(composeImport::containsMatchIn) }
        }.map { it.relativeTo(data).invariantSeparatorsPath }
        assertTrue("Compose imports in data: $offenders", offenders.isEmpty())
    }

    @Test
    fun dataHasNoUiImports() {
        val data = File(System.getProperty("user.dir"), "src/main/java/com/magicpro97/za002launcher/data")
        val sources = data.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("No Kotlin sources found in $data", sources.isNotEmpty())
        val uiImport = Regex("""^\s*import\s+com\.magicpro97\.za002launcher\.ui\.""")
        val offenders = sources.filter { file ->
            file.useLines { lines -> lines.any(uiImport::containsMatchIn) }
        }.map { it.relativeTo(data).invariantSeparatorsPath }
        assertTrue("ui imports in data: $offenders", offenders.isEmpty())
    }
}
