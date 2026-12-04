package com.example.data.remote

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * A request row carries the craftsman it was sent to, as an embedded resource.
 *
 * The craftsman-inbox query asks PostgREST for
 * `*,craftsmen!inner(id,name,phone,...)`, which returns the joined row under the
 * key `craftsmen`. [RemoteServiceRequest] declared the field as
 * `craftsmanPayload` with no `@Json(name = ...)`, so Moshi looked for a key called
 * `craftsmanPayload`, never found one, and left it null. `toCraftsmanEntity()`
 * then fell back to `craftsman_name` — a column `service_requests` does not have,
 * so also always null.
 *
 * Net effect: a request never carried the name of the craftsman it belongs to.
 * The customer's own list (`toEntity`) did not even try: it never read the
 * embedded row at all, so "My requests" showed a category, a location and a
 * description with no indication of who was asked.
 *
 * These decode the two payload shapes the app actually receives.
 */
class RemoteServiceRequestDecodeTest {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val adapter =
        moshi.adapter<List<RemoteServiceRequest>>(
            Types.newParameterizedType(List::class.java, RemoteServiceRequest::class.java)
        )

    /** The craftsman inbox query: `*,craftsmen!inner(...)`. */
    @Test
    fun `an embedded craftsman row is decoded`() {
        val payload = """[{
            "id":"77777777-7777-7777-7777-777777777777",
            "client_request_id":"88888888-8888-8888-8888-888888888888",
            "customer_id":"99999999-9999-9999-9999-999999999999",
            "craftsman_id":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
            "category_key":"PLUMBER","wilaya_code":"16","commune":"Bab Ezzouar",
            "description":"Fuite sous l'evier du salon","status":"open",
            "created_at":"2026-12-01T09:00:00Z","updated_at":"2026-12-01T09:00:00Z",
            "image_urls":[],
            "craftsmen":{"id":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa","name":"Karim",
              "phone":"+213555000111","category_key":"PLUMBER","wilaya_code":"16",
              "commune":"Bab Ezzouar","rating_score":8.5}
        }]"""

        val row = adapter.fromJson(payload)!!.single()
        assertNotNull(
            "the embedded craftsmen row must land in craftsmanPayload",
            row.craftsmanPayload
        )
        assertEquals("Karim", row.craftsmanPayload!!.name)
        assertEquals(8.5, row.craftsmanPayload!!.rating_score, 0.001)
    }

    /** The customer query: `*,craftsmen(...)` with no craftsman assigned. */
    @Test
    fun `a request without a craftsman still decodes`() {
        val payload = """[{
            "id":"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
            "client_request_id":"cccccccc-cccc-cccc-cccc-cccccccccccc",
            "customer_id":"dddddddd-dddd-dddd-dddd-dddddddddddd",
            "craftsman_id":null,
            "category_key":"BUILDER","wilaya_code":"31","commune":"Oran",
            "description":"Besoin d'un devis pour un mur","status":"open",
            "created_at":"2026-12-01T09:00:00Z","updated_at":"2026-12-01T09:00:00Z",
            "image_urls":[],"craftsmen":null
        }]"""

        val row = adapter.fromJson(payload)!!.single()
        assertEquals("open", row.status)
        assertEquals(null, row.craftsmanPayload)
    }
}
