package com.example.data

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The craftsman inbox has to name the customer he is about to work for.
 *
 * #12 fixed `refreshForCraftsman()`, but that is not the path the live update
 * loop uses. `startLiveRequestUpdates()` calls `refreshForCraftsmanDirect()`,
 * which maps every row through `toCraftsmanEntity(remote.craftsman_name)` and
 * never looks a customer name up. So the fix landed on a method the app does not
 * call on its normal refresh, and the inbox stayed anonymous.
 */
class CraftsmanDirectInboxNameTest {

    private val source: String by lazy {
        java.io.File("src/main/java/com/example/data/ServiceRequestRepository.kt").readText()
    }

    private fun body(funName: String, nextFunName: String): String {
        val start = source.indexOf("suspend fun $funName(")
        assertTrue("$funName must exist", start > 0)
        val end = source.indexOf(nextFunName, start)
        assertTrue("could not bound $funName", end > start)
        return source.substring(start, end)
    }

    @Test
    fun `P2-12 the direct craftsman refresh resolves customer names`() {
        // Bounded by the next method that actually follows it. The old anchor was
        // `mergeRequests`, which was dead code once the inbox became a local read.
        val direct = body("refreshForCraftsmanDirect", "private suspend fun refreshForCraftsman(")
        assertTrue(
            "refreshForCraftsmanDirect must resolve the customer display names, " +
                "otherwise every incoming request is anonymous",
            direct.contains("fetchCustomerDisplayNames(")
        )
        assertTrue(
            "the resolved name must reach the entity",
            direct.contains("customerNames[remote.customer_id]")
        )
    }

    @Test
    fun `P2-12 the live update loop uses the direct refresh`() {
        // Pins the reason the previous fix was invisible: the loop calls Direct.
        val vm = java.io.File("src/main/java/com/example/ui/MainViewModel.kt").readText()
        val start = vm.indexOf("fun startLiveRequestUpdates()")
        assertTrue(start > 0)
        val loop = vm.substring(start, start + 3000)
        assertTrue(
            "the loop must refresh through the direct path",
            loop.contains("refreshForCraftsmanDirect()")
        )
    }
}
