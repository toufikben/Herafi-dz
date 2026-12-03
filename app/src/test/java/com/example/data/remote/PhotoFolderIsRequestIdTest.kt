package com.example.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A photo is stored under `{uploaderId}/{requestId}/{file}`, and the read policy
 * (016) decides access by resolving that *second* folder to a request. So the
 * folder has to name the request the photo belongs to.
 *
 * `SupabaseStorage.upload(bytes, fileName)` used `UUID.randomUUID()` as the
 * request folder. The photo was therefore stored under an id that matches no
 * request: the customer could still see it (he is the first folder), but the
 * craftsman assigned to the job never could, because the policy found no request
 * with that id. Every photo a customer attached was invisible to the person
 * doing the work — and since 019 the insert would be rejected outright.
 *
 * The request id also has to be known *before* the upload, otherwise there is
 * nothing correct to use as the folder. These tests pin that the dialog creates
 * one id, uploads under it, and hands the same id to the insert.
 */
class PhotoFolderIsRequestIdTest {

    private val storageSource: String by lazy {
        java.io.File("src/main/java/com/example/data/remote/SupabaseStorage.kt").readText()
    }
    private val dialogSource: String by lazy {
        java.io.File("src/main/java/com/example/ui/components/ServiceRequestDialog.kt").readText()
    }
    private val apiSource: String by lazy {
        java.io.File("src/main/java/com/example/data/remote/SupabaseApi.kt").readText()
    }

    @Test
    fun `an upload cannot invent its own request folder`() {
        assertFalse(
            "upload must be told which request the photo belongs to; a random UUID " +
                "files the photo under an id no request has, and the policy then " +
                "resolves the read against nothing",
            storageSource.contains("UUID.randomUUID().toString())")
        )
        assertTrue(
            "the only upload entry point must take requestId",
            storageSource.contains("fun upload(bytes: ByteArray, fileName: String, requestId: String)")
        )
    }

    @Test
    fun `the dialog creates the id before the photos go up`() {
        val uuidIndex = dialogSource.indexOf("UUID.randomUUID().toString()")
        val uploadIndex = dialogSource.indexOf("storage.upload(")
        assertTrue("the dialog must create a request id", uuidIndex > 0)
        assertTrue("the dialog must upload", uploadIndex > 0)
        assertTrue(
            "the id must exist before the upload, otherwise the folder cannot name it",
            uuidIndex < uploadIndex
        )
    }

    @Test
    fun `the upload is given that same id`() {
        val uploadIndex = dialogSource.indexOf("storage.upload(")
        val callEnd = dialogSource.indexOf(')', uploadIndex)
        val call = dialogSource.substring(uploadIndex, callEnd)
        assertTrue(
            "the upload must be passed the request id, got: $call",
            call.contains("requestId")
        )
    }

    @Test
    fun `the row carries the id the photos are filed under`() {
        assertTrue(
            "the insert body must be able to set the row id; a server-generated id " +
                "would leave the photos under a request that does not exist",
            apiSource.contains("data class CreateServiceRequestBody(") &&
                apiSource.substringAfter("data class CreateServiceRequestBody(")
                    .substringBefore(")").contains("val id: String")
        )
    }

    @Test
    fun `the insert sends that id`() {
        val bodyIndex = apiSource.indexOf("data class CreateServiceRequestBody(")
        assertTrue(bodyIndex > 0)
        assertTrue(
            "the caller must populate it",
            java.io.File("src/main/java/com/example/data/ServiceRequestRepository.kt")
                .readText().contains("id = localRequest.id")
        )
    }

    @Test
    fun `the first folder stays the uploader`() {
        assertTrue(
            "the storage policy reads the first folder as the uploader",
            storageSource.contains("\"\${userId()}/\$requestId/\$fileName\"")
        )
    }

    @Test
    fun `the folder shape matches what the server guard expects`() {
        // 019 validates `{uploader}/{request}/{file}` by splitting on '/'. If the
        // client ever stopped emitting three segments the guard would stop
        // matching and photos would be silently refused.
        //
        // The needle has to escape the `$` exactly like the source does, otherwise
        // Kotlin tries to interpolate `requestId` here and the test file does not
        // compile at all.
        val line = storageSource.lines()
            .first { it.contains("\$requestId") && it.contains("\$fileName") }
        assertEquals(
            "objectPath must emit exactly three segments, got: $line",
            2,
            line.count { it == '/' }
        )
    }
}
