package com.example.data.model

/**
 * How the craftsman list is ordered.
 *
 * Ordering by a daily rate was removed together with the price itself: the
 * platform does not quote, so ordering by a rate it cannot honour let a stale
 * or invented number decide who a customer saw first.
 */
enum class SortOption {
    HIGHEST_RATED,
    MOST_REVIEWS,
    NEAREST
}
