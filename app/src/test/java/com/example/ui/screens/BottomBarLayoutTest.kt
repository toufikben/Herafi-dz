package com.example.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * On a 360dp phone the bottom bar's four items did not line up: the fourth
 * label ("تسجيل حرفي جديد") wrapped to two lines, which made its icon sit
 * higher than the other three, and the selected colours were inconsistent
 * (navy for Explore, gold for Saved, gold for the ad tab, navy for the add
 * tab) so the bar read as four unrelated controls rather than one control
 * with four states.
 */
class BottomBarLayoutTest {

    private fun source(): String {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/ui/screens/HomeScreen.kt"),
            java.io.File("../app/src/main/java/com/example/ui/screens/HomeScreen.kt"),
            java.io.File("app/src/main/java/com/example/ui/screens/HomeScreen.kt")
        )
        return candidates.first { it.exists() }.readText().replace("\r\n", "\n")
    }

    private fun barBody(file: String): String {
        val start = file.indexOf("bottomBar = {")
        assertTrue("the bottom bar must exist", start > 0)
        val end = file.indexOf("floatingActionButton = {", start)
        assertTrue("the bar ends before the fab", end > start)
        return file.substring(start, end)
    }

    @Test
    fun `every label is held to one line so the icons share a baseline`() {
        val bar = barBody(source())
        val labels = Regex("label = \\{\\s*Text\\(\\s*text = Localization\\.[A-Za-z]+\\(language\\)")
            .findAll(bar).count()
        val singleLine = Regex(
            "label = \\{\\s*Text\\(\\s*text = Localization\\.[A-Za-z]+\\(language\\),\\s*maxLines = 1"
        ).findAll(bar).count()
        assertEquals("the bar must carry four labels", 4, labels)
        assertEquals(
            "one label wrapped to two lines and lifted its icon out of line; " +
                "each of the four must be clamped",
            4, singleLine
        )
    }

    @Test
    fun `the four items share one accent instead of three`() {
        val bar = barBody(source())
        val navy = Regex("selectedIconColor = NavyPrimary").findAll(bar).count()
        val gold = Regex("selectedIconColor = GoldAccent").findAll(bar).count()
        assertTrue(
            "two different selected colours for one bar reads as unrelated " +
                "controls (navy=$navy, gold=$gold)",
            navy == 4 || gold == 4
        )
    }
}
