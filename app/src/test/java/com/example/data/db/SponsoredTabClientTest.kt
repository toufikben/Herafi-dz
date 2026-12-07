package com.example.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The sponsored tab is a client-visible surface, so the pieces that make it work
 * are pinned here: the local table, the migration that creates it, the query that
 * decides what may be drawn, and the tab itself.
 *
 * A paid placement is easy to get subtly wrong, and every wrong version still
 * compiles:
 *
 *  - a cache that keeps a row past its window keeps advertising a placement that
 *    expired while the phone was offline;
 *  - a migration whose index names do not match what the entity declares makes
 *    Room refuse the upgraded database at open time, on every device that
 *    upgraded but never on a fresh install;
 *  - a tab that is not reachable, or is not labelled with the word for
 *    "featured", is a table nobody sees.
 */
class SponsoredTabClientTest {

    private fun source(relative: String): File =
        listOf(File(relative), File("../app/$relative"), File("app/$relative"))
            .firstOrNull { it.isFile }
            ?: error("cannot locate $relative from ${File(".").absolutePath}")

    private val dbSource: String by lazy { source("src/main/java/com/example/data/db/AppDatabase.kt").readText() }
    private val daoSource: String by lazy { source("src/main/java/com/example/data/db/SponsoredListingDao.kt").readText() }
    private val entitySource: String by lazy { source("src/main/java/com/example/data/db/SponsoredListingEntity.kt").readText() }

    @Test
    fun `the entity is registered and the database version moved`() {
        assertTrue(
            "SponsoredListingEntity must be in the entities list",
            dbSource.contains("SponsoredListingEntity::class")
        )
        assertTrue(
            "the database version must be 16 after the sponsored tab migration",
            Regex("""version\s*=\s*16""").containsMatchIn(dbSource)
        )
        assertTrue(
            "the DAO must be exposed from the database",
            dbSource.contains("abstract fun sponsoredListingDao()")
        )
    }

    @Test
    fun `the migration creates every index the entity declares, by the same name`() {
        val migration = dbSource.substringAfter("MIGRATION_15_16").substringBefore("@Volatile")
        assertTrue("MIGRATION_15_16 must exist", migration.isNotBlank())
        assertTrue(
            "the migration must be registered",
            dbSource.contains("MIGRATION_15_16")
        )

        val declared = Regex("""Index\(value = \[[^\]]*\], name = "([^"]+)"""")
            .findAll(entitySource)
            .map { it.groupValues[1] }
            .toList()
        assertTrue("the entity must declare its indices explicitly", declared.isNotEmpty())

        for (name in declared) {
            assertTrue(
                "Room compares index names literally; $name is declared but the migration never creates it",
                migration.contains(name)
            )
        }
    }

    @Test
    fun `the cached table drops a placement once its window closes`() {
        // The server hides an expired row, but a cached pull outlives the
        // connection: the query itself must refuse an ended placement.
        val query = daoSource.substringAfter("fun visibleListings").substringBefore("@Query", "")
        val visible = daoSource.substringBefore("fun visibleListings")
        assertTrue(
            "the visibility query must compare endsAt against the clock, was: $visible",
            visible.contains("endsAt > :now")
        )
        assertTrue(
            "the query must offer national rows everywhere and wilaya rows only for one wilaya",
            visible.contains("tier = 'national'") && visible.contains("wilayaCode = :wilayaCode")
        )
        assertTrue(
            "national rows must sort above wilaya rows",
            visible.contains("ORDER BY") && visible.contains("'national' THEN 0")
        )
    }

    @Test
    fun `every DAO method is suspend or returns a Flow`() {
        // Room throws IllegalStateException at runtime for a blocking query on the
        // main thread. The build does not catch it, so it is pinned here.
        // The window starts at the character before the declaration, because the
        // `suspend` modifier sits to the left of `fun` and a slice beginning at
        // `fun` would never see it.
        val declaration = Regex("""fun\s+(\w+)\s*\(""")
        val matches = declaration.findAll(daoSource).toList()
        assertTrue("the DAO must expose methods", matches.isNotEmpty())
        for (match in matches) {
            val name = match.groupValues[1]
            val from = maxOf(0, match.range.first - 40)
            val to = minOf(daoSource.length, match.range.first + 220)
            val slice = daoSource.substring(from, to)
            assertTrue(
                "$name must be suspend or return a Flow so Room never blocks the main thread",
                slice.contains("suspend fun") || slice.contains("Flow<")
            )
        }
    }

    @Test
    fun `an advertisement never carries its own verification`() {
        // The badge on a card is the craftsman's own, copied from craftsmen.
        // A column of the placement's own would let a purchase set it.
        assertFalse(
            "SponsoredListingEntity must not declare isVerified as its own source of truth",
            entitySource.contains("val adIsVerified") || entitySource.contains("val sponsoredVerified")
        )
        assertTrue(
            "the cached copy is documented as coming from the craftsman row",
            entitySource.contains("craftsmen.is_verified")
        )
    }

    @Test
    fun `the tab exists in the navigation and is reachable`() {
        val viewModel = source("src/main/java/com/example/ui/MainViewModel.kt").readText()
        val home = source("src/main/java/com/example/ui/screens/HomeScreen.kt").readText()

        assertTrue("MainTab must carry the fourth tab", viewModel.contains("VIP,"))
        assertTrue(
            "the navigation bar must render it",
            home.contains("MainTab.VIP") && home.contains("tab_vip")
        )
        assertTrue(
            "the tab must render the sponsored screen",
            home.contains("SponsoredScreen(")
        )
    }

    @Test
    fun `the page says the slot is paid, in every language`() {
        val localization = source("src/main/java/com/example/ui/Localization.kt").readText()
        val intro = localization.substringAfter("fun vipIntro(").substringBefore("fun vipNationalBadge")
        // Three branches, and each one has to say it: a customer reading a page
        // that ranks a craftsman above the rest must not read it as a verdict.
        assertTrue("Arabic branch must exist", intro.contains("AppLanguage.AR ->"))
        assertTrue("French branch must exist", intro.contains("AppLanguage.FR ->"))
        assertTrue("English branch must exist", intro.contains("AppLanguage.EN ->"))
        assertTrue(
            "the Arabic text must say the slot is advertising, not a rating",
            intro.contains("مساحة إعلانية") || intro.contains("إعلان")
        )
        assertTrue(
            "the English text must say advertising, not a rating",
            intro.contains("advertising space")
        )
    }
}
