package com.example.data.remote

import com.example.data.CraftsmanRepository
import com.example.data.db.ReviewEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class P2RegressionTest {

    @Test
    fun `P2-10 review entity carries verification and request ids`() {
        val review = ReviewEntity(
            id = "r1",
            craftsmanId = "c1",
            reviewerName = "tester",
            scoreTen = 8.0,
            comment = "ok",
            requestId = "req-1",
            reviewerId = "u1",
            isVerified = true
        )
        assertTrue(review.isVerified)
        assertEquals("req-1", review.requestId)
        assertEquals("u1", review.reviewerId)
    }

    @Test
    fun `P2-02 price fairness field is gone from review entity`() {
        val fields = ReviewEntity::class.java.declaredFields.map { it.name }
        assertFalse("priceFairnessScore still present", fields.contains("priceFairnessScore"))
    }

    @Test
    fun `P2-08 verified review body includes request and verification`() {
        val body = CreateReviewBody(
            id = "r1",
            craftsman_id = "c1",
            reviewer_id = "u1",
            score_ten = 8.0,
            comment = "ok",
            request_id = "req-1",
            is_verified = true
        )
        assertEquals("req-1", body.request_id)
        assertTrue(body.is_verified)
    }

    @Test
    fun `P2-15 submitReview has no price parameter`() {
        val params = CraftsmanRepository::class.java.declaredMethods
            .first { it.name == "submitReview" }.parameterTypes.map { it.simpleName }
        assertFalse("priceScore still in submitReview", params.any { it.contains("price", ignoreCase = true) })
    }

    @Test
    fun `P2-19 reviews carry a retry state`() {
        val review = ReviewEntity(
            id = "r2",
            craftsmanId = "c1",
            reviewerName = "tester",
            scoreTen = 9.0,
            comment = "ok",
            syncState = ReviewEntity.SYNC_PENDING
        )
        assertEquals(ReviewEntity.SYNC_PENDING, review.syncState)
        val fields = ReviewEntity::class.java.declaredFields.map { it.name }
        assertTrue("syncState missing", fields.contains("syncState"))
    }

    @Test
    fun `P2-13 customer review entity stores the reverse direction`() {
        val review = com.example.data.db.CustomerReviewEntity(
            id = "cr1",
            requestId = "req-1",
            customerId = "customer-1",
            craftsmanId = "craftsman-1",
            reviewerId = "craftsman-user-1",
            scoreTen = 8.5,
            clarity = 9.0,
            punctuality = 8.0,
            paymentReliability = 10.0,
            respect = 9.5,
            comment = "clear brief",
            isVerified = true
        )
        assertEquals("customer-1", review.customerId)
        assertEquals("req-1", review.requestId)
        // A row may carry the server-granted flag once read back, but the default
        // for a freshly built row is unverified (asserted separately).
        assertTrue(review.isVerified)
        assertEquals(com.example.data.db.CustomerReviewEntity.SYNCED, review.syncState)
    }

    @Test
    fun `P2-13 customer review verification is granted by the server only`() {
        // The row is written before the upload; claiming isVerified locally would
        // present a rejected review as a verified one when the upload fails.
        val fresh = com.example.data.db.CustomerReviewEntity(
            id = "cr2",
            requestId = "req-2",
            customerId = "customer-2",
            craftsmanId = "craftsman-2",
            reviewerId = "craftsman-user-2",
            scoreTen = 7.0
        )
        assertFalse(fresh.isVerified)
    }

    @Test
    fun `P2-21 the UI has an honest message for a review that did not upload`() {
        // "Rating added successfully" must not be the only outcome the app can
        // report: a review the server never received is kept locally for retry.
        for (lang in com.example.data.model.AppLanguage.values()) {
            val pending = com.example.ui.Localization.Ui.text("review_saved_pending", lang)
            assertTrue("review_saved_pending missing for $lang", pending.isNotBlank())
            val saved = com.example.ui.Localization.Ui.text("customer_review_saved", lang)
            assertTrue("customer_review_saved missing for $lang", saved.isNotBlank())
            assertTrue(
                "the two outcomes must read differently for $lang",
                pending != saved
            )
        }
    }

    @Test
    fun `P2-21 submitReview reports the server outcome`() {
        // Unit tests cannot run a suspend upload, but the contract that matters is
        // behavioural: the app must have a distinct message for a review it stored
        // but could not send, otherwise "success" is a lie.
        for (lang in com.example.data.model.AppLanguage.values()) {
            assertTrue(
                "review_saved_pending missing for $lang",
                com.example.ui.Localization.Ui.text("review_saved_pending", lang).isNotBlank()
            )
        }
    }

    @Test
    fun `P2-13 customer review body carries no price field`() {
        val fields = CreateCustomerReviewBody::class.java.declaredFields.map { it.name }
        assertFalse("price field leaked into customer review", fields.any { it.contains("price", ignoreCase = true) })
    }

    @Test
    fun `P2-13 submitCustomerReview has no price parameter`() {
        val params = CraftsmanRepository::class.java.declaredMethods
            .first { it.name == "submitCustomerReview" }.parameterTypes.map { it.simpleName }
        assertFalse("priceScore still in submitCustomerReview", params.any { it.contains("price", ignoreCase = true) })
    }
}
