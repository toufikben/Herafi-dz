package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings > "request notifications" and "refresh interval" were persisted and
 * rendered, but the live-update loop hard-coded `delay(30_000L)` and always
 * raised a notification. Turning the switch off changed nothing, and choosing a
 * 5-minute interval still polled every 30 seconds — a switch that does nothing
 * is worse than no switch.
 *
 * The decision is extracted into a pure function so the behaviour is testable
 * without a device: which delay to wait, and whether to notify.
 */
class NotificationSettingsTest {

    @Test
    fun `P2-25 a disabled switch suppresses the notification`() {
        assertFalse(
            "the notification switch must actually suppress the notification",
            NotificationPolicy.shouldNotify(enabled = false, hasChange = true)
        )
        assertTrue(
            "an enabled switch still notifies on a change",
            NotificationPolicy.shouldNotify(enabled = true, hasChange = true)
        )
    }

    @Test
    fun `P2-25 there is no notification without a change`() {
        assertFalse(NotificationPolicy.shouldNotify(enabled = true, hasChange = false))
    }

    @Test
    fun `P2-25 the chosen interval is the one used to poll`() {
        assertEquals(
            "a 30 second setting must poll every 30 seconds",
            30_000L,
            NotificationPolicy.pollDelayMillis(30)
        )
        assertEquals(
            "a 300 second setting must not silently fall back to 30 seconds",
            300_000L,
            NotificationPolicy.pollDelayMillis(300)
        )
    }

    @Test
    fun `P2-25 an unusable interval falls back to a sane delay`() {
        // A zero or negative delay would spin the loop; an absurd value would
        // freeze it. Both are clamped instead of trusted.
        assertEquals(30_000L, NotificationPolicy.pollDelayMillis(0))
        assertEquals(30_000L, NotificationPolicy.pollDelayMillis(-5))
        assertTrue(
            "an oversized interval is clamped",
            NotificationPolicy.pollDelayMillis(999_999) <= NotificationPolicy.MAX_DELAY_MILLIS
        )
    }

    @Test
    fun `P2-25 the live loop uses the policy instead of a hard-coded delay`() {
        val source = java.io.File("src/main/java/com/example/ui/MainViewModel.kt").readText()
        val start = source.indexOf("fun startLiveRequestUpdates()")
        assertTrue("startLiveRequestUpdates must exist", start > 0)
        val body = source.substring(start, start + 4000)
        assertFalse(
            "a hard-coded delay ignores the refresh-interval setting",
            body.contains("delay(30_000L)")
        )
        assertTrue(
            "the loop must ask the policy how long to wait",
            body.contains("NotificationPolicy.pollDelayMillis")
        )
        assertTrue(
            "the loop must respect the notification switch",
            body.contains("NotificationPolicy.shouldNotify")
        )
    }
}
