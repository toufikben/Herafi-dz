package com.example.data

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PostgREST needs an operator in every filter value.
 *
 * `?customer_id=<uuid>` is not "equals" — PostgREST answers HTTP 400. The same
 * is true for `?craftsman_id=<uuid>`. Both call sites passed the bare id and
 * both wrapped the call in `runCatching`, so the failure was invisible:
 *
 *   - `refreshCurrentUserRequests()` threw 400 on every tick, so a customer's
 *     request list was always empty and the dialog said "no requests yet" even
 *     when the server held four of them;
 *   - `refreshReviewsForCraftsman()` threw 400 as well, so a craftsman's profile
 *     never showed the reviews stored on the server.
 *
 * The inbox path passed `eq.` and worked, which is why the bug looked
 * role-specific. Every other call site already passes `eq.`/`in.`; these two
 * were the exceptions.
 */
class PostgrestFilterValueTest {

    private fun source(relative: String): String {
        val candidates = listOf(
            java.io.File("src/main/java/$relative"),
            java.io.File("../app/src/main/java/$relative"),
            java.io.File("app/src/main/java/$relative")
        )
        return candidates.first { it.exists() }.readText()
    }

    @Test
    fun `the customer request query filters with eq`() {
        val repo = source("com/example/data/ServiceRequestRepository.kt")
        assertTrue(
            "a bare uuid is rejected with HTTP 400 and the list then looks empty",
            repo.contains("customerId = \"eq.\$customerId\"")
        )
    }

    @Test
    fun `the reviews query filters with eq`() {
        val sync = source("com/example/data/remote/SupabaseCraftsmanSync.kt")
        assertTrue(
            "the reviews pull passed the bare id and always failed with HTTP 400",
            sync.contains("getReviewsForCraftsman(\"eq.\$remoteId\"")
        )
    }

    @Test
    fun `no call site passes a bare id to these two endpoints`() {
        val repo = source("com/example/data/ServiceRequestRepository.kt")
        val sync = source("com/example/data/remote/SupabaseCraftsmanSync.kt")
        assertTrue(
            "the exact shape that failed must not come back",
            !Regex("""getServiceRequestsForCustomer\(\s*customerId = customerId\b""").containsMatchIn(repo)
        )
        assertTrue(
            "the exact shape that failed must not come back",
            !Regex("""getReviewsForCraftsman\(remoteId\b""").containsMatchIn(sync)
        )
    }

    @Test
    fun `the filters that already worked keep their operator`() {
        // Guards against "fixing" this by stripping eq. everywhere.
        val repo = source("com/example/data/ServiceRequestRepository.kt")
        val sync = source("com/example/data/remote/SupabaseCraftsmanSync.kt")
        assertTrue(repo.contains("ownerFilter = \"eq.\$ownerId\""))
        assertTrue(sync.contains("ownerId = \"eq.\$ownerId\""))
    }
}
