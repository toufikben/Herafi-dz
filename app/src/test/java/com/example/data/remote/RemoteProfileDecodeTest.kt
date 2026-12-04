package com.example.data.remote

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * The craftsman inbox names the customer by looking the ids up in `profiles`.
 *
 * `fetchCustomerDisplayNames()` asks PostgREST for two columns:
 *
 *     api.getProfiles(id = "in.(...)", select = "id,display_name")
 *
 * and decodes the answer into [RemoteProfile], whose `role` was a non-null String
 * with no default. Moshi treats that as a required field and throws
 * `JsonDataException: Required value 'role' missing` on every row.
 *
 * The whole lookup sits inside `runCatching { ... }.getOrDefault(emptyMap())`, so
 * nothing crashes and nothing is logged: the map is always empty and every
 * incoming request stays anonymous. The customer-name tests that already existed
 * only read the source text, so they kept passing while the feature never worked.
 *
 * This decodes the exact payload the query returns. `moshi.adapter(...)` resolves
 * the generated adapter for a `@JsonClass(generateAdapter = true)` class, which is
 * the one Retrofit uses, so the stricter required-field rules are what is tested.
 */
class RemoteProfileDecodeTest {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val adapter =
        moshi.adapter<List<RemoteProfile>>(
            Types.newParameterizedType(List::class.java, RemoteProfile::class.java)
        )

    /** What PostgREST returns for `select=id,display_name`. */
    private val payload = """
        [
          {"id":"11111111-1111-1111-1111-111111111111","display_name":"Amin"},
          {"id":"22222222-2222-2222-2222-222222222222","display_name":null}
        ]
    """.trimIndent()

    @Test
    fun `a profile row without the role column still decodes`() {
        val decoded = adapter.fromJson(payload)
        assertNotNull("the customer-name lookup must not throw on a real payload", decoded)
        assertEquals("both rows must survive decoding", 2, decoded!!.size)
        assertEquals("Amin", decoded[0].display_name)
    }

    @Test
    fun `a full profile row still decodes`() {
        val full = """[{"id":"33333333-3333-3333-3333-333333333333",
            "display_name":"Yacine","phone":null,"role":"customer"}]"""
        val decoded = adapter.fromJson(full)
        assertEquals("customer", decoded!!.single().role)
    }
}
