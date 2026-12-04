package com.example.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every user-facing string must exist in the translation table.
 *
 * `Localization.Ui.text` falls back to `else -> key`, so a key that was never
 * added is not a crash: the user simply reads `worker_intro_text` on the
 * registration screen, in every language. The fallback is right for debugging
 * and wrong for a release, and nothing was checking which keys actually exist.
 *
 * This scans the real sources rather than a hand-kept list, so a new screen that
 * invents a key fails here instead of shipping the raw identifier.
 */
class LocalizationKeyCoverageTest {

    /** Unit tests run from the module directory; the repo root is one up. */
    private fun source(relative: String): File =
        listOf(
            File(relative),
            File("../app/$relative"),
            File("app/$relative")
        ).firstOrNull { it.isFile }
            ?: error("cannot locate $relative from ${File(".").absolutePath}")

    private fun sourceDir(relative: String): File =
        listOf(
            File(relative),
            File("../app/$relative"),
            File("app/$relative")
        ).firstOrNull { it.isDirectory }
            ?: error("cannot locate $relative from ${File(".").absolutePath}")

    private fun localizationSource(): String =
        source("src/main/java/com/example/ui/Localization.kt").readText()

    /**
     * `"key" -> value` arms. Anchored to horizontal whitespace only, so `\s+`
     * cannot swallow a newline and pair a key with the next line's arrow.
     */
    private val armPattern = Regex("""(?m)^[ \t]+"([a-z0-9_]+)"[ \t]*->""")

    private fun keysIn(region: String): Set<String> =
        armPattern.findAll(region).map { it.groupValues[1] }.toSet()

    /** Keys defined in the `object Ui` lookup table only. */
    private fun uiKeys(): Set<String> {
        val text = localizationSource()
        val start = text.indexOf("object Ui")
        assertTrue("Localization.Ui must exist", start >= 0)
        // The object ends where the hand-written convenience functions resume.
        val marker = "GENERATED SETTINGS CONVENIENCE FUNCTIONS"
        val end = text.indexOf(marker, start).takeIf { it > start } ?: text.length
        return keysIn(text.substring(start, end))
    }

    /** Keys defined in `authErrorMessage`. */
    private fun authKeys(): Set<String> {
        val text = localizationSource()
        val start = text.indexOf("fun authErrorMessage")
        val end = text.indexOf("object Ui")
        assertTrue("authErrorMessage must exist", start >= 0 && end > start)
        return keysIn(text.substring(start, end))
    }

    /** Every Kotlin file that consumes translations, excluding the table itself. */
    private fun consumers(): List<File> = sourceDir("src/main/java/com/example").walkTopDown()
        .filter { it.isFile && it.extension == "kt" && it.name != "Localization.kt" }
        .toList()

    private fun missingKeys(pattern: Regex, available: Set<String>): List<String> {
        val missing = mutableListOf<String>()
        consumers().forEach { file ->
            val text = file.readText()
            pattern.findAll(text).forEach { match ->
                val key = match.groupValues[1]
                if (key !in available) missing += "${file.name}: $key"
            }
        }
        return missing.sorted()
    }

    /**
     * The registration form asked for `worker_intro_text`,
     * `trade_specialty_label` and `phone_required_error`. None of the three was
     * ever translated, so the screen showed the identifier instead of a sentence.
     */
    @Test
    fun `every UI key used in the app is translated`() {
        val missing = missingKeys(Regex("""Ui\.text\(\s*"([a-z0-9_]+)""""), uiKeys())
        assertTrue(
            "these keys are rendered as raw identifiers because they were never translated: $missing",
            missing.isEmpty()
        )
    }

    @Test
    fun `every auth error key used in the app is translated`() {
        val missing = missingKeys(
            Regex("""authErrorMessage\([^,]+,\s*"([a-z0-9_]+)""""),
            authKeys()
        )
        assertTrue(
            "these auth error keys render as raw identifiers: $missing",
            missing.isEmpty()
        )
    }
}
