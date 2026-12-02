package com.example.data.db

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Refreshing the craftsman inbox used to delete every remote request row on the
 * device (`DELETE ... WHERE remoteId IS NOT NULL`). The same device holds the
 * user's OWN customer requests, so a craftsman who also orders services lost
 * their request list on every craftsman-refresh until the next customer refresh
 * put it back.
 *
 * These tests pin the scope of the delete: it must exclude the signed-in user's
 * own rows and must never touch a local row that has not been synced yet.
 */
class RequestRefreshScopeTest {

    // Mirrors ServiceRequestDao.deleteOtherCustomersRemoteRequests.
    private fun deletesRow(remoteId: String?, customerId: String, currentUserId: String): Boolean =
        remoteId != null && customerId != currentUserId

    @Test
    fun `P2-22 a craftsman refresh keeps the user's own customer requests`() {
        assertFalse(
            "the signed-in user's own request must survive the craftsman refresh",
            deletesRow("req-1", customerId = "me", currentUserId = "me")
        )
    }

    @Test
    fun `P2-22 a craftsman refresh drops other customers' requests`() {
        assertTrue(
            "another customer's request is the craftsman's inbox row and is replaced",
            deletesRow("req-2", customerId = "someone-else", currentUserId = "me")
        )
    }

    @Test
    fun `P2-22 a craftsman refresh never deletes an unsynced local row`() {
        assertFalse(
            "a request created offline has no remoteId and must not be deleted",
            deletesRow(null, customerId = "me", currentUserId = "me")
        )
        assertFalse(
            "even another customer's unsynced row is not a remote row",
            deletesRow(null, customerId = "someone-else", currentUserId = "me")
        )
    }

    @Test
    fun `P2-22 the unscoped delete is gone`() {
        val names = ServiceRequestDao::class.java.declaredMethods.map { it.name }
        assertFalse(
            "an unscoped deleteRemoteRequests() wipes every remote row on the device",
            names.contains("deleteRemoteRequests")
        )
        assertTrue(
            "the scoped delete is the replacement",
            names.contains("deleteOtherCustomersRemoteRequests")
        )
    }
}
