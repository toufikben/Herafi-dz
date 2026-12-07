package com.example.ui.components

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * In French the craftsman card rendered the score and the experience on top of
 * each other: "9.0 / 10 - Très bon0 ans d'expérience".
 *
 * The rating banner is a `Row` with `Arrangement.SpaceBetween` and two
 * unweighted children. The score cluster grew to its full intrinsic width,
 * which left the experience text zero room, and an unweighted `Text` with no
 * line clamp does not shrink - it overlaps. Arabic's shorter words fit, so the
 * Arabic pass showed nothing wrong.
 */
class CraftsmanCardLayoutTest {

    private fun source(): String {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/ui/components/CraftsmanCard.kt"),
            java.io.File("../app/src/main/java/com/example/ui/components/CraftsmanCard.kt"),
            java.io.File("app/src/main/java/com/example/ui/components/CraftsmanCard.kt")
        )
        return candidates.first { it.exists() }.readText().replace("\r\n", "\n")
    }

    private fun ratingBanner(file: String): String {
        val start = file.indexOf("// 10-Point Score Rating Bar Banner")
        assertTrue("the rating banner must exist", start > 0)
        val end = file.indexOf("// Description summary", start)
        assertTrue("the banner ends before the description", end > start)
        return file.substring(start, end)
    }

    @Test
    fun `the score cluster yields room instead of overlapping the experience`() {
        val banner = ratingBanner(source())
        assertTrue(
            "the score cluster must be able to shrink below its intrinsic width, " +
                "or a long rating word in one language overlaps the experience line",
            banner.contains("Modifier.weight(1f, fill = false)")
        )
    }

    @Test
    fun `both sides are clamped to one line and separated by a gap`() {
        val banner = ratingBanner(source())
        val experienceAt = banner.indexOf("Localization.yearsExpFormat(")
        assertTrue("the experience line must exist", experienceAt > 0)
        val experience = banner.substring(experienceAt, (experienceAt + 320).coerceAtMost(banner.length))
        assertTrue(
            "the experience text must carry a start padding so it cannot touch the score",
            experience.contains("padding(start = 8.dp)")
        )
        assertTrue(
            "a second line here would push the card layout around; keep it to one",
            experience.contains("maxLines = 1")
        )
        val scoreAt = banner.indexOf("Localization.scoreOutOfTenFormat(")
        assertTrue("the score line must exist", scoreAt > 0)
        assertTrue(
            "the score line also needs a clamp: its wording is longer in some languages",
            banner.substring(scoreAt, (scoreAt + 400).coerceAtMost(banner.length)).contains("maxLines = 1")
        )
    }
}
