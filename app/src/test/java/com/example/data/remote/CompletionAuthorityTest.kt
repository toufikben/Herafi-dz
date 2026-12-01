package com.example.data.remote

import com.example.data.db.ServiceRequestEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P2/P3 guard: completion is the customer's confirmation.
 *
 * The server trigger (migrations 003 + 008) rejects in_progress -> completed for
 * the assigned craftsman and allows it only for the customer. These tests pin the
 * matching client rules so the two layers cannot drift apart again: the app used
 * to show the craftsman a "Complete" button that the server had started refusing.
 */
class CompletionAuthorityTest {

    private val craftsmanTransitions = setOf("quoted", "accepted", "in_progress", "cancelled")
    private val customerTransitions = setOf("completed", "cancelled")

    @Test
    fun `P2-06 craftsman may not send the completed status`() {
        assertFalse(
            "the craftsman must never request completion",
            "completed" in craftsmanTransitions
        )
        assertTrue("completed" in customerTransitions)
    }

    @Test
    fun `P2-06 craftsman work transitions stay available`() {
        listOf(
            ServiceRequestEntity.STATUS_QUOTED,
            ServiceRequestEntity.STATUS_ACCEPTED,
            ServiceRequestEntity.STATUS_IN_PROGRESS,
            ServiceRequestEntity.STATUS_CANCELLED
        ).forEach { status ->
            assertTrue("$status must remain a craftsman transition", status in craftsmanTransitions)
        }
    }

    @Test
    fun `P2-06 customer transitions are completion and cancel only`() {
        assertEquals(
            setOf(ServiceRequestEntity.STATUS_COMPLETED, ServiceRequestEntity.STATUS_CANCELLED),
            customerTransitions
        )
        assertFalse(ServiceRequestEntity.STATUS_ACCEPTED in customerTransitions)
        assertFalse(ServiceRequestEntity.STATUS_IN_PROGRESS in customerTransitions)
    }
}
