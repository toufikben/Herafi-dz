package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The verified badge on a review is a claim the server makes, not the client.
 *
 * `submitReview` (customer -> craftsman) used to set `isVerified = true` locally
 * as soon as a `requestId` was present, and nothing ever lowered it if the
 * upload then failed. `CraftsmanDetailSheet` paints the "verified review" badge
 * from that same column, so a review the server never accepted — written while
 * offline, rejected by RLS, or refused by `review_request_guard` because the
 * request was not completed — still showed up as verified on every screen, on
 * the device that wrote it.
 *
 * `submitCustomerReview` (craftsman -> customer) already does it correctly: it
 * starts the row at `isVerified = false` and takes the server's value when the
 * pull comes back. These assertions pin the customer->craftsman direction to the
 * same rule, so the two cannot drift apart again.
 */
class ReviewVerifiedBadgeTest {

    private val repositorySource: String by lazy {
        java.io.File("src/main/java/com/example/data/CraftsmanRepository.kt").readText()
    }

    /** A stored row must never be born verified. */
    @Test
    fun `a locally written review never starts out verified`() {
        val marker = "val review = ReviewEntity("
        val start = repositorySource.indexOf(marker)
        assertTrue("submitReview must build a ReviewEntity", start > 0)
        val block = repositorySource.substring(start, minOf(repositorySource.length, start + 1200))

        assertTrue("the block must be the one submitReview writes", block.contains("isVerified"))

        assertFalse(
            "isVerified = verified claims the server accepted the review before it was uploaded",
            block.contains("isVerified = verified")
        )
        assertTrue(
            "a local review row must start unverified, the server grants the badge",
            block.contains("isVerified = false")
        )
    }

    /** Only a successful upload may mark it. */
    @Test
    fun `the badge is granted only after the server accepted the upload`() {
        // The upload result is already known here; the row may only be promoted
        // when it succeeded, and only for a request-backed review.
        val marker = "dao.markReviewSyncState("
        val start = repositorySource.indexOf(marker)
        assertTrue("submitReview must record the upload outcome", start > 0)
        val after = repositorySource.substring(start, minOf(repositorySource.length, start + 600))

        assertTrue(
            "the accepted upload must promote the row, was: $after",
            after.contains("markReviewVerified") || after.contains("setReviewVerified")
        )
    }

    /** The craftsman->customer direction keeps its existing, correct behaviour. */
    @Test
    fun `the customer review direction still starts unverified`() {
        val marker = "com.example.data.db.CustomerReviewEntity("
        val start = repositorySource.indexOf(marker)
        assertTrue("submitCustomerReview must build the entity", start > 0)
        val block = repositorySource.substring(start, minOf(repositorySource.length, start + 900))

        assertTrue(
            "a craftsman->customer review must start unverified too",
            block.contains("isVerified = false")
        )
    }

    /** The screen must render the badge from the server-owned column. */
    @Test
    fun `the detail sheet paints the badge from isVerified`() {
        val sheet = java.io.File(
            "../app/src/main/java/com/example/ui/components/CraftsmanDetailSheet.kt"
        ).let { if (it.isFile) it else java.io.File("src/main/java/com/example/ui/components/CraftsmanDetailSheet.kt") }
        assertTrue("the review list must exist", sheet.isFile)
        val text = sheet.readText()
        assertTrue(
            "the verified badge belongs to a review row, driven by review.isVerified",
            text.contains("if (review.isVerified)")
        )
    }

    /** The DAO needs a way to promote a row once the server accepted it. */
    @Test
    fun `the DAO exposes a verification update`() {
        val dao = java.io.File(
            "../app/src/main/java/com/example/data/db/CraftsmanDao.kt"
        ).let { if (it.isFile) it else java.io.File("src/main/java/com/example/data/db/CraftsmanDao.kt") }
        assertTrue("CraftsmanDao must exist", dao.isFile)
        val text = dao.readText()
        assertTrue(
            "the DAO must allow promoting a review once the server verified it",
            text.contains("markReviewVerified")
        )
        assertTrue(
            "promotion must set isVerified, not merely the sync state",
            text.contains("SET isVerified = 1")
        )
        assertEquals(
            "the promoted row must be marked synced in the same statement",
            1,
            Regex("""SET\s+isVerified\s*=\s*1,\s*syncState\s*=\s*:syncState""").findAll(text).count()
                + Regex("""SET\s+syncState\s*=\s*:syncState,\s*isVerified\s*=\s*1""").findAll(text).count()
        )
    }
}
