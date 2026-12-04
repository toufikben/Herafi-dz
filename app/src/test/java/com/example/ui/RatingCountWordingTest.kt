package com.example.ui

import com.example.data.model.AppLanguage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 024 changed what the number next to the stars means.
 *
 * `rating_count` used to be the number of review rows. Because a review is tied
 * to a completed request and a customer may open as many as he likes, one
 * customer could produce ten rows and the card read "10 reviews" for one person.
 * The aggregate now counts distinct customers, so the label must say
 * "customers" — a count that means people and a label that says "reviews" is a
 * lie in both directions (it overstates a single customer's weight and
 * understates a craftsman with many verdicts from few clients).
 */
class RatingCountWordingTest {

    private fun read(path: String): String {
        // Unit tests run from the module directory, so a repository-relative
        // path such as "supabase/migrations/..." needs the "../" form. Resolve
        // both roots so the assertion is about the source, not about which
        // directory Gradle happened to pick.
        val candidates = listOf(
            java.io.File(path),
            java.io.File("../$path"),
            java.io.File("app/$path")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("cannot locate $path from ${java.io.File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun `the card labels the published count as customers`() {
        val source = read("src/main/java/com/example/ui/components/CraftsmanCard.kt")
        assertTrue(
            "the card must use the customer wording introduced with 024",
            source.contains("customer_count_word")
        )
        assertFalse(
            "the card must not label a customer count as reviews",
            source.contains("\"rating_word\"")
        )
    }

    @Test
    fun `the detail sheet labels the published count as customers`() {
        val source = read("src/main/java/com/example/ui/components/CraftsmanDetailSheet.kt")
        assertTrue(source.contains("customer_count_word"))
        assertFalse(
            "the detail sheet must not label a customer count as reviews",
            source.contains("\"review_count_word\"")
        )
    }

    @Test
    fun `the customer wording exists in all three languages`() {
        val source = read("src/main/java/com/example/ui/Localization.kt")
        val start = source.indexOf("\"customer_count_word\"")
        assertTrue("the key must exist", start > 0)
        val line = source.substring(start, source.indexOf('\n', start))
        // The line must carry a distinct value for each shipped language.
        assertTrue("Arabic", line.contains("AppLanguage.AR"))
        assertTrue("French", line.contains("AppLanguage.FR"))
        assertTrue("English", line.contains("AppLanguage.EN"))
    }

    @Test
    fun `the server aggregate counts customers not rows`() {
        val sql = read("supabase/migrations/024_p2_rating_one_opinion.sql")
        assertTrue(
            "the aggregate must group by reviewer so one customer is one opinion",
            sql.contains("group by reviewer_id")
        )
        assertTrue(
            "the published count must be the number of distinct customers",
            sql.contains("count(distinct reviewer_id)")
        )
    }
}
