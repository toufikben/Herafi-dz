package com.example.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Signing in with an email and a password must exist in the UI.
 *
 * Registration asks for an email and a password, and `UserRepository.loginUser`
 * has always supported the pair — but the auth dialog only ever offered phone
 * OTP. `loginUser` had no caller in the UI at all. Two consequences:
 *
 *   - an account created with an email address could not sign in again;
 *   - phone OTP needs an SMS provider. With it unset, `POST /auth/v1/otp` fails,
 *     so no OTP arrives and nobody can get past the dialog.
 *
 * The dialog now has a login-method toggle: phone (OTP) or email (password).
 * This pins the wiring end to end — field, callback, ViewModel call — because a
 * screen that renders the fields but never calls `onLogin` would look complete
 * and do nothing.
 */
class EmailLoginPathTest {

    private fun source(relative: String): String {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/ui/$relative"),
            java.io.File("../app/src/main/java/com/example/ui/$relative"),
            java.io.File("app/src/main/java/com/example/ui/$relative")
        )
        return candidates.first { it.exists() }.readText()
    }

    private fun sourceRaw(relative: String): String {
        val candidates = listOf(
            java.io.File("src/main/java/$relative"),
            java.io.File("../app/src/main/java/$relative"),
            java.io.File("app/src/main/java/$relative")
        )
        return candidates.first { it.exists() }.readText()
    }

    @Test
    fun `the dialog renders email and password fields`() {
        val dialog = source("components/AuthDialog.kt")
        assertTrue(
            "without an email input there is nothing to sign in with",
            dialog.contains("\"auth_email_input\"")
        )
        assertTrue(
            "without a password input there is nothing to sign in with",
            dialog.contains("\"auth_password_input\"")
        )
    }

    @Test
    fun `the submit button calls onLogin for the email method`() {
        val dialog = source("components/AuthDialog.kt")
        assertTrue(
            "the dialog must accept an onLogin callback",
            dialog.contains("onLogin: (email: String, password: String, onResult: (String?) -> Unit) -> Unit")
        )
        val start = dialog.indexOf("// ACTION SUBMIT BUTTON")
        assertTrue("the submit button must exist", start > 0)
        val end = dialog.indexOf("Text(", start)
        val onClick = dialog.substring(start, end)
        assertTrue(
            "the email branch must actually call onLogin; rendering the fields alone is a dead end",
            onClick.contains("onLogin(email.trim(), password)")
        )
    }

    @Test
    fun `the phone path is still available`() {
        val dialog = source("components/AuthDialog.kt")
        assertTrue(
            "removing the OTP path would break phone accounts that have no password",
            dialog.contains("onRequestOtp(phone")
        )
        assertTrue(
            "the method toggle must offer both choices",
            dialog.contains("\"login_method_phone\"") && dialog.contains("\"login_method_email\"")
        )
    }

    @Test
    fun `the screen wires the dialog to the view model`() {
        val home = source("screens/HomeScreen.kt")
        assertTrue(
            "an unwired callback is the exact shape of this bug",
            home.contains("onLogin = { email, password, onResult ->")
        )
        assertTrue(
            "the screen must call the ViewModel entry point",
            home.contains("viewModel.loginUser(email, password, onResult = onResult)")
        )
    }

    @Test
    fun `both new keys are translated`() {
        val loc = sourceRaw("com/example/ui/Localization.kt")
        for (key in listOf("login_method_phone", "login_method_email")) {
            assertTrue("missing translation key $key", loc.contains("\"$key\" ->"))
        }
    }
}
