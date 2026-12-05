package com.example.ui

import com.example.data.model.AppLanguage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The account line showed the display name where the email belonged.
 *
 * `accountInfoLine` is built with two placeholders and then filled:
 *
 *     "Nom : %s - E-mail : %s".replace("%s", name).replace("%s", email)
 *
 * `String.replace(oldValue, newValue)` replaces **every** occurrence, so the
 * first call filled both slots with the name and the second had nothing left to
 * fill. The settings dialog therefore read
 *
 *     الاسم: أمين العميل — البريد: أمين العميل
 *
 * for an account whose email is `client1@herafi.test`. The user could not see
 * which address he was signed in with — the one thing the line exists for.
 */
class AccountInfoLineTest {

    private val name = "أمين العميل"
    private val email = "client1@herafi.test"

    @Test
    fun `the email is shown where the email belongs`() {
        for (language in AppLanguage.entries) {
            val line = Localization.accountInfoLine(language, name, email)
            assertTrue("$language dropped the email: $line", line.contains(email))
            assertTrue("$language dropped the name: $line", line.contains(name))
        }
    }

    @Test
    fun `the name does not leak into the email slot`() {
        val line = Localization.accountInfoLine(AppLanguage.AR, name, email)
        assertFalse(
            "the name must appear once, not twice: $line",
            Regex(Regex.escape(name)).findAll(line).count() > 1
        )
    }

    @Test
    fun `no placeholder survives`() {
        for (language in AppLanguage.entries) {
            val line = Localization.accountInfoLine(language, name, email)
            assertFalse("$language left a raw placeholder: $line", line.contains("%s"))
        }
    }
}
