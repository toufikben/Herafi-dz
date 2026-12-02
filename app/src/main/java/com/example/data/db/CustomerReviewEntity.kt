package com.example.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A craftsman's review of a customer (the reverse direction of [ReviewEntity]).
 *
 * Only reviews tied to a completed request are verified. The row is stored locally
 * first so a failed upload can be retried instead of losing the user's input.
 */
@Entity(
    tableName = "customer_reviews",
    indices = [Index(value = ["requestId", "reviewerId"], unique = true)]
)
data class CustomerReviewEntity(
    @PrimaryKey val id: String,
    val requestId: String,
    val customerId: String,
    val craftsmanId: String,
    val reviewerId: String,
    val scoreTen: Double,
    val clarity: Double? = null,
    val punctuality: Double? = null,
    val paymentReliability: Double? = null,
    val respect: Double? = null,
    val comment: String = "",
    val tagsCsv: String = "",
    // Verification is granted by the server (review_request_guard) once it sees a
    // completed request; a locally built row must never start out verified.
    val isVerified: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    val syncState: String = SYNCED
) {
    companion object {
        const val SYNCED = "synced"
        const val SYNC_PENDING = "pending"
        const val SYNC_FAILED = "failed"
    }
}
