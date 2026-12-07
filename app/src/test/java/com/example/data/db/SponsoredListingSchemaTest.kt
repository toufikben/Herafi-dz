package com.example.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The sponsored slot is a paid placement, so it must be narrow by construction.
 *
 * The page is the fourth tab: a national listing for the whole country and a
 * wilaya listing for the craftsman's own wilaya. The money buys rank and reach,
 * nothing else — it must never buy a verdict. Two rules follow from that and are
 * pinned here:
 *
 *  - a listing is visible only while it is inside its paid window, so an expired
 *    placement disappears on its own instead of needing a manual takedown;
 *  - the client never writes the table. If a craftsman could insert his own row
 *    he would publish an advertisement he never paid for, and the only thing
 *    standing between that and the page would be a client-side check.
 *
 * The badge the card shows (`is_verified`) must also stay the server's call: an
 * advertisement is rank, not trust.
 */
class SponsoredListingSchemaTest {

    private fun migration(): File =
        listOf(File("../supabase/migrations"), File("supabase/migrations"), File("migrations"))
            .firstOrNull { it.isDirectory }
            ?.listFiles { f: File -> f.extension == "sql" }
            ?.sortedBy { it.name }
            ?.filter { it.readText().contains("create table if not exists public.sponsored_listings") }
            ?.lastOrNull()
            ?: error("no migration creates public.sponsored_listings from ${File(".").absolutePath}")

    private val sql: String by lazy { migration().readText() }

    @Test
    fun `the table carries the paid window and the tier`() {
        for (column in listOf("craftsman_id", "tier", "wilaya_code", "starts_at", "ends_at", "is_active")) {
            assertTrue(
                "sponsored_listings must declare $column",
                Regex("""\b$column\b""").containsMatchIn(sql)
            )
        }
        assertTrue(
            "tier is a closed set: national or wilaya",
            sql.contains("check (tier in ('national', 'wilaya'))") ||
                Regex("""check\s*\(\s*tier\s+in\s*\(\s*'national'\s*,\s*'wilaya'\s*\)\s*\)""")
                    .containsMatchIn(sql)
        )
    }

    @Test
    fun `a national listing cannot carry a wilaya code and a wilaya listing must`() {
        // Without this the two tiers blur: a "national" row with a wilaya would
        // be filtered out of the country view by the client and never seen.
        assertTrue(
            "the tier/wilaya pairing must be constrained, was: $sql",
            Regex("""tier\s*=\s*'wilaya'\s*\)?\s*(and|->)""").containsMatchIn(sql) ||
                sql.contains("wilaya_code is not null")
        )
        assertTrue(
            "a national row must not be pinned to one wilaya",
            sql.contains("tier = 'national' and wilaya_code is null") ||
                sql.contains("wilaya_code is null")
        )
    }

    @Test
    fun `the window is checked so an ended listing cannot be renewed by a bad write`() {
        assertTrue(
            "ends_at must be after starts_at",
            Regex("""ends_at\s*>\s*starts_at""").containsMatchIn(sql)
        )
    }

    @Test
    fun `the client may read but never write`() {
        assertFalse(
            "no insert policy may exist: an advertisement is sold, not self-published",
            Regex("""create policy[^;]*on public\.sponsored_listings\s+for\s+insert""", RegexOption.IGNORE_CASE)
                .containsMatchIn(sql)
        )
        assertTrue(
            "reads must be granted through a select policy",
            Regex("""create policy[^;]*on public\.sponsored_listings\s+for\s+select""", RegexOption.IGNORE_CASE)
                .containsMatchIn(sql)
        )
        assertTrue("row level security must be enabled", sql.contains("enable row level security"))
    }

    @Test
    fun `only a live, active listing is readable`() {
        val selectPolicy = Regex(
            """create policy[^;]*on public\.sponsored_listings\s+for\s+select[^;]*;""",
            RegexOption.IGNORE_CASE
        ).find(sql)?.value ?: error("sponsored_listings must have a select policy")
        assertTrue(
            "the policy must gate on is_active, was: $selectPolicy",
            selectPolicy.contains("is_active")
        )
        assertTrue(
            "the policy must gate on the current time inside the window, was: $selectPolicy",
            selectPolicy.contains("now()") && selectPolicy.contains("starts_at") && selectPolicy.contains("ends_at")
        )
    }

    @Test
    fun `the table is shaped for the query the page runs`() {
        // The page asks: active rows for me, national first, then my wilaya,
        // newest first. Without the index that is a full scan of every listing
        // ever sold.
        assertTrue(
            "an index must cover the tier/wilaya/window lookup",
            Regex("""create index[^;]*sponsored_listings[^;]*\(""", RegexOption.IGNORE_CASE).containsMatchIn(sql)
        )
    }

    @Test
    fun `expiry is enforced by the server, not only by the client`() {
        // `is_active` is the operator's switch; the window is the contract. A
        // job flips the switch when the window closes so both agree, and the
        // select policy reads the window anyway.
        assertTrue(
            "a scheduled job must close expired listings",
            sql.contains("cron.schedule") && sql.contains("sponsored")
        )
    }

    @Test
    fun `an advertisement never buys the verified badge`() {
        // A paying craftsman is not a verified one. The card may show the badge,
        // but it reads it from craftsmen.is_verified, which only the server sets.
        // Comments are stripped first: the migration *documents* that the badge
        // comes from craftsmen.is_verified, and a column of the placement's own
        // is a different thing from a sentence about the right one.
        val ddl = sql.lineSequence()
            .filterNot { it.trimStart().startsWith("--") }
            .joinToString("\n")
            .replace(Regex("""--[^\n]*"""), "")
        assertFalse(
            "the sponsored table must not carry its own verification column",
            Regex("""\bis_verified\b""").containsMatchIn(ddl)
        )
    }
}
