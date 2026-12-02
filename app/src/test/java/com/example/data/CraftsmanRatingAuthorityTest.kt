package com.example.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The device used to recompute the craftsman average by hand the moment a
 * review was written locally:
 *
 *     val newAverage = ((oldScore * oldCount) + score) / (oldCount + 1)
 *     dao.updateCraftsmanRating(craftsmanId, roundedAverage, newCount)
 *
 * Two things are wrong with that. The server is the owner of the published
 * average (it has a trigger, and since 014 it only counts a review once it is
 * revealed), so the local number disagreed with every other device. And when the
 * upload failed, the invented average stayed on screen for good — a rating the
 * server never accepted.
 *
 * The rule now: write the review row, upload it, then read the server aggregate
 * back. No local arithmetic.
 */
class CraftsmanRatingAuthorityTest {

    private val repositorySource: String by lazy {
        java.io.File("src/main/java/com/example/data/CraftsmanRepository.kt").readText()
    }

    @Test
    fun `P2-24 the repository no longer averages a review locally`() {
        assertFalse(
            "the hand-computed average must not come back: it disagrees with the server and survives a failed upload",
            repositorySource.contains("updateCraftsmanRating(craftsmanId, roundedAverage")
        )
        assertFalse(
            "no local average math in submitReview",
            repositorySource.contains("val newAverage =")
        )
    }

    @Test
    fun `P2-24 the server aggregate is read back after a successful upload`() {
        assertTrue(
            "refreshCraftsmanRatingFromServer must exist",
            repositorySource.contains("private suspend fun refreshCraftsmanRatingFromServer")
        )
        val calls = repositorySource.split("refreshCraftsmanRatingFromServer(").size - 1
        // One declaration plus the verified upload and the retry path.
        assertTrue(
            "the server aggregate must be pulled after both upload paths, found $calls references",
            calls >= 3
        )
    }

    @Test
    fun `P2-24 the only writer of the published average is the server read-back`() {
        val writers = repositorySource
            .lines()
            .filter { it.contains("updateCraftsmanRating(") }
        // The declaration site in the DAO is not here; every call in this file
        // must live inside refreshCraftsmanRatingFromServer.
        val index = repositorySource.indexOf("private suspend fun refreshCraftsmanRatingFromServer")
        val refreshed = repositorySource.substring(index)
        val outside = writers.filterNot { refreshed.contains(it.trim()) }
        assertTrue(
            "a write outside the server read-back would fake the published rating: $outside",
            outside.isEmpty()
        )
    }
}
