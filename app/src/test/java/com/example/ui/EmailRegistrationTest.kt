package com.example.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Email sign-up must not depend on the project's mailer.
 *
 * The project runs with `mailer_autoconfirm = false` and no custom SMTP, so
 * `POST /auth/v1/signup` made GoTrue send a confirmation email through the
 * built-in sender: it only reaches project team addresses and is rate limited
 * (HTTP 429 `over_email_send_rate_limit`). The app's own sign-up screen only
 * offered phone OTP, whose SMS provider is not configured either, so a new
 * user could not register at all.
 *
 * Sign-up now creates the account through `register_email_account` (the same
 * `auth.users` row GoTrue would write, with a confirmed email and a bcrypt
 * password) and then signs in with the password grant. These tests pin the
 * chain, because a screen that renders fields but never calls the repository
 * would look complete and do nothing.
 */
class EmailRegistrationTest {

    private fun source(relative: String): String {
        val candidates = listOf(
            java.io.File("src/main/java/$relative"),
            java.io.File("../app/src/main/java/$relative"),
            java.io.File("app/src/main/java/$relative")
        )
        return candidates.first { it.exists() }.readText().replace("\r\n", "\n")
    }

    private fun repositoryRegisterBody(): String {
        val repo = source("com/example/data/UserRepository.kt")
        val start = repo.indexOf("suspend fun registerUser(")
        assertTrue("registerUser must exist", start > 0)
        val end = repo.indexOf("suspend fun loginUser(", start)
        assertTrue("could not bound registerUser", end > start)
        return repo.substring(start, end)
    }

    @Test
    fun `registration calls the rpc and then signs in`() {
        val body = repositoryRegisterBody()
        assertTrue(
            "the RPC is what works without SMTP",
            body.contains("registerEmailAccount(")
        )
        assertTrue(
            "the RPC returns 200 with ok=false; the app must inspect it",
            body.contains("if (!result.ok)")
        )
        assertTrue(
            "the account needs a real session; signing in is the step that also " +
                "reads the server-side role",
            body.contains("return loginUser(trimmedEmail, password)")
        )
    }

    @Test
    fun `registration no longer depends on the confirmation email`() {
        val body = repositoryRegisterBody()
        assertFalse(
            "GoTrue sign-up waits for an SMTP send that cannot succeed here",
            body.contains("authApi.signUp(")
        )
        assertFalse(
            "EmailConfirmationRequired means the user is stuck without a session",
            body.contains("AuthResult.EmailConfirmationRequired(")
        )
    }

    @Test
    fun `the dialog offers email registration with confirmation`() {
        val dialog = source("com/example/ui/components/AuthDialog.kt")
        assertTrue(
            "registration must default to the method that works without providers",
            dialog.contains("var registerByEmail by remember { mutableStateOf(true) }")
        )
        assertTrue(
            "the password must be typed twice to catch a typo the server cannot see",
            dialog.contains("\"auth_confirm_password_input\"")
        )
        assertTrue(dialog.contains("onRegisterClient("))
        assertTrue(dialog.contains("onRegisterCraftsman("))
        assertTrue(
            "a mismatch must be rejected before the network call",
            dialog.contains("\"error_password_mismatch\"")
        )
    }

    @Test
    fun `the screen wires both registration callbacks`() {
        val home = source("com/example/ui/screens/HomeScreen.kt")
        assertTrue(
            "a default no-op callback is exactly how the old registration silently did nothing",
            home.contains("onRegisterClient = { fullName, email, password, phone, wilayaCode, onError ->")
        )
        assertTrue(home.contains("viewModel.registerUser("))
        assertTrue(
            home.contains("onRegisterCraftsman = { fullName, email, password, categoryKey")
        )
        assertTrue(home.contains("viewModel.registerCraftsmanUser("))
    }

    @Test
    fun `the migration defines the rpc with the documented result shape`() {
        val sql = java.io.File("supabase/migrations/025_email_signup.sql").let { direct ->
            val candidates = listOf(
                direct,
                java.io.File("../supabase/migrations/025_email_signup.sql"),
                java.io.File("app/../supabase/migrations/025_email_signup.sql")
            )
            candidates.first { it.exists() }.readText().lowercase()
        }
        assertTrue(sql.contains("create or replace function public.register_email_account"))
        assertTrue(
            "an unauthenticated caller must be able to sign up",
            sql.contains("grant execute on function public.register_email_account")
        )
        assertTrue(
            "the password must be bcrypt so GoTrue can verify it",
            sql.contains("crypt(v_password, gen_salt('bf', 10))")
        )
        assertTrue(
            "the email must be confirmed, or GoTrue refuses the password grant",
            sql.contains("email_confirmed_at")
        )
        assertTrue(sql.contains("'email_taken'"))
        assertTrue(sql.contains("'weak_password'"))
    }

    @Test
    fun `the duplicate-email message matches auto-confirmed accounts`() {
        val loc = source("com/example/ui/Localization.kt")
        val start = loc.indexOf("\"error_password_mismatch\" ->")
        assertTrue("the mismatch message must be translated", start > 0)
        val duplicate = loc.indexOf("\"error_email_already_registered\" ->", start)
        assertTrue(duplicate > start)
        val block = loc.substring(duplicate, loc.indexOf("\"error_user_not_found\"", duplicate))
        assertFalse(
            "there is no confirmation email to open on this project",
            block.contains("أكّد البريد من الرسالة")
        )
    }
}
