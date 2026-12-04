package com.example.data.remote

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Parses the ISO-8601 timestamps Supabase returns.
 *
 * The previous parsers used `SimpleDateFormat` with a fixed `.SSS` pattern and a
 * small list of shapes. That silently misreads every real value:
 *
 *   - PostgreSQL returns six fractional digits (`2026-12-04T14:23:25.307081+00:00`),
 *     and `SimpleDateFormat` does not treat `SSS` as "at most three digits" — it
 *     reads `307081` as a millisecond field, i.e. 307.081 seconds. Every request
 *     and review timestamp therefore landed up to ~16 minutes in the future,
 *     which shifted the visible ordering and the 7-day blind-review window.
 *   - A value with no fractional part at all (`2026-12-01T09:00:00+00:00`) matched
 *     no pattern and fell back to `System.currentTimeMillis()`, so the server's
 *     creation time was replaced by "now" on every refresh.
 *
 * The shape is normalised here before parsing: the fraction is truncated to three
 * digits, a missing fraction becomes `.000`, and the offset is rewritten as
 * `+HH:MM`. One explicit pattern then parses the result.
 */
object IsoTimestamp {

    private val fraction = Regex("""\.(\d+)""")
    private val offsetWithColon = Regex("""([+-]\d{2}):(\d{2})$""")
    private val offsetNoColon = Regex("""([+-]\d{2})(\d{2})$""")
    private val offsetHoursOnly = Regex("""([+-]\d{2})$""")
    private val pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSXXX"

    fun parse(value: String?): Long? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        // A trailing `Z` is UTC; the formatter below wants a numeric offset.
        var body = raw
        var offset = "+00:00"
        if (body.endsWith("Z", ignoreCase = true)) {
            body = body.dropLast(1)
        } else {
            val match = offsetWithColon.find(body)
                ?: offsetNoColon.find(body)
                ?: offsetHoursOnly.find(body)
            if (match != null) {
                val sign = if (match.groupValues[1].startsWith("-")) "-" else "+"
                val hours = match.groupValues[1].removePrefix("+").removePrefix("-").take(2)
                val minutes = match.groupValues.getOrNull(2)?.takeIf { it.length == 2 } ?: "00"
                offset = "$sign$hours:$minutes"
                body = body.substring(0, match.range.first)
            }
        }

        // Exactly three fractional digits, or `.000` when there is no fraction.
        val fractionMatch = fraction.find(body)
        val normalized = if (fractionMatch != null) {
            val digits = fractionMatch.groupValues[1].padEnd(3, '0').take(3)
            body.substring(0, fractionMatch.range.first) + ".$digits"
        } else {
            "$body.000"
        }

        return runCatching {
            SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
                isLenient = false
            }.parse("$normalized$offset")?.time
        }.getOrNull()
    }
}
