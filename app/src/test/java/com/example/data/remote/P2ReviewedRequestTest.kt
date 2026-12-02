package com.example.data.remote

import com.example.data.db.CraftsmanDao
import com.example.data.db.CustomerReviewDao
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rating action used to stay on a completed request after it had already
 * been reviewed. A second tap reached the server, hit the one-review-per-request
 * constraint and surfaced a raw 409 to the user.
 *
 * The fix needs two pieces, and both are pinned here because a unit test cannot
 * render Compose:
 *  - the DAOs must answer "which requests did I already review" in both
 *    directions (customer -> craftsman and craftsman -> customer);
 *  - the dialog must have an "already rated" label, so the row can say why the
 *    action is gone instead of silently dropping it.
 */
class P2ReviewedRequestTest {

    @Test
    fun `P2-23 both DAOs expose the reviewed request ids for a reviewer`() {
        for (dao in listOf(CraftsmanDao::class.java, CustomerReviewDao::class.java)) {
            val methods = dao.declaredMethods.map { it.name }
            assertTrue(
                "${dao.simpleName} must report the requests already reviewed",
                methods.contains("reviewedRequestIds")
            )
            assertTrue(
                "${dao.simpleName} must answer whether one reviewer already rated one request",
                methods.contains("countForRequest")
            )
        }
    }

    @Test
    fun `P2-23 the reviewed set is scoped to the reviewer, not the request`() {
        // A request carries a review by the customer and a review by the
        // craftsman. Keying the set on the request alone would hide the second
        // party's action, so both queries must filter by reviewerId.
        for (dao in listOf(CraftsmanDao::class.java, CustomerReviewDao::class.java)) {
            val query = dao.declaredMethods
                .first { it.name == "reviewedRequestIds" }
                .annotations
                .filterIsInstance<androidx.room.Query>()
                .first()
                .value
                .lowercase()
            assertTrue(
                "${dao.simpleName}.reviewedRequestIds must filter by reviewerId, was: $query",
                query.contains("reviewerid")
            )
        }
        // The craftsman review table allows legacy rows with a null requestId;
        // only request-bound rows count as "this request was reviewed".
        val craftsmanQuery = CraftsmanDao::class.java.declaredMethods
            .first { it.name == "reviewedRequestIds" }
            .annotations.filterIsInstance<androidx.room.Query>().first().value.lowercase()
        assertTrue(
            "legacy reviews without a request must not mark a request as rated, was: $craftsmanQuery",
            craftsmanQuery.contains("requestid is not null")
        )
    }

    @Test
    fun `P2-23 the already-rated label exists in every language`() {
        for (lang in com.example.data.model.AppLanguage.values()) {
            val label = com.example.ui.Localization.Ui.text("already_rated_label", lang)
            assertTrue("already_rated_label missing for $lang", label.isNotBlank())
        }
    }
}
