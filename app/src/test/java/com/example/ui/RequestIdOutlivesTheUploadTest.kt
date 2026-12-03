package com.example.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The request id has to exist on every path that submits a request.
 *
 * #24 moved the id inside the `try` block, next to the upload. The `catch`
 * branch — which runs when the upload fails and the request is still submitted
 * without photos — then referenced `requestId` out of scope and the module
 * stopped compiling. That is worse than a wrong folder: the whole app could not
 * be built.
 *
 * The rule this test pins is the one the compiler would state if the block
 * nesting were visible from the outside: the id is declared before `try`, so
 * both the success and the offline path report the same value.
 */
class RequestIdOutlivesTheUploadTest {

    private val dialog: String by lazy {
        java.io.File("src/main/java/com/example/ui/components/ServiceRequestDialog.kt").readText()
    }

    private fun bodyOfSubmitRequest(): String {
        val start = dialog.indexOf("fun submitRequest()")
        assertTrue("submitRequest must exist", start > 0)
        // The function ends where the composable's AlertDialog begins.
        val end = dialog.indexOf("AlertDialog(", start)
        assertTrue("submitRequest must be followed by the dialog body", end > start)
        return dialog.substring(start, end)
    }

    @Test
    fun `the request id is declared before the try block`() {
        val body = bodyOfSubmitRequest()
        val idIndex = body.indexOf("val requestId = UUID.randomUUID()")
        val tryIndex = body.indexOf("try {")
        assertTrue("the request id must be generated in submitRequest", idIndex > 0)
        assertTrue("submitRequest must wrap the upload in try/catch", tryIndex > 0)
        assertTrue(
            "the request id must be created before `try {`: the catch branch " +
                "submits the request without photos and reports the same id",
            idIndex < tryIndex
        )
    }

    @Test
    fun `both submit paths report the id`() {
        val body = bodyOfSubmitRequest()
        // onSubmit(requestId, ...) is called on the success path and again in the
        // catch block; a single call means one path lost its identity.
        val calls = Regex("onSubmit\\(\\s*\\n\\s*requestId,").findAll(body).count()
        assertTrue(
            "expected the id to be passed on both the upload and the offline path, " +
                "found $calls call(s)",
            calls >= 2
        )
    }
}
