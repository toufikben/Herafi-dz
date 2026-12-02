package com.example.ui

/**
 * The user's notification preferences, as pure decisions.
 *
 * Settings exposed a "request notifications" switch and a refresh-interval
 * picker. Both were persisted and drawn, but the polling loop hard-coded a 30
 * second delay and always raised a notification, so neither setting did
 * anything. Keeping the arithmetic here makes the behaviour testable and leaves
 * the ViewModel with nothing to get wrong.
 */
object NotificationPolicy {

    /** Used when the stored value is unusable. Matches the previous behaviour. */
    const val DEFAULT_DELAY_MILLIS = 30_000L

    /** Polling faster than once a minute would only drain the battery. */
    const val MIN_DELAY_MILLIS = 15_000L

    /** An hour is the slowest interval that is still a background refresh. */
    const val MAX_DELAY_MILLIS = 3_600_000L

    fun pollDelayMillis(intervalSeconds: Int): Long {
        if (intervalSeconds <= 0) return DEFAULT_DELAY_MILLIS
        val millis = intervalSeconds.toLong() * 1_000L
        return millis.coerceIn(MIN_DELAY_MILLIS, MAX_DELAY_MILLIS)
    }

    fun shouldNotify(enabled: Boolean, hasChange: Boolean): Boolean = enabled && hasChange

    /**
     * A craftsman is alerted about new work, not about every status change of a
     * request he already knows. The switch used to be rendered and never read.
     */
    fun shouldAlertCraftsman(isCraftsman: Boolean, hasNewOpenRequest: Boolean): Boolean =
        isCraftsman && hasNewOpenRequest
}
