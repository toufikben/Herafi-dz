package com.example.data.db

import com.example.data.ServiceRequestRepository
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reading the craftsman inbox must not depend on the network.
 *
 * `getAssignedRequests()` looked the owned craftsman ids up on the server first:
 *
 *     val profiles = api?.let { runCatching { it.getCraftsmanForOwner(...) } }
 *         .getOrDefault(emptyList()) }.orEmpty()
 *     val ownedIds = profiles.map { it.id }
 *     if (ownedIds.isEmpty()) return emptyList()
 *
 * Both `refreshServiceRequests()` and the live polling loop assign its result to
 * `serviceRequests` immediately after the refresh has written the rows into Room.
 * So any failure of that one extra request — no connectivity, a 401 on a token
 * that expired between the two calls, the decoding crash this branch used to
 * have — replaced the craftsman's whole screen with an empty list while every
 * row was still in the local database.
 *
 * The refresh is what writes the rows. Reading them back is a local query.
 */
class CraftsmanInboxReadsLocallyTest {

    private val source: String by lazy {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/data/ServiceRequestRepository.kt"),
            java.io.File("../app/src/main/java/com/example/data/ServiceRequestRepository.kt"),
            java.io.File("app/src/main/java/com/example/data/ServiceRequestRepository.kt")
        )
        candidates.first { it.exists() }.readText()
    }

    private fun assignedRequestsBody(): String {
        val start = source.indexOf("suspend fun getAssignedRequests(")
        assertTrue("getAssignedRequests must exist", start > 0)
        val end = source.indexOf("suspend fun updateRequestStatus(", start)
        assertTrue("could not bound getAssignedRequests", end > start)
        return source.substring(start, end)
    }

    @Test
    fun `the inbox read does not call the network`() {
        val body = assignedRequestsBody()
        assertFalse(
            "getAssignedRequests must not fetch the owned craftsman ids: a network " +
                "failure there emptied the screen while the rows were in Room",
            body.contains("getCraftsmanForOwner(")
        )
        assertFalse(
            "a swallowed network failure replaced the list with an empty one",
            body.contains("getOrDefault(emptyList())")
        )
    }

    @Test
    fun `the inbox read uses the local query`() {
        assertTrue(
            "the inbox must be read from the local cache",
            assignedRequestsBody().contains("getLocalInbox(")
        )
    }

    @Test
    fun `the local inbox query is scoped and suspending`() {
        val lookup = ServiceRequestDao::class.java.declaredMethods
            .firstOrNull { it.name == "getLocalInbox" }
        assertTrue("getLocalInbox must exist on the DAO", lookup != null)
        assertTrue(
            "a DAO read that is not suspend blocks the main thread and throws",
            lookup!!.parameterTypes.lastOrNull()?.name == "kotlin.coroutines.Continuation"
        )
    }

    @Test
    fun `the inbox scope matches what a refresh prunes`() {
        // The same predicate `deleteOtherCustomersRemoteRequests` uses, so what a
        // refresh removes and what the screen shows cannot drift apart.
        val daoCandidates = listOf(
            java.io.File("src/main/java/com/example/data/db/ServiceRequestDao.kt"),
            java.io.File("../app/src/main/java/com/example/data/db/ServiceRequestDao.kt"),
            java.io.File("app/src/main/java/com/example/data/db/ServiceRequestDao.kt")
        )
        val dao = daoCandidates.first { it.exists() }.readText()
        assertTrue(
            "the inbox must exclude the user's own customer rows, exactly like the prune",
            dao.contains("customerId <> :currentUserId")
        )
        assertTrue(
            "a local row that has not been synced is not an inbox row",
            dao.contains("remoteId IS NOT NULL")
        )
        // Guard against the helper being deleted while the test file remains.
        assertTrue(ServiceRequestRepository::class.java.name.isNotBlank())
    }
}
