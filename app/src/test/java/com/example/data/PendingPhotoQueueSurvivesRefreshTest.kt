package com.example.data

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The photo retry queue must survive a refresh.
 *
 * `toEntity()` — the path a customer's own requests take — built a new row with
 *
 *     pendingPhotoPaths = "[]"
 *
 * and `dao.insertAll()` writes with `OnConflictStrategy.REPLACE`. `syncPendingRequests()`
 * uploads whatever photos it can and stores the ones that failed in exactly that
 * column for the next pass, so every refresh erased the list it had just built:
 * a photo whose upload failed while offline was never retried, and the request
 * stayed on the server with fewer photos than the customer attached, with nothing
 * in the UI saying one was missing.
 *
 * `imageUrls` is server-owned and is correctly replaced. `pendingPhotoPaths` is
 * local state and must be carried over for a row that already exists.
 */
class PendingPhotoQueueSurvivesRefreshTest {

    private val source: String by lazy {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/data/ServiceRequestRepository.kt"),
            java.io.File("../app/src/main/java/com/example/data/ServiceRequestRepository.kt"),
            java.io.File("app/src/main/java/com/example/data/ServiceRequestRepository.kt")
        )
        candidates.first { it.exists() }.readText()
    }

    private fun customerToEntityBody(): String {
        val start = source.indexOf("suspend fun com.example.data.remote.RemoteServiceRequest.toEntity(")
        assertTrue("the customer mapping must exist", start > 0)
        val end = source.indexOf("private suspend fun fetchCustomerDisplayNames(", start)
        assertTrue("could not bound the customer mapping", end > start)
        return source.substring(start, end)
    }

    @Test
    fun `the customer mapping keeps the local retry queue`() {
        val body = customerToEntityBody()
        assertTrue(
            "the retry queue must be carried over from the row we already have",
            body.contains("existing?.pendingPhotoPaths")
        )
    }

    @Test
    fun `the customer mapping does not blank the retry queue`() {
        val body = customerToEntityBody()
        assertTrue(
            "a hardcoded empty list here wiped every queued upload on each refresh",
            !body.contains("pendingPhotoPaths = \"[]\"")
        )
    }

    @Test
    fun `only the sync path empties the queue`() {
        // syncPendingRequests() narrows the queue to the files still failing;
        // nothing else may clear it.
        val syncStart = source.indexOf("suspend fun syncPendingRequests(")
        assertTrue(syncStart > 0)
        val syncEnd = source.indexOf("suspend fun createRequest(", syncStart)
        val sync = source.substring(syncStart, syncEnd)
        assertTrue(
            "the sync pass writes back only the files that still failed",
            sync.contains("stillFailedFiles")
        )
        assertTrue(
            "and it does so through the narrow DAO update, not a whole-row write",
            sync.contains("updatePendingPhotoPaths(")
        )
    }
}
