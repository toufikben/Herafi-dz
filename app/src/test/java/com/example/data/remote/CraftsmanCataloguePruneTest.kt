package com.example.data.remote

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalogue prune must be fed local ids, not bare uuids.
 *
 * `toLocalEntity()` stores every server row under a prefixed local id:
 *
 *     val localId = "remote_$id"
 *
 * and the prune is
 *
 *     DELETE FROM craftsmen WHERE id LIKE 'remote_%' AND id NOT IN (:keepIds)
 *
 * `refreshPublishedCraftsmen()` passed `all.map { it.id }` — the bare uuid — so
 * no stored id ever matched the keep-list, `NOT IN` held for every row, and the
 * delete removed the entire cached catalogue.
 *
 * It runs on startup and again every 60 seconds from `startCraftsmenSyncLoop`:
 * each pass inserted the pages and then immediately wiped them, so the list was
 * empty most of the time and flickered with whatever the last page had written.
 * Search, filters and the saved tab all worked off an empty table.
 *
 * The keep-list has to be built the same way the rows were stored.
 */
class CraftsmanCataloguePruneTest {

    private val source: String by lazy {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/data/remote/SupabaseCraftsmanSync.kt"),
            java.io.File("../app/src/main/java/com/example/data/remote/SupabaseCraftsmanSync.kt"),
            java.io.File("app/src/main/java/com/example/data/remote/SupabaseCraftsmanSync.kt")
        )
        candidates.first { it.exists() }.readText()
    }

    private fun refreshBody(): String {
        val start = source.indexOf("suspend fun refreshPublishedCraftsmen(")
        assertTrue("refreshPublishedCraftsmen must exist", start > 0)
        val end = source.indexOf("suspend fun upsertOwnedCraftsman(", start)
        assertTrue("could not bound refreshPublishedCraftsmen", end > start)
        return source.substring(start, end)
    }

    @Test
    fun `the prune keep-list uses the prefixed local id`() {
        val body = refreshBody()
        assertTrue(
            "the keep-list must hold `remote_<uuid>`, the way toLocalEntity stores the row; " +
                "bare uuids never match and the prune deletes the whole catalogue",
            body.contains("deleteRemoteCraftsmenNotIn(all.map { \"remote_\${it.id}\" })")
        )
    }

    @Test
    fun `the prune is not fed a bare uuid`() {
        val body = refreshBody()
        assertTrue(
            "a bare `it.id` here is the server uuid, not the stored local id",
            !body.contains("deleteRemoteCraftsmenNotIn(all.map { it.id })")
        )
    }

    @Test
    fun `the stored local id really carries the prefix`() {
        // The two halves must agree: this pins the half the fix depends on.
        val mapperStart = source.indexOf("private fun RemoteCraftsman.toLocalEntity(")
        assertTrue("toLocalEntity must exist", mapperStart > 0)
        val mapperEnd = source.indexOf("SyncResult.Success", mapperStart).let {
            if (it < 0) source.length else it
        }
        val mapper = source.substring(mapperStart, mapperEnd)
        assertTrue(
            "rows are stored as `remote_<uuid>`, which is why the keep-list must be prefixed",
            mapper.contains("\"remote_\$id\"")
        )
    }

    @Test
    fun `the prune query only ever touches prefixed rows`() {
        val dao = java.io.File("src/main/java/com/example/data/db/CraftsmanDao.kt").let { f ->
            listOf(f, java.io.File("../app/src/main/java/com/example/data/db/CraftsmanDao.kt"))
                .first { it.exists() }
                .readText()
        }
        val start = dao.indexOf("fun deleteRemoteCraftsmenNotIn(")
        assertTrue("deleteRemoteCraftsmenNotIn must exist", start > 0)
        // The @Query annotation sits above the function, so take a window that
        // starts before it rather than a slice from the function name onward.
        val windowStart = (start - 400).coerceAtLeast(0)
        val end = dao.indexOf("\n\n", start)
        val block = dao.substring(windowStart, if (end < 0) dao.length else end)
        assertTrue(
            "the delete must stay scoped to server rows, so user-created craftsmen survive",
            block.contains("id LIKE 'remote_%'")
        )
    }
}
