package com.example.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The request dialog's photos must reach `createRequest` in the same call.
 *
 * The screen used to submit in two steps:
 *
 *     viewModel.submitServiceRequest(categoryKey, wilayaCode, commune, description)
 *     viewModel.updateDialogImageUrls(imageUrls)
 *
 * `submitServiceRequest` read `dialogImageUrls.value` synchronously and cleared
 * it, and only then launched the coroutine. Because the screen set the URLs on
 * the *next* line, the value read was always the empty list that
 * `openServiceRequestDialog()` had just installed — so every request was created
 * with no photos at all, and the photos the user picked were discarded.
 */
class RequestPhotosReachSubmitTest {

    private val viewModel: String by lazy {
        java.io.File("src/main/java/com/example/ui/MainViewModel.kt").readText()
    }
    private val homeScreen: String by lazy {
        java.io.File("src/main/java/com/example/ui/screens/HomeScreen.kt").readText()
    }

    @Test
    fun `submitServiceRequest takes the photos as a parameter`() {
        val start = viewModel.indexOf("fun submitServiceRequest(")
        assertTrue("submitServiceRequest must exist", start > 0)
        val end = viewModel.indexOf("fun openAuthDialog", start)
        val signature = viewModel.substring(start, end)
        assertTrue(
            "the photos must arrive with the submit call; reading them from a " +
                "mutable field races the caller that sets them a line later",
            signature.contains("imageUrls: List<String>")
        )
    }

    @Test
    fun `submitServiceRequest no longer sources its photos from the dialog field`() {
        val start = viewModel.indexOf("fun submitServiceRequest(")
        val end = viewModel.indexOf("fun openAuthDialog", start)
        val body = viewModel.substring(start, end)
        assertTrue(
            "the request must not read its photos out of dialogImageUrls, which is " +
                "empty at submit time because openServiceRequestDialog cleared it",
            !body.contains("val imageUrls = dialogImageUrls.value") &&
                !body.contains("imageUrls = dialogImageUrls.value")
        )
        assertTrue(
            "the photos must be the parameter the caller passed",
            body.contains("imageUrls = imageUrls")
        )
    }

    @Test
    fun `the screen passes the photos into the submit call`() {
        val start = homeScreen.indexOf("ServiceRequestDialog(")
        assertTrue("the dialog must be hosted", start > 0)
        val submitIndex = homeScreen.indexOf("submitServiceRequest(", start)
        assertTrue("the submit call must exist", submitIndex > 0)
        // The call spans several lines; take a generous window and stop at the
        // closing parenthesis that follows the last argument.
        val call = homeScreen.substring(submitIndex, minOf(homeScreen.length, submitIndex + 400))
        assertTrue(
            "imageUrls must be an argument of submitServiceRequest, not a follow-up " +
                "call that lands after the request was already created",
            call.substringBefore("\n                            )").contains("imageUrls")
        )
    }
}
