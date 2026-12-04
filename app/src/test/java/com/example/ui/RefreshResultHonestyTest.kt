package com.example.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `refreshServiceRequests()` branches on the role, but only the customer branch
 * keeps the result of the network call.
 *
 * The craftsman branch used to read:
 *
 *     serviceRequestRepository.refreshForCraftsmanDirect()       // result dropped
 *     serviceRequests.value = serviceRequestRepository.getAssignedRequests()
 *     Result.success(serviceRequests.value.size)                 // invented
 *
 * so `result.isFailure` was false on every craftsman refresh, including a
 * refresh that never reached the server. The offline banner below it
 * ("saved locally, will send later") therefore could never appear for a
 * craftsman, and a pull-to-refresh with no connectivity looked like a success.
 *
 * A refresh that fails has to be reported as a failure, whichever role ran it.
 */
class RefreshResultHonestyTest {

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
    fun `the craftsman refresh keeps the server result`() {
        val body = refreshBody()
        assertTrue(
            "the craftsman branch must assign the outcome of refreshForCraftsmanDirect()",
            body.contains("val result = if (isCraftsman)") ||
                body.contains("result = serviceRequestRepository.refreshForCraftsmanDirect()")
        )
        assertFalse(
            "a craftsman refresh must not fabricate a success result",
            Regex("""Result\.success\(serviceRequests\.value\.size\)""").containsMatchIn(body)
        )
    }
}
