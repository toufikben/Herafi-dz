package com.example.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Signing out must not leave the previous account's data for the next one.
 *
 * `logoutUser()` cleared the session tokens and the user flow and nothing else:
 *
 *   - `serviceRequests` kept the previous account's rows in memory, and
 *     `openServiceRequests()` shows the dialog *before* its refresh finishes;
 *   - a failed refresh falls back to `getAssignedRequests()`, which reads the
 *     local inbox (`customerId <> me`) and would return whatever the previous
 *     craftsman had cached;
 *   - `bookmarks` has no owner column, so the next account inherited the
 *     previous account's favourites.
 *
 * On a shared phone that is another customer's request text on screen. The fix
 * drops the in-memory state and the server-backed cache at sign-out, while
 * keeping locally queued (unsynced) requests, which belong to their author and
 * carry no remote id.
 */
class LogoutClearsAccountDataTest {

    private fun source(relative: String): String {
        val candidates = listOf(
            java.io.File("src/main/java/$relative"),
            java.io.File("../app/src/main/java/$relative"),
            java.io.File("app/src/main/java/$relative")
        )
        return candidates.first { it.exists() }.readText()
    }

    private fun logoutBody(): String {
        val vm = source("com/example/ui/MainViewModel.kt")
        val start = vm.indexOf("fun logoutUser()")
        assertTrue("logoutUser must exist", start > 0)
        val end = vm.indexOf("fun openSettings(", start)
        assertTrue("could not bound logoutUser", end > start)
        return vm.substring(start, end)
    }

    @Test
    fun `the in-memory request list is cleared`() {
        assertTrue(
            "the dialog is shown before the refresh, so a leftover list is visible " +
                "to the account that signs in next",
            logoutBody().contains("serviceRequests.value = emptyList()")
        )
    }

    @Test
    fun `the per-account dialogs are closed`() {
        val body = logoutBody()
        for (state in listOf("showServiceRequestsDialog.value = false", "showRatingDialog.value = false")) {
            assertTrue("$state must be reset", body.contains(state))
        }
        assertTrue("the selected craftsman must be forgotten", body.contains("selectedCraftsmanId.value = null"))
    }

    @Test
    fun `the server-backed cache and favourites are dropped`() {
        val body = logoutBody()
        assertTrue(
            "cached server requests would be returned by getAssignedRequests() " +
                "when the next refresh fails",
            body.contains("deleteSyncedRemoteRequests()")
        )
        assertTrue(
            "bookmarks have no owner column; they must not survive a sign-out",
            body.contains("clearBookmarks()")
        )
    }

    @Test
    fun `locally queued requests survive the clear`() {
        val dao = source("com/example/data/db/ServiceRequestDao.kt")
        val start = dao.indexOf("fun deleteSyncedRemoteRequests(")
        assertTrue("deleteSyncedRemoteRequests must exist", start > 0)
        val windowStart = (start - 400).coerceAtLeast(0)
        val block = dao.substring(windowStart, dao.indexOf("\n\n", start).let { if (it < 0) dao.length else it })
        assertTrue(
            "deleting unsynced rows would lose a request the user wrote offline",
            block.contains("WHERE remoteId IS NOT NULL")
        )
    }

    @Test
    fun `the favourites delete exists`() {
        val dao = source("com/example/data/db/CraftsmanDao.kt")
        val start = dao.indexOf("fun clearBookmarks(")
        assertTrue(start > 0)
        val windowStart = (start - 400).coerceAtLeast(0)
        val block = dao.substring(windowStart, dao.indexOf("\n\n", start).let { if (it < 0) dao.length else it })
        assertTrue(block.contains("DELETE FROM bookmarks"))
    }
}
