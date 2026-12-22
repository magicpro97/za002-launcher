package com.magicpro97.za002launcher

import java.io.File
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
}
