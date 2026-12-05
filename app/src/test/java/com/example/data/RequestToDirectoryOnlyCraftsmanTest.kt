package com.example.data

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A request to a directory-only craftsman must not be sent into the void.
 *
 * The "Add worker" tab creates a local row (`worker_<uuid>`, `isUserCreated`)
 * that exists only on this device — there is no server account behind it.
 * `createRequest()` still offered it the full request flow:
 *
 *     craftsman_id = localRequest.craftsmanId.toRemoteCraftsmanId()
 *
 * and `toRemoteCraftsmanId()` maps `worker_<uuid>` to null (it is neither
 * `remote_` nor a uuid). The server accepts a null `craftsman_id`, so the row
 * was created as an unassigned open request that no craftsman ever sees. The
 * next customer refresh then rewrote the local row from the server, replacing
 * the craftsman link with that null — the customer was left with a request that
 * names nobody, and the work was never deliverable.
 *
 * The honest outcome is a refusal with a clear reason. The detail sheet already
 * offers the phone and WhatsApp of that worker, which is how a directory-only
 * entry is meant to be contacted.
 */
class RequestToDirectoryOnlyCraftsmanTest {

    private val repo: String by lazy {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/data/ServiceRequestRepository.kt"),
            java.io.File("../app/src/main/java/com/example/data/ServiceRequestRepository.kt"),
            java.io.File("app/src/main/java/com/example/data/ServiceRequestRepository.kt")
        )
        candidates.first { it.exists() }.readText()
    }

    private fun createBody(): String {
        val start = repo.indexOf("suspend fun createRequest(")
        assertTrue("createRequest must exist", start > 0)
        val end = repo.indexOf("companion object", start)
        assertTrue("could not bound createRequest", end > start)
        return repo.substring(start, end)
    }

    @Test
    fun `a craftsman with no server identity is refused`() {
        val body = createBody()
        assertTrue(
            "a `worker_` row has no server account, so the request can never be delivered; " +
                "it must be refused before a row is written",
            body.contains("craftsman_not_registered")
        )
    }

    @Test
    fun `the refusal happens before the local row is written`() {
        val body = createBody()
        val guard = body.indexOf("craftsman_not_registered")
        val insert = body.indexOf("dao.insert(")
        assertTrue("both halves must be present", guard > 0 && insert > 0)
        assertTrue(
            "writing the row first would leave a local request that names a craftsman " +
                "the server never received",
            guard < insert
        )
    }

    @Test
    fun `a normal remote craftsman is still accepted`() {
        val body = createBody()
        assertTrue(
            "the guard must not reject the ordinary `remote_<uuid>` path",
            body.contains("toRemoteCraftsmanId()")
        )
    }

    @Test
    fun `the caller tells the user why`() {
        val vm = java.io.File("src/main/java/com/example/ui/MainViewModel.kt").let { f ->
            listOf(f, java.io.File("../app/src/main/java/com/example/ui/MainViewModel.kt"))
                .first { it.exists() }
                .readText()
        }
        val start = vm.indexOf("fun submitServiceRequest(")
        assertTrue("submitServiceRequest must exist", start > 0)
        val end = vm.indexOf("fun ", start + 10)
        val body = vm.substring(start, if (end < 0) vm.length else end)
        assertTrue(
            "the failure must reach the user as a translated message, not a silent close",
            body.contains("\"craftsman_not_registered\" ->")
        )
    }
}
