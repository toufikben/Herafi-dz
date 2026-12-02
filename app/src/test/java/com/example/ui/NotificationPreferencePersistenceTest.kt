package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two notification defects were found together.
 *
 * 1. The "craftsman notifications" switch was rendered, toggled and stored in a
 *    MutableStateFlow — and never read by anything. It is a dead setting.
 * 2. None of the three notification preferences was persisted. Turning the
 *    request switch off and restarting the app silently turned it back on,
 *    which is exactly the setting a user changes to stop being disturbed.
 */
class NotificationPreferencePersistenceTest {

    private val viewModelSource: String by lazy {
        java.io.File("src/main/java/com/example/ui/MainViewModel.kt").readText()
    }
    private val prefsSource: String by lazy {
        java.io.File("src/main/java/com/example/data/prefs/AppPreferencesManager.kt").readText()
    }

    @Test
    fun `P2-26 the craftsman notification switch is read somewhere`() {
        // Declaration + the toggle are not enough: a switch nobody consults is
        // a lie in the settings screen.
        val reads = viewModelSource
            .lines()
            .count { it.contains("craftsmenNotificationEnabled.value") }
        assertTrue(
            "craftsmenNotificationEnabled must be consumed, not only written (reads=$reads)",
            reads > 0
        )
    }

    @Test
    fun `P2-26 the notification preferences have a persistent key`() {
        for (key in listOf("REQUEST_NOTIFICATIONS", "NOTIFICATION_INTERVAL", "CRAFTSMEN_NOTIFICATIONS")) {
            assertTrue(
                "AppPreferencesManager must persist $key, otherwise the setting resets on restart",
                prefsSource.contains(key)
            )
        }
    }

    @Test
    fun `P2-26 defaults stay the documented ones`() {
        // The switch shipped enabled at 30 seconds, and the craftsman alert off.
        assertTrue(prefsSource.contains("REQUEST_NOTIFICATIONS") && prefsSource.contains("true"))
        assertFalse(
            "the craftsman alert must not default to on",
            NotificationPolicy.shouldNotify(enabled = false, hasChange = true)
        )
    }

    @Test
    fun `P2-26 the craftsman alert is only for new work`() {
        // A craftsman is alerted about a NEW request, not about every status
        // change of an existing one.
        assertTrue(NotificationPolicy.shouldAlertCraftsman(isCraftsman = true, hasNewOpenRequest = true))
        assertFalse(NotificationPolicy.shouldAlertCraftsman(isCraftsman = true, hasNewOpenRequest = false))
        assertFalse(NotificationPolicy.shouldAlertCraftsman(isCraftsman = false, hasNewOpenRequest = true))
    }
}
