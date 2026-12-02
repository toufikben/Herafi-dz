package com.example.data

import com.example.data.db.ServiceRequestEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reviewed-request list must exclude a request that already carries a
 * review, otherwise the rating dialog offers it again and the server answers
 * with a conflict.
 */
class RatingEligibilityTest {

    private fun request(
        id: String,
        craftsmanId: String?,
        status: String,
        remoteId: String? = id
    ) = ServiceRequestEntity(
        id = id,
        remoteId = remoteId,
        customerId = "me",
        craftsmanId = craftsmanId,
        categoryKey = "plumbing",
        wilayaCode = "16",
        commune = "Alger",
        description = "fuite",
        status = status
    )

    @Test
    fun `P2-23 a completed unreviewed request is offered`() {
        val list = RatingEligibility.completedRequestsFor(
            requests = listOf(request("r1", "remote_c1", ServiceRequestEntity.STATUS_COMPLETED)),
            craftsmanId = "remote_c1",
            alreadyRated = emptySet()
        )
        assertEquals(1, list.size)
        assertEquals("r1", list.first().id)
    }

    @Test
    fun `P2-23 a request already reviewed is not offered again`() {
        val list = RatingEligibility.completedRequestsFor(
            requests = listOf(request("r1", "remote_c1", ServiceRequestEntity.STATUS_COMPLETED)),
            craftsmanId = "remote_c1",
            alreadyRated = setOf("r1")
        )
        assertTrue("a rated request must not be offered twice", list.isEmpty())
    }

    @Test
    fun `P2-23 an unfinished request is never offered`() {
        for (status in listOf(
            ServiceRequestEntity.STATUS_OPEN,
            ServiceRequestEntity.STATUS_QUOTED,
            ServiceRequestEntity.STATUS_ACCEPTED,
            ServiceRequestEntity.STATUS_IN_PROGRESS,
            ServiceRequestEntity.STATUS_CANCELLED
        )) {
            val list = RatingEligibility.completedRequestsFor(
                requests = listOf(request("r1", "remote_c1", status)),
                craftsmanId = "remote_c1",
                alreadyRated = emptySet()
            )
            assertTrue("status $status must not be ratable", list.isEmpty())
        }
    }

    @Test
    fun `P2-23 another craftsman's request is not offered`() {
        val list = RatingEligibility.completedRequestsFor(
            requests = listOf(request("r1", "remote_c2", ServiceRequestEntity.STATUS_COMPLETED)),
            craftsmanId = "remote_c1",
            alreadyRated = emptySet()
        )
        assertTrue(list.isEmpty())
    }

    @Test
    fun `P2-23 a local craftsman id also matches its remote form`() {
        val list = RatingEligibility.completedRequestsFor(
            requests = listOf(request("r1", "c1", ServiceRequestEntity.STATUS_COMPLETED)),
            craftsmanId = "remote_c1",
            alreadyRated = emptySet()
        )
        assertEquals("local rows carry the bare id and must still match", 1, list.size)
    }

    @Test
    fun `P2-23 an unsynced request is matched by its local id when reviewed`() {
        val list = RatingEligibility.completedRequestsFor(
            requests = listOf(request("local-1", "remote_c1", ServiceRequestEntity.STATUS_COMPLETED, remoteId = null)),
            craftsmanId = "remote_c1",
            alreadyRated = setOf("local-1")
        )
        assertTrue("a row without remoteId is keyed by its local id", list.isEmpty())
    }
}
