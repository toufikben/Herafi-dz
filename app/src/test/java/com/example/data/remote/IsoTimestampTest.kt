package com.example.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/**
 * Every server timestamp was read wrong.
 *
 * `parseIsoTimestamp` and `parseTimestamp` used `SimpleDateFormat` with a fixed
 * `.SSS` pattern. `S` is a millisecond field, not "up to three digits", so the
 * six-digit fraction PostgreSQL actually returns was read as milliseconds:
 *
 *     "2026-12-04T14:23:25.307081+00:00"
 *
 * became 14:28:32.081 instead of 14:23:25.307 — 307 seconds of drift per value.
 * Every request and review `created_at` was therefore shifted forward by up to
 * ~17 minutes, which reordered the request list and moved the 7-day blind
 * review window. A value with no fraction matched no pattern at all and was
 * replaced by `System.currentTimeMillis()`.
 *
 * The expected values below are computed with `java.time`, independently of the
 * formatter under test.
 */
class IsoTimestampTest {

    @Test
    fun `a six-digit fraction is not read as milliseconds`() {
        val parsed = IsoTimestamp.parse("2026-12-04T14:23:25.307081+00:00")
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-12-04T14:23:25.307Z").toEpochMilli(), parsed)
    }

    @Test
    fun `a value without a fraction still parses`() {
        val parsed = IsoTimestamp.parse("2026-12-01T09:00:00+00:00")
        assertNotNull("a fractionless timestamp matched no pattern and fell back to now()", parsed)
        assertEquals(Instant.parse("2026-12-01T09:00:00Z").toEpochMilli(), parsed)
    }

    @Test
    fun `a value without a fraction and a Z still parses`() {
        assertEquals(
            Instant.parse("2026-12-01T09:00:00Z").toEpochMilli(),
            IsoTimestamp.parse("2026-12-01T09:00:00Z")
        )
    }

    @Test
    fun `a three-digit fraction and an offset are honoured`() {
        assertEquals(
            Instant.parse("2026-09-07T10:15:30.123Z").toEpochMilli(),
            IsoTimestamp.parse("2026-09-07T12:15:30.123+02:00")
        )
    }

    @Test
    fun `a compact offset is honoured`() {
        assertEquals(
            Instant.parse("2026-09-07T10:15:30Z").toEpochMilli(),
            IsoTimestamp.parse("2026-09-07T11:15:30+0100")
        )
    }

    @Test
    fun `a negative offset is honoured`() {
        assertEquals(
            Instant.parse("2026-09-07T15:15:30Z").toEpochMilli(),
            IsoTimestamp.parse("2026-09-07T10:15:30.000-05:00")
        )
    }

    @Test
    fun `nonsense is rejected rather than guessed`() {
        assertNull(IsoTimestamp.parse("not-a-date"))
        assertNull(IsoTimestamp.parse(""))
        assertNull(IsoTimestamp.parse(null))
    }

    @Test
    fun `the request list keeps descending order under a real payload`() {
        // Two timestamps 40 seconds apart must stay 40 seconds apart. Under the
        // old parser the second one (with a wider fraction) jumped ahead.
        val a = IsoTimestamp.parse("2026-12-04T14:23:25.307081+00:00")!!
        val b = IsoTimestamp.parse("2026-12-04T14:24:05.100000+00:00")!!
        assertEquals(40_000L - 207L, b - a)
    }
}
