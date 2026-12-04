package com.example.data.remote

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * PostgREST returns exactly the columns a `select` asks for, so every DTO that is
 * ever fetched with a partial `select` must decode without the rest.
 *
 * `getCraftsmanForOwner()` is called with `select = "id"` from two places, and the
 * caller only reads `.id`:
 *
 *   - `getAssignedRequests()` builds the craftsman inbox from the ids of the
 *     profiles this user owns;
 *   - `refreshForCraftsman()` only needs to know that a profile exists.
 *
 * `RemoteCraftsman` declared seventeen non-null fields with no defaults. Moshi
 * treats a constructor parameter without a default as required (nullable or not),
 * so decoding `[{"id": "..."}]` threw `Required value 'owner_id' missing`.
 *
 * Both call sites wrap the call in `runCatching { ... }.getOrDefault(emptyList())`,
 * so nothing crashed and nothing was logged: `getAssignedRequests()` returned an
 * empty list, and `serviceRequests.value` was set to that empty list right after
 * the refresh had just written the rows into Room. A craftsman's request list was
 * empty no matter how many requests he had.
 *
 * This decodes the real one-column payload. It is the shape that has to survive.
 */
class RemoteCraftsmanPartialSelectTest {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val adapter =
        moshi.adapter<List<RemoteCraftsman>>(
            Types.newParameterizedType(List::class.java, RemoteCraftsman::class.java)
        )

    @Test
    fun `a craftsman row selected as id only still decodes`() {
        val payload = """[{"id":"44444444-4444-4444-4444-444444444444"}]"""
        val decoded = adapter.fromJson(payload)
        assertNotNull("getCraftsmanForOwner(select = \"id\") must not throw", decoded)
        assertEquals(
            "44444444-4444-4444-4444-444444444444",
            decoded!!.single().id
        )
    }

    @Test
    fun `a full craftsman row still decodes`() {
        val full = """[{"id":"55555555-5555-5555-5555-555555555555",
            "owner_id":"66666666-6666-6666-6666-666666666666","name":"Karim",
            "category_key":"PLUMBER","wilaya_code":"16","commune":"Bab Ezzouar",
            "phone":"+213555000111","whatsapp":null,"description":"Plomberie",
            "daily_rate_dzd":null,"years_experience":6,"skills_csv":"fuite",
            "is_verified":true,"status":"published","rating_score":8.5,
            "rating_count":4,"is_available":true}]"""
        val decoded = adapter.fromJson(full)!!.single()
        assertEquals("Karim", decoded.name)
        assertEquals(8.5, decoded.rating_score, 0.001)
        assertEquals(4, decoded.rating_count)
    }
}
