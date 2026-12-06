package com.example.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The price was removed from the product, not hidden.
 *
 * A published daily rate invited customers to compare quotes the platform
 * cannot honour, and the ordering option built on it let an invented number
 * decide who a customer saw first. Removing it means the column is gone from
 * the local table, from the sync body, from the API DTO and from every screen.
 *
 * These are source-level assertions on purpose: the defect they guard against
 * is a field that survives in one layer while another layer stops writing it,
 * which compiles cleanly and shows up only as a price appearing on a screen.
 */
class RemovePriceRegressionTest {

    private fun source(relative: String): File =
        listOf(
            File(relative),
            File("../app/$relative"),
            File("app/$relative")
        ).firstOrNull { it.isFile }
            ?: error("cannot locate $relative from ${File(".").absolutePath}")

    private fun mainSource(relative: String): String =
        source("src/main/java/com/example/$relative").readText()

    /** The parameter names of the `CraftsmanEntity` primary constructor. */
    private fun entityFieldNames(): List<String> {
        val body = mainSource("data/db/CraftsmanEntity.kt")
        return Regex("""^\s*(?:@\w+\s+)?val\s+(\w+)\s*:""", RegexOption.MULTILINE)
            .findAll(body)
            .map { it.groupValues[1] }
            .toList()
    }

    /** The column list of the rebuilt `craftsmen` table in `MIGRATION_14_15`. */
    private fun migrationColumns(): List<String> {
        val body = mainSource("data/db/AppDatabase.kt")
        val create = Regex(
            """CREATE TABLE IF NOT EXISTS craftsmen_new \(([\s\S]*?)\n\s*\)\s*\n""",
            RegexOption.IGNORE_CASE
        ).find(body)?.groupValues?.get(1)
            ?: error("MIGRATION_14_15 must rebuild the craftsmen table")
        return Regex("""^\s*(\w+)\s+(?:TEXT|INTEGER|REAL)""", RegexOption.MULTILINE)
            .findAll(create)
            .map { it.groupValues[1] }
            .toList()
    }

    @Test
    fun `the craftsman entity no longer stores a daily rate`() {
        val fields = entityFieldNames()
        assertTrue("the entity must still declare its real fields", fields.contains("yearsExperience"))
        assertFalse(
            "a rate field left in the entity keeps a price in the local database",
            fields.any { it.contains("RateDzd") || it.contains("dailyRate") }
        )
    }

    /**
     * The rebuild must produce exactly the entity's columns. A field added to
     * the entity without being added here would make Room reject the migrated
     * table, and a column left behind here would keep the removed price on
     * disk for every install that upgrades.
     */
    @Test
    fun `the rebuild keeps every surviving column and no removed one`() {
        val expected = entityFieldNames()
        val migrated = migrationColumns()

        assertEquals("the rebuild must list exactly the entity's columns", expected.toSet(), migrated.toSet())
        assertFalse(
            "dailyRateDzd survived the rebuild",
            migrated.any { it.contains("RateDzd") || it.contains("dailyRate") }
        )
        assertEquals("no column may be listed twice", migrated.size, migrated.toSet().size)
    }

    /**
     * `INSERT ... SELECT` names both sides explicitly, so a mismatch between
     * the two lists in the migration is a silent data loss.
     */
    @Test
    fun `the copy reads and writes the same columns`() {
        val body = mainSource("data/db/AppDatabase.kt")
        val insert = Regex(
            """INSERT INTO craftsmen_new \(([\s\S]*?)\)\s*SELECT\s+([\s\S]*?)\s+FROM craftsmen""",
            RegexOption.IGNORE_CASE
        ).find(body)?.groupValues
            ?: error("MIGRATION_14_15 must copy the existing rows into the rebuilt table")

        fun names(block: String): List<String> =
            block.split(',').map { it.trim().substringBefore(' ').trim() }.filter { it.isNotEmpty() }

        assertEquals(
            "a column written but not read leaves the row empty",
            names(insert[1]),
            names(insert[2])
        )
    }

    /**
     * Passing the rate through the layers that outlived the screen is what made
     * the removal incomplete the first time. Each of these writes one.
     */
    @Test
    fun `no layer still carries a daily rate`() {
        val carrying = listOf(
            "data/db/CraftsmanDao.kt",
            "data/db/CraftsmanEntity.kt",
            "data/CraftsmanRepository.kt",
            "data/SeedData.kt",
            "data/remote/SupabaseApi.kt",
            "data/remote/SupabaseCraftsmanSync.kt",
            "ui/MainViewModel.kt",
            "ui/components/AuthDialog.kt",
            "ui/components/CraftsmanCard.kt",
            "ui/components/CraftsmanDetailSheet.kt",
            "ui/components/CraftsmanProfileEdit.kt",
            "ui/components/FilterBar.kt",
            "ui/components/SettingsDialog.kt",
            "ui/screens/AddWorkerScreen.kt",
            "ui/screens/HomeScreen.kt"
        ).filter { file ->
            val text = mainSource(file)
            Regex("""dailyRateDzd|daily_rate_dzd""").containsMatchIn(text)
        }

        assertEquals("these layers still carry the removed price", emptyList<String>(), carrying)
    }

    /**
     * The ordering option only existed to sort by the removed rate. Left in the
     * enum it would still appear in the sort menu and order by nothing.
     */
    @Test
    fun `the price ordering option is gone`() {
        val option = mainSource("data/model/SortOption.kt")
        assertFalse("SortOption.PRICE_LOW must be removed with the price", option.contains("PRICE_LOW"))

        val viewModel = mainSource("ui/MainViewModel.kt")
        assertFalse(
            "a sort branch on a removed field either fails to compile or sorts by zero",
            viewModel.contains("dailyRateDzd")
        )
    }
}
