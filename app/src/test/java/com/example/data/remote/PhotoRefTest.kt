package com.example.data.remote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A stored photo reference is either already on the server or still a local
 * file waiting to be uploaded — and since 016 the two are no longer separable by
 * an `http` prefix.
 *
 * `SupabaseStorage.upload` used to return a public URL. When the bucket became
 * private (016) it started returning the object path
 * (`{userId}/{requestId}/{file}.jpg`) instead, because a public URL would 400.
 * `createRequest` still classified with:
 *
 *     imageUrls.filter { it.startsWith("http") }      // "already uploaded"
 *     imageUrls.filter { !it.startsWith("http") }     // "pending local file"
 *
 * so every successfully uploaded photo fell into the pending bucket: the row
 * went to the server with an empty `image_urls`, and the retry pass then tried
 * to re-upload a "local file" named `{userId}/{requestId}/photo.jpg`, which does
 * not exist on disk. Photos silently disappeared from every request.
 */
class PhotoRefTest {

    private val objectPath = "3f2a-u1/9b7c-r1/photo.jpg"
    private val publicUrl =
        "https://example.supabase.co/storage/v1/object/public/request-photos/u1/r1/a.jpg"
    private val authenticatedUrl =
        "https://example.supabase.co/storage/v1/object/authenticated/request-photos/u1/r1/a.jpg"
    private val absoluteUnixPath = "/data/user/0/com.example/cache/herafi-photo-pending/a.jpg"
    private val absoluteWindowsPath = "C:\\cache\\herafi-photo-pending\\abc_photo.jpg"
    private val contentUri = "content://media/external/images/media/1234"
    private val fileUri = "file:///data/user/0/com.example/cache/p.jpg"

    @Test
    fun `a stored object path is remote, not a pending file`() {
        assertTrue(
            "an object path returned by upload() is already on the server",
            PhotoRef.isRemote(objectPath)
        )
    }

    @Test
    fun `both url shapes are remote`() {
        assertTrue(PhotoRef.isRemote(publicUrl))
        assertTrue(PhotoRef.isRemote(authenticatedUrl))
    }

    @Test
    fun `local references are not remote`() {
        assertFalse(PhotoRef.isRemote(absoluteUnixPath))
        assertFalse(PhotoRef.isRemote(absoluteWindowsPath))
        assertFalse(PhotoRef.isRemote(contentUri))
        assertFalse(PhotoRef.isRemote(fileUri))
    }

    @Test
    fun `the two sets partition a mixed list`() {
        val refs = listOf(objectPath, publicUrl, absoluteUnixPath, contentUri, absoluteWindowsPath)
        val remote = refs.filter { PhotoRef.isRemote(it) }
        val local = refs.filterNot { PhotoRef.isRemote(it) }
        assertTrue("remote side must keep the uploaded refs", remote.contains(objectPath))
        assertTrue(remote.contains(publicUrl))
        assertTrue("local side must keep the retry refs", local.contains(absoluteUnixPath))
        assertTrue(local.contains(contentUri))
        assertTrue(local.contains(absoluteWindowsPath))
        assertTrue("nothing may be lost", remote.size + local.size == refs.size)
    }

    @Test
    fun `blank is neither`() {
        assertFalse(PhotoRef.isRemote(""))
        assertFalse(PhotoRef.isRemote("   "))
    }
}
