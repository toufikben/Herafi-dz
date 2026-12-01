package com.example.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "reviews")
data class ReviewEntity(
    @PrimaryKey val id: String,
    val craftsmanId: String,
    val reviewerName: String,
    val scoreTen: Double, // 1.0 to 10.0 score
    val comment: String,
    val timestamp: Long = System.currentTimeMillis(),
    val qualityFinishScore: Double = 9.0,
    val punctualityScore: Double = 9.0,
    val tagsCsv: String = "Punctual,Quality Finish",
    /** Null for legacy reviews imported before request-based verification. */
    val requestId: String? = null,
    /** The reviewer's Supabase user id. */
    val reviewerId: String? = null,
    /** Only verified reviews count toward the published rating. */
    val isVerified: Boolean = false,
    /** P2-19: local row saved before the upload; retried when the network returns. */
    val syncState: String = SYNCED
) {
    companion object {
        const val SYNCED = "synced"
        const val SYNC_PENDING = "pending"
        const val SYNC_FAILED = "failed"
    }
}
