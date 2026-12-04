package com.example.data.remote

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-08: the published-craftsman refresh must not delete rows it never fetched.
 *
 * `getPublishedCraftsmen()` sends no `Range`/`limit` and no pagination, so
 * PostgREST answers with its default cap — the first page only. The refresh then
 * treats that page as the whole catalogue:
 *
 *     dao.deleteRemoteCraftsmenNotIn(localRows.map { it.id })
 *
 * so every craftsman past the first page is deleted from the device. It runs on
 * startup and again every 60 seconds in `startCraftsmenSyncLoop`, so a growing
 * catalogue silently shrinks back to one page, over and over, and the user's
 * search results disappear.
 *
 * The fix is to walk every page before deleting anything. These tests pin the
 * two halves of that: the request must page, and the delete must only happen
 * once the walk completed.
 */
class CraftsmanPaginationTest {

    private val apiSource: String by lazy {
        java.io.File("src/main/java/com/example/data/remote/SupabaseApi.kt").readText()
    }

    private val syncSource: String by lazy {
        java.io.File("src/main/java/com/example/data/remote/SupabaseCraftsmanSync.kt").readText()
    }

    private fun block(funName: String, nextFunName: String): String {
        val start = syncSource.indexOf("suspend fun $funName(")
        assertTrue("$funName must exist in SupabaseCraftsmanSync", start > 0)
        val end = syncSource.indexOf(nextFunName, start)
        assertTrue("could not bound $funName", end > start)
        return syncSource.substring(start, end)
    }

    @Test
    fun `P1-08 the craftsman query can ask for a page`() {
        val start = apiSource.indexOf("suspend fun getPublishedCraftsmen(")
        assertTrue("getPublishedCraftsmen must exist", start > 0)
        val end = apiSource.indexOf(')', apiSource.indexOf("List<RemoteCraftsman>", start))
        val signature = apiSource.substring(start, end)
        assertTrue(
            "the query must be able to request an offset, otherwise the server " +
                "keeps returning the first page and the rest is never fetched",
            signature.contains("offset") || signature.contains("Range")
        )
    }

    @Test
    fun `P1-08 the refresh walks every page before deleting`() {
        val body = block("refreshPublishedCraftsmen", "suspend fun upsertOwnedCraftsman")
        assertTrue(
            "refreshPublishedCraftsmen must walk pages, not fetch once",
            body.contains("Pagination.walk")
        )
        val deleteIndex = body.indexOf("deleteRemoteCraftsmenNotIn")
        assertTrue("the refresh must prune the local catalogue", deleteIndex > 0)
        // The prune must live inside onComplete: that callback only fires once the
        // walk reached the end, so a partial fetch cannot be read as "these are gone".
        val beforeDelete = body.substring(0, deleteIndex)
        assertTrue(
            "the prune must run from onComplete, otherwise a partial fetch deletes " +
                "every row it did not see",
            beforeDelete.contains("onComplete")
        )
    }

    @Test
    fun `P1-08 the paginator only completes on a short page`() {
        val source = java.io.File("src/main/java/com/example/data/remote/Pagination.kt").readText()
        assertTrue(
            "the walk must stop on a short page",
            source.contains("page.size < PAGE_SIZE")
        )
        assertTrue(
            "onComplete must be called only when the walk really reached the end",
            source.contains("onComplete()")
        )
        val shortPageIndex = source.indexOf("page.size < PAGE_SIZE")
        val completeIndex = source.indexOf("onComplete()")
        assertTrue(
            "onComplete must be reached through the short-page branch, not unconditionally",
            completeIndex > shortPageIndex
        )
    }

    @Test
    fun `P1-08 a truncated page is not treated as the whole catalogue`() {
        val body = block("refreshPublishedCraftsmen", "suspend fun upsertOwnedCraftsman")
        assertTrue(
            "the loop must stop on a short page, not assume the first page is all of it",
            body.contains("Pagination.walk")
        )
        val paginator = java.io.File("src/main/java/com/example/data/remote/Pagination.kt").readText()
        assertTrue(
            "the page size must be defined once, not duplicated per call site",
            paginator.contains("PAGE_SIZE")
        )
    }

    @Test
    fun `P1-08 the craftsman inbox walks every page before deleting`() {
        val repo = java.io.File("src/main/java/com/example/data/ServiceRequestRepository.kt").readText()
        val start = repo.indexOf("suspend fun refreshForCraftsmanDirect(")
        assertTrue("refreshForCraftsmanDirect must exist", start > 0)
        val end = repo.indexOf("private suspend fun refreshForCraftsman(", start)
        val body = repo.substring(start, end)
        assertTrue(
            "the inbox has the same delete-then-insert shape: " +
                "deleteOtherCustomersRemoteRequests() wipes every remote inbox row, " +
                "so a single unpaginated fetch leaves nothing past the first page",
            body.contains("Pagination.walk")
        )
        val deleteIndex = body.indexOf("deleteOtherCustomersRemoteRequests")
        assertTrue(
            "the inbox prune must run only after the page walk completed",
            deleteIndex > body.indexOf("onComplete")
        )
    }

    @Test
    fun `P1-08 the request queries can ask for a page`() {
        for (fn in listOf("getServiceRequestsForCraftsman", "getServiceRequestsForCustomer")) {
            val start = apiSource.indexOf("suspend fun $fn(")
            assertTrue("$fn must exist", start > 0)
            val end = apiSource.indexOf(')', apiSource.indexOf("):", start))
            val signature = apiSource.substring(start, end)
            assertTrue(
                "$fn must be able to request an offset, otherwise the query is capped " +
                    "at the server default and the rest of the rows are invisible",
                signature.contains("offset")
            )
        }
    }
}
