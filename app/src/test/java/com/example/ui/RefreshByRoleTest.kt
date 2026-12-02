package com.example.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `refreshServiceRequests()` is what the pull-to-refresh action runs, for both
 * roles. It unconditionally called:
 *
 *     serviceRequestRepository.refreshCurrentUserRequests()
 *
 * which fetches the requests where the signed-in user is the CUSTOMER. On a
 * craftsman account that returns nothing, so pulling to refresh on a craftsman
 * device quietly refreshed the wrong thing and the inbox never picked up new
 * work.
 *
 * The live loop already branches on the role; the manual refresh did not.
 */
class RefreshByRoleTest {

    private val vm: String by lazy {
        java.io.File("src/main/java/com/example/ui/MainViewModel.kt").readText()
    }

    private fun refreshBody(): String {
        val start = vm.indexOf("fun refreshServiceRequests()")
        assertTrue("refreshServiceRequests must exist", start > 0)
        val end = vm.indexOf("fun retryPendingServiceRequests", start)
        assertTrue("could not bound refreshServiceRequests", end > start)
        return vm.substring(start, end)
    }

    @Test
    fun `P2-27 the manual refresh branches on the role`() {
        val body = refreshBody()
        assertTrue(
            "the manual refresh must ask whether the user is a craftsman, exactly like the live loop",
            body.contains("CRAFTSMAN")
        )
        assertTrue(
            "a craftsman refresh must use the craftsman path",
            body.contains("refreshForCraftsmanDirect()")
        )
    }

    @Test
    fun `P2-27 the customer path is still there`() {
        assertTrue(
            "the customer refresh must not be removed by the branch",
            refreshBody().contains("refreshCurrentUserRequests()")
        )
    }
}
