package com.example.data.remote

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A review must not appear twice after it comes back from the server.
 *
 * `submitReview()` builds the row with
 *
 *     id = UUID.randomUUID().toString()
 *
 * and uploads it with that same id, so the server row carries the identical
 * uuid. The pull path in `refreshReviewsForCraftsman()` keys everything by
 * `remote_<uuid>`:
 *
 *     val localId = "remote_${review.id}"
 *
 * The two keys never met, and nothing deleted the local row, so a craftsman's
 * profile showed the same review twice: once from the row written at submit
 * time and once from the row fetched back. The rating count came from the
 * server, so the number was right while the list was longer than it.
 *
 * The fetched copy is authoritative — it carries the server's `created_at` and
 * the server-granted `is_verified` — so the local row is dropped when the pull
 * sees it.
 */
class ReviewNotDuplicatedTest {

    private val sync: String by lazy {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/data/remote/SupabaseCraftsmanSync.kt"),
            java.io.File("../app/src/main/java/com/example/data/remote/SupabaseCraftsmanSync.kt"),
            java.io.File("app/src/main/java/com/example/data/remote/SupabaseCraftsmanSync.kt")
        )
        candidates.first { it.exists() }.readText()
    }

    private val dao: String by lazy {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/data/db/CraftsmanDao.kt"),
            java.io.File("../app/src/main/java/com/example/data/db/CraftsmanDao.kt"),
            java.io.File("app/src/main/java/com/example/data/db/CraftsmanDao.kt")
        )
        candidates.first { it.exists() }.readText()
    }

    private fun refreshBody(): String {
        val start = sync.indexOf("suspend fun refreshReviewsForCraftsman(")
        assertTrue("refreshReviewsForCraftsman must exist", start > 0)
        val end = sync.indexOf("internal fun parseIsoTimestamp(", start)
        assertTrue("could not bound refreshReviewsForCraftsman", end > start)
        return sync.substring(start, end)
    }

    @Test
    fun `the pull drops the locally submitted copy`() {
        val body = refreshBody()
        assertTrue(
            "the local row is stored under a bare uuid and the fetched one under " +
                "remote_<uuid>; without deleting the bare one the review shows twice",
            body.contains("deleteReviewById(review.id)")
        )
    }

    @Test
    fun `the delete happens before the fetched row is inserted`() {
        val body = refreshBody()
        val deleteAt = body.indexOf("deleteReviewById(review.id)")
        val insertAt = body.indexOf("dao.insertReview(")
        assertTrue("both halves must be present", deleteAt > 0 && insertAt > 0)
        assertTrue(
            "deleting after the insert would remove nothing or the wrong row",
            deleteAt < insertAt
        )
    }

    @Test
    fun `the submitted id is the one the server echoes back`() {
        // The premise of the fix: submitReview uploads the local uuid itself, so
        // the server returns that same uuid and the bare row is a duplicate.
        val repo = java.io.File("src/main/java/com/example/data/CraftsmanRepository.kt").let { f ->
            listOf(f, java.io.File("../app/src/main/java/com/example/data/CraftsmanRepository.kt"))
                .first { it.exists() }
                .readText()
        }
        val start = repo.indexOf("suspend fun submitReview(")
        assertTrue("submitReview must exist", start > 0)
        val end = repo.indexOf("suspend fun retryPendingReviews(", start)
        val body = repo.substring(start, end)
        assertTrue(
            "the upload must send the local row id, otherwise the fix targets the wrong key",
            body.contains("id = review.id")
        )
        assertTrue(
            "and the local row must be keyed by a bare uuid, not a prefixed id",
            body.contains("id = UUID.randomUUID().toString()")
        )
    }

    @Test
    fun `the dao exposes a targeted delete`() {
        val start = dao.indexOf("fun deleteReviewById(")
        assertTrue("deleteReviewById must exist", start > 0)
        val windowStart = (start - 400).coerceAtLeast(0)
        val block = dao.substring(windowStart, dao.indexOf("\n\n", start).let { if (it < 0) dao.length else it })
        assertTrue(
            "the delete must target a single row by primary key",
            block.contains("DELETE FROM reviews WHERE id = :id")
        )
    }
}
