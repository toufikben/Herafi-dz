package com.example.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Walking the bar in French showed two defects the Arabic screens hid.

 * 1. "Tous les artisans" and "Inscrire un artisan" are longer than the quarter
 *    of a 360dp screen each item gets, so they rendered as "Tous les ar…" and
 *    "Inscrire un …". Arabic labels are narrower and fit, which is why the
 *    Arabic pass looked fine.
 * 2. The two long strings are also used outside the bar - `addWorkerButton` is
 *    the submit button on the registration screen, where the long wording is
 *    correct - so they cannot be shortened in place. The bar needs its own
 *    labels.
 */
class BarLabelFitTest {

    private fun source(path: String): String {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/$path"),
            java.io.File("../app/src/main/java/com/example/$path"),
            java.io.File("app/src/main/java/com/example/$path")
        )
        return candidates.first { it.exists() }.readText().replace("\r\n", "\n")
    }

    private fun functionBody(file: String, name: String): String {
        val start = file.indexOf("fun $name(")
        assertTrue("$name must exist in Localization.kt", start > 0)
        val end = file.indexOf("\n    fun ", start + 1)
        return if (end < 0) file.substring(start) else file.substring(start, end)
    }

    private fun latinLiterals(body: String): List<Pair<String, String>> {
        val pattern = Regex("AppLanguage\\.(FR|EN) -> \"([^\"]*)\"")
        return pattern.findAll(body).map { it.groupValues[1] to it.groupValues[2] }.toList()
    }

    @Test
    fun `the bar has its own labels instead of reusing the long ones`() {
        val home = source("ui/screens/HomeScreen.kt")
        val bar = home.substring(home.indexOf("bottomBar = {"), home.indexOf("floatingActionButton = {"))
        assertTrue(
            "the directory tab must use a bar-sized label, not the long allWorkersTab",
            bar.contains("Localization.tabDirectory(language)")
        )
        assertTrue(
            "the register tab must use a bar-sized label, not the submit button's wording",
            bar.contains("Localization.tabRegister(language)")
        )
        assertTrue(
            "the long wording must stay where there is room for it: it is the " +
                "submit button on the registration screen, not only a tab",
            source("ui/screens/AddWorkerScreen.kt").contains("Localization.addWorkerButton(language)")
        )
    }

    @Test
    fun `the two bar labels fit a quarter of a 360dp screen in latin scripts`() {
        val loc = source("ui/Localization.kt")
        // Four items across 360dp leaves about 90dp each. At the bar's label
        // size that is roughly twelve Latin characters before the ellipsis, and
        // the device showed "Tous les ar…" sitting exactly at that edge.
        val limit = 12
        for (name in listOf("tabDirectory", "tabRegister")) {
            for ((lang, text) in latinLiterals(functionBody(loc, name))) {
                assertTrue(
                    "$name for $lang is ${text.length} characters (\"$text\"); " +
                        "anything past $limit renders with an ellipsis on a 360dp screen",
                    text.length <= limit
                )
            }
        }
    }

    @Test
    fun `every locale still offers the two bar labels`() {
        val loc = source("ui/Localization.kt")
        for (name in listOf("tabDirectory", "tabRegister")) {
            val body = functionBody(loc, name)
            assertEquals("$name must cover all three languages", 3, Regex("AppLanguage\\.(AR|FR|EN) ->").findAll(body).count())
        }
    }
}
