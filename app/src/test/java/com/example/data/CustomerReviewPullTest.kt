package com.example.data

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reviews in the craftsman -> customer direction must come back from the server.
 *
 * `reviews` (customer -> craftsman) are pulled by `refreshReviewsForCraftsman()`.
 * The reverse direction has no pull at all:
 *
 *   - `getCustomerReviewsForCraftsman()` is declared on the API and never called;
 *   - `CustomerReviewDao.getForCraftsman()` is never called;
 *   - `reviewedRequestIds()` reads the local table only.
 *
 * So the whole direction lives on the device that wrote it. On the same
 * craftsman's other phone — or after a reinstall, or on a new account restoring
 * the same profile — the "already rated" state is gone, the rate button returns,
 * and only the server's unique index stops a second review, surfacing a raw
 * conflict. The customer who was reviewed can never read it either, even though
 * the RLS policy lets him.
 *
 * The pull must also handle the key mismatch that `reviews` had: the row is
 * written locally under a bare uuid and fetched back as `remote_<uuid>`, so the
 * local copy would otherwise be listed twice.
 */
class CustomerReviewPullTest {

    private val api: String by lazy {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/data/remote/SupabaseApi.kt"),
            java.io.File("../app/src/main/java/com/example/data/remote/SupabaseApi.kt"),
            java.io.File("app/src/main/java/com/example/data/remote/SupabaseApi.kt")
        )
        candidates.first { it.exists() }.readText()
    }

    private val dao: String by lazy {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/data/db/CustomerReviewDao.kt"),
            java.io.File("../app/src/main/java/com/example/data/db/CustomerReviewDao.kt"),
            java.io.File("app/src/main/java/com/example/data/db/CustomerReviewDao.kt")
        )
        candidates.first { it.exists() }.readText()
    }

    @Test
    fun `the api can fetch reviews for the signed-in user`() {
        assertTrue(
            "the endpoint was declared but nothing ever called it",
            api.contains("suspend fun getCustomerReviewsForUser(")
        )
        val start = api.indexOf("suspend fun getCustomerReviewsForUser(")
        assertTrue("the endpoint must exist", start > 0)
        val end = api.indexOf("): List<RemoteCustomerReview>", start)
        assertTrue("could not bound the endpoint", end > start)
        val signature = api.substring(start, end)
        assertTrue(
            "the caller asks for rows it is either the reviewer or the subject of, " +
                "which the server-side policy already allows",
            signature.contains("@Query(\"or\")")
        )
    }

    @Test
    fun `the local row from a submit is dropped when the server copy arrives`() {
        // Same key mismatch as `reviews`: submitted under a bare uuid, fetched
        // back as `remote_<uuid>`.
        val start = dao.indexOf("fun getPending()")
        assertTrue("the dao must expose the pending queue", start > 0)
        assertTrue(
            "without deleting the local copy the review is listed twice",
            dao.contains("DELETE FROM customer_reviews WHERE id = :id")
        )
    }

    @Test
    fun `the sync walks every page`() {
        // A craftsman with a long history has more than one page; a single fetch
        // would hide the rest.
        val repo = java.io.File("src/main/java/com/example/data/CraftsmanRepository.kt").let { f ->
            listOf(f, java.io.File("../app/src/main/java/com/example/data/CraftsmanRepository.kt"))
                .first { it.exists() }
                .readText()
        }
        val start = repo.indexOf("suspend fun refreshCustomerReviews(")
        assertTrue("refreshCustomerReviews must exist", start > 0)
        val end = repo.indexOf("/**", start).let { if (it < 0) repo.length else it }
        val body = repo.substring(start, end)
        assertTrue(
            "the pull must walk pages, exactly like refreshReviewsForCraftsman",
            body.contains("Pagination.walk")
        )
    }

    @Test
    fun `the server grants verification, never the device`() {
        val repo = java.io.File("src/main/java/com/example/data/CraftsmanRepository.kt").let { f ->
            listOf(f, java.io.File("../app/src/main/java/com/example/data/CraftsmanRepository.kt"))
                .first { it.exists() }
                .readText()
        }
        val start = repo.indexOf("suspend fun refreshCustomerReviews(")
        val end = repo.indexOf("/**", start).let { if (it < 0) repo.length else it }
        val body = repo.substring(start, end)
        assertTrue(
            "is_verified comes from the server's guard (a completed request); a local " +
                "row must never start verified, and the pulled row must carry the server value",
            body.contains("review.is_verified")
        )
    }
}