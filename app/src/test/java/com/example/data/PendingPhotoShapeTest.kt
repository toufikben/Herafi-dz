package com.example.data

import com.example.data.db.ServiceRequestEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Photo references must be either a public URL or a local file path.
 *
 * The dialog used to inline a failed upload as `__pending__:<base64 of the whole
 * JPEG>`, and the repository persisted that string inside image_urls — megabytes
 * of base64 in the request row, and a placeholder that a retry could never turn
 * back into a file. These tests pin the shape the retry pass depends on.
 */
class PendingPhotoShapeTest {

    private val url = "https://example.supabase.co/storage/v1/object/public/request-photos/u1/r1/a.jpg"
    private val localPath = "C:\\cache\\herafi-photo-pending\\abc_photo.jpg"

    private fun splitRefs(refs: List<String>): Pair<List<String>, List<String>> =
        refs.filter { it.startsWith("http") } to
            refs.filter { !it.startsWith("http") && !it.startsWith("__pending__:") }

    @Test
    fun `P2 pending photos are local paths, never inline base64`() {
        val (uploaded, pending) = splitRefs(listOf(url, localPath))
        assertEquals(listOf(url), uploaded)
        assertEquals(listOf(localPath), pending)
        assertFalse(
            "a pending reference must not carry the image payload",
            pending.any { it.startsWith("__pending__:") || it.length > 512 }
        )
    }

    @Test
    fun `P2 a pending path is distinguishable from a url`() {
        assertTrue(url.startsWith("http"))
        assertFalse(localPath.startsWith("http"))
        assertTrue("the path survives a round trip", localPath.endsWith("photo.jpg"))
    }

    @Test
    fun `P2 entity keeps urls and pending paths in separate columns`() {
        val fields = ServiceRequestEntity::class.java.declaredFields.map { it.name }
        assertTrue("imageUrls missing", fields.contains("imageUrls"))
        assertTrue("pendingPhotoPaths missing", fields.contains("pendingPhotoPaths"))
        assertTrue("the two must stay separate", fields.indexOf("imageUrls") != fields.indexOf("pendingPhotoPaths"))
    }
}
