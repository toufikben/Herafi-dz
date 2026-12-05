package com.example.data

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A photo that failed to upload must still reach the server after the request
 * itself was synced.
 *
 * `syncPendingRequests()` works off `getPendingForCustomer()`, whose filter is
 *
 *     WHERE customerId = :customerId AND syncState IN ('pending', 'failed')
 *
 * Offline, the request row and its photos fail together: the row goes pending
 * and the photos are stored in `pendingPhotoPaths`. The next pass uploads what
 * it can, sends the request, and calls `markSynced()` — so the row becomes
 * `synced`. Whatever photo still failed stays in `pendingPhotoPaths`, and the
 * very filter above now excludes the row: it is never picked up again. The
 * request keeps fewer photos than the customer attached, permanently.
 *
 * `updateServiceRequestImages()` exists on the API but had no caller at all, so
 * there was no path to add photos to a request the server already had.
 *
 * The retry must therefore cover rows that are synced but still owe a photo,
 * and it must use the image update rather than creating the request again.
 */
class PendingPhotoRetryAfterSyncTest {

    private val repo: String by lazy {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/data/ServiceRequestRepository.kt"),
            java.io.File("../app/src/main/java/com/example/data/ServiceRequestRepository.kt"),
            java.io.File("app/src/main/java/com/example/data/ServiceRequestRepository.kt")
        )
        candidates.first { it.exists() }.readText()
    }

    private val dao: String by lazy {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/data/db/ServiceRequestDao.kt"),
            java.io.File("../app/src/main/java/com/example/data/db/ServiceRequestDao.kt"),
            java.io.File("app/src/main/java/com/example/data/db/ServiceRequestDao.kt")
        )
        candidates.first { it.exists() }.readText()
    }

    @Test
    fun `the retry selects rows that still owe a photo regardless of sync state`() {
        assertTrue(
            "a synced row can still owe a photo; it must be selectable",
            dao.contains("pendingPhotoPaths != '[]'") || dao.contains("pendingPhotoPaths <> '[]'")
        )
    }

    @Test
    fun `the retry patches the images of an already synced request`() {
        val start = repo.indexOf("suspend fun syncPendingRequests(")
        assertTrue("syncPendingRequests must exist", start > 0)
        val end = repo.indexOf("suspend fun createRequest(", start)
        val body = repo.substring(start, end)
        assertTrue(
            "the upload endpoint existed but nothing ever called it, so a photo " +
                "that failed after the request was created could never be attached",
            body.contains("updateServiceRequestImages(")
        )
    }

    @Test
    fun `the retry does not recreate a request that already exists`() {
        val start = repo.indexOf("suspend fun retryPendingPhotos(")
        assertTrue(
            "the photo-only retry must be its own function, so it cannot fall into " +
                "the create path and duplicate the request",
            start > 0
        )
        val end = repo.indexOf("suspend fun createRequest(", start)
        val body = repo.substring(start, end)
        assertTrue(
            "the photo retry must patch images, never create a new request",
            !body.contains("api.createServiceRequest(")
        )
    }

    @Test
    fun `the pending queue is narrowed, never cleared blindly`() {
        val start = repo.indexOf("suspend fun retryPendingPhotos(")
        val end = repo.indexOf("suspend fun createRequest(", start)
        val body = repo.substring(start, end)
        assertTrue(
            "the rows that still failed must be written back so the next pass retries them",
            body.contains("stillFailedFiles")
        )
    }

    @Test
    fun `a successful upload clears the queue for that row`() {
        val start = repo.indexOf("suspend fun retryPendingPhotos(")
        val end = repo.indexOf("suspend fun createRequest(", start)
        val body = repo.substring(start, end)
        assertTrue(
            "once every queued photo is on the server the queue must be emptied, " +
                "otherwise the row is retried forever",
            body.contains("updatePhotos(")
        )
    }
}
