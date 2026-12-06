package com.example.data.db

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The published average of an account that no longer has any counting review
 * must come back to zero.
 *
 * `refresh_revealed_ratings()` is the scheduled sweep behind
 * `herafi-reveal-ratings` (`*&#47;15`). It walked a set derived from the reviews
 * table:
 *
 *     select distinct craftsman_id from reviews where is_verified and request_id is not null
 *
 * so an account was only ever visited while it still had a review. Once the last
 * review was deleted — or every remaining one stopped counting — the id vanished
 * from the set and the stale score stayed on the profile for good. The database
 * confirms it: one customer carries `customer_rating_score = 8.0` with
 * `customer_rating_count = 1` and no `customer_reviews` row behind it, while
 * calling `refresh_customer_rating()` on that same id correctly resets it to
 * `0/0`. The repair works; nothing was asking it to run.
 *
 * A set of ids that can only shrink is the wrong shape for a repair sweep. These
 * assertions pin the sweep to the accounts themselves.
 */
class RatingAggregateSweepTest {

    private fun sqlFile(name: String): File =
        listOf(
            File("../supabase/$name"),
            File("supabase/$name"),
            File("$name")
        ).firstOrNull { it.isFile }
            ?: error("cannot locate $name from ${File(".").absolutePath}")

    /** The most recent definition of the sweep, wherever it lives. */
    private fun sweepSource(): String {
        val candidates = listOf(
            "migrations/027_rating_sweep_covers_empty_accounts.sql",
            "schema.sql"
        ).map(::sqlFile).filter { it.isFile }
        assertTrue("the sweep must be defined in one of $candidates", candidates.isNotEmpty())
        return candidates.joinToString("\n") { it.readText() }
    }

    @Test
    fun `the sweep visits accounts, not only ids that still carry a review`() {
        val source = sweepSource()
        val body = source.substringAfter(
            "function public.refresh_revealed_ratings",
            missingDelimiterValue = ""
        )
        assertTrue("refresh_revealed_ratings must exist", body.isNotEmpty())

        assertFalse(
            "a set derived from the reviews table cannot repair an account whose last review went away",
            Regex("""select\s+distinct\s+(craftsman_id|customer_id)\s+from\s+public\.(reviews|customer_reviews)""")
                .containsMatchIn(body)
        )
        assertTrue(
            "the sweep must walk the account tables so a cleared score can be recomputed",
            Regex("""from\s+public\.craftsmen""").containsMatchIn(body) &&
                Regex("""from\s+public\.profiles""").containsMatchIn(body)
        )
    }

    @Test
    fun `the sweep still only touches accounts that could carry a rating`() {
        val body = sweepSource().substringAfter(
            "function public.refresh_revealed_ratings",
            missingDelimiterValue = ""
        )
        // Every craftsman row is a candidate; customers are limited to the role
        // that can actually be reviewed, so the sweep does not rewrite rows it
        // has no opinion about.
        assertTrue(
            "customers must be filtered to the reviewable role",
            body.contains("role = 'customer'")
        )
    }

    @Test
    fun `the sweep stays callable only by trusted code`() {
        val source = sweepSource()
        // It rewrites every aggregate in the schema; an anonymous caller must not
        // be able to trigger that work.
        assertTrue(
            "the sweep must not be executable by anon",
            source.contains("revoke all on function public.refresh_revealed_ratings() from public") ||
                source.contains("REVOKE ALL ON FUNCTION public.refresh_revealed_ratings() FROM PUBLIC") ||
                source.contains("revoke execute on function public.refresh_revealed_ratings() from anon")
        )
    }
}
