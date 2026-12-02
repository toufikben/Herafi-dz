package com.example.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Photos are private since 016, so a stored value is an object path, not a URL.
 *
 * Before this, upload returned `/object/public/request-photos/...` and the whole
 * app relied on it. When the bucket became private those links stopped working,
 * and a stored path handed to Coil renders nothing at all.
 *
 * The resolver is the single place that decides what to load.
 */
class PhotoUrlResolverTest {

    private val base = "https://xyz.supabase.co"

    @Test
    fun `P1-09 a stored path becomes an authenticated url`() {
        assertEquals(
            "https://xyz.supabase.co/storage/v1/object/authenticated/request-photos/user-1/req-1/photo.jpg",
            PhotoUrlResolver.resolve("user-1/req-1/photo.jpg", base)
        )
    }

    @Test
    fun `P1-09 a legacy public url is rewritten, never returned as-is`() {
        val legacy = "https://xyz.supabase.co/storage/v1/object/public/request-photos/user-1/req-1/a.jpg"
        val resolved = PhotoUrlResolver.resolve(legacy, base)!!
        assertTrue(
            "the private bucket rejects the public path",
            !resolved.contains("/object/public/")
        )
        assertTrue("the object path must survive", resolved.contains("user-1/req-1/a.jpg"))
        assertTrue(resolved.contains("/object/authenticated/"))
    }

    @Test
    fun `P1-09 local previews are left alone`() {
        val uri = "content://media/external/images/1"
        assertEquals("a local preview must not be rewritten", uri, PhotoUrlResolver.resolve(uri, base))
    }

    @Test
    fun `P1-09 an already authenticated url is not rewritten twice`() {
        val url = "https://xyz.supabase.co/storage/v1/object/authenticated/request-photos/a/b.jpg"
        assertEquals(url, PhotoUrlResolver.resolve(url, base))
    }

    @Test
    fun `P1-09 unusable input yields nothing rather than a broken link`() {
        assertNull(PhotoUrlResolver.resolve(null, base))
        assertNull(PhotoUrlResolver.resolve("  ", base))
        assertNull("a path with no project URL cannot be resolved", PhotoUrlResolver.resolve("a/b.jpg", ""))
    }

    @Test
    fun `P1-09 the uploader no longer hands out a public url`() {
        val source = java.io.File("src/main/java/com/example/data/remote/SupabaseStorage.kt").readText()
        assertTrue(
            "the upload must return the object path, not a public URL",
            !source.contains("/object/public/request-photos/\$objectPath\"")
        )
    }
}
