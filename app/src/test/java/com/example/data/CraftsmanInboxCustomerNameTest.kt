package com.example.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The craftsman inbox has to name the customer he is about to work for.
 *
 * `toCraftsmanEntity()` never set `customerDisplayName`, and `refreshForCraftsman()`
 * never looked the names up, so the request list showed the category, the
 * location and the description but no idea who had asked. The customer path
 * already did the lookup — the craftsman path simply never got it.
 */
class CraftsmanInboxCustomerNameTest {

    private val source: String by lazy {
        java.io.File("src/main/java/com/example/data/ServiceRequestRepository.kt").readText()
    }

    @Test
    fun `P2-12 the craftsman refresh looks the customer names up`() {
        val start = source.indexOf("private suspend fun refreshForCraftsman(")
        assertTrue("refreshForCraftsman must exist", start > 0)
        val end = source.indexOf("private fun com.example.data.remote.RemoteServiceRequest.toCraftsmanEntity")
        val body = source.substring(start, end)
        assertTrue(
            "the craftsman path must fetch the customer display names, otherwise the row has no name",
            body.contains("fetchCustomerDisplayNames(")
        )
        assertTrue(
            "the fetched name must be handed to the entity",
            body.contains("customerNames[remote.customer_id]")
        )
    }

    @Test
    fun `P2-12 the craftsman entity carries the customer name`() {
        val start = source.indexOf("private fun com.example.data.remote.RemoteServiceRequest.toCraftsmanEntity")
        assertTrue("toCraftsmanEntity must exist", start > 0)
        // The customer-path helper is `suspend` (it awaits a DAO lookup), so anchor
        // on the extension name rather than on the exact modifier list.
        val end = source.indexOf(".toEntity(", start)
        assertTrue("toEntity must follow toCraftsmanEntity", end > start)
        val body = source.substring(start, end)
        assertTrue(
            "toCraftsmanEntity must accept the customer name",
            body.contains("customerDisplayName: String?")
        )
        assertTrue(
            "toCraftsmanEntity must write it into the row",
            body.contains("customerDisplayName = customerDisplayName")
        )
    }

    @Test
    fun `P2-12 the customer path still names the craftsman`() {
        // The reverse direction was already implemented; a regression here would
        // leave the customer unable to tell which craftsman accepted.
        assertTrue(source.contains("craftsmanName = craft?.name ?: craftsmanName"))
        assertFalse(
            "a blank name must not be stored as an empty string the UI renders",
            source.contains("customerDisplayName = \"\"")
        )
    }
}
