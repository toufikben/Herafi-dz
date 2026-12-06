package com.example.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Room validates the schema after running the migrations, and that validation
 * compares the *indices* of each table by name.
 *
 * For an index whose expected name does not start with `index_` the comparison
 * is literal. `ServiceRequestEntity` used to declare one unnamed index, so Room
 * expected `index_service_requests_customerId_clientRequestId`, while the
 * migrations had created `service_requests_client_request_idx` (plus two
 * further indices the entity never declared). The two sets could never be equal,
 * so opening a migrated database threw
 * `IllegalStateException: Migration didn't properly handle: service_requests`
 * and the app could not start for anyone upgrading.
 *
 * A fresh install creates exactly what the entity declares, which is why this
 * only ever broke on upgrade. The rule is checked against the sources here.
 */
class IndexNamesMatchMigrationsTest {

    private fun source(relative: String): File =
        listOf(
            File(relative),
            File("../app/$relative"),
            File("app/$relative")
        ).firstOrNull { it.isFile }
            ?: error("cannot locate $relative from ${File(".").absolutePath}")

    private fun entitySource(name: String): String =
        source("src/main/java/com/example/data/db/$name.kt").readText()

    private fun databaseSource(): String =
        source("src/main/java/com/example/data/db/AppDatabase.kt").readText()

    /** Index names the migrations create for [table]. */
    private fun migrationIndexNames(table: String): Set<String> =
        Regex(
            """CREATE\s+(?:UNIQUE\s+)?INDEX\s+IF\s+NOT\s+EXISTS\s+(\w+)\s+ON\s+$table\s*\(""",
            RegexOption.IGNORE_CASE
        ).findAll(databaseSource()).map { it.groupValues[1] }.toSet()

    /** Index names the entity declares explicitly. */
    private fun declaredIndexNames(entity: String): Set<String> =
        Regex("""Index\([\s\S]*?name\s*=\s*"([^"]+)"""")
            .findAll(entitySource(entity))
            .map { it.groupValues[1] }
            .toSet()

    /** An `Index(...)` arm that carries no `name =`. */
    private fun hasUnnamedIndex(entity: String): Boolean =
        Regex("""Index\([^)]*\)""")
            .findAll(entitySource(entity))
            .any { !it.value.contains("name") }

    @Test
    fun `service_requests declares exactly the indices its migrations create`() {
        val created = migrationIndexNames("service_requests")
        assertTrue("expected the migrations to create indices", created.isNotEmpty())

        assertFalse(
            "an unnamed index makes Room expect `index_service_requests_...`, " +
                "which never matches the name the migrations created",
            hasUnnamedIndex("ServiceRequestEntity")
        )

        assertEquals(
            "every index the migrations create must be declared with the same " +
                "name, or Room rejects the migrated schema",
            created,
            declaredIndexNames("ServiceRequestEntity")
        )
    }

    /**
     * A database that Room itself created at v13 carries the generated name for
     * the old unnamed index. The corrective migration must drop it, or every
     * install that already ran v13 keeps failing validation forever.
     */
    @Test
    fun `the corrective migration drops the generated index name`() {
        val db = databaseSource()
        assertTrue(
            "v13 installs carry index_service_requests_customerId_clientRequestId",
            db.contains("DROP INDEX IF EXISTS index_service_requests_customerId_clientRequestId")
        )
    }

    /**
     * `MIGRATION_14_15` rebuilds `craftsmen` to remove the price, and `DROP TABLE`
     * takes the indices with it. The entity used to declare none while the
     * migrations created five, so no path produced the same table twice: a fresh
     * install had no indices and a migrated one had five. They are declared on
     * the entity now, and the rebuild recreates them, so both paths agree.
     */
    @Test
    fun `craftsmen declares exactly the indices the rebuild creates`() {
        val created = migrationIndexNames("craftsmen")
        assertTrue("expected the rebuild to recreate the craftsmen indices", created.isNotEmpty())

        assertFalse(
            "an unnamed craftsmen index would never match the name the rebuild creates",
            hasUnnamedIndex("CraftsmanEntity")
        )

        assertEquals(
            "a declared index missing from the rebuild is silently dropped on upgrade",
            created,
            declaredIndexNames("CraftsmanEntity")
        )
    }
}
