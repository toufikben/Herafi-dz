package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CustomerReviewDao {
    @Query("SELECT * FROM customer_reviews WHERE craftsmanId = :craftsmanId ORDER BY timestamp DESC")
    fun getForCraftsman(craftsmanId: String): Flow<List<CustomerReviewEntity>>

    @Query("SELECT * FROM customer_reviews WHERE requestId = :requestId LIMIT 1")
    suspend fun findByRequest(requestId: String): CustomerReviewEntity?

    /** True when this request already carries a customer review by [reviewerId]. */
    @Query("SELECT COUNT(*) FROM customer_reviews WHERE requestId = :requestId AND reviewerId = :reviewerId")
    suspend fun countForRequest(requestId: String, reviewerId: String): Int

    @Query("SELECT requestId FROM customer_reviews WHERE reviewerId = :reviewerId")
    fun reviewedRequestIds(reviewerId: String): Flow<List<String>>

    @Query("SELECT * FROM customer_reviews WHERE syncState IN ('pending', 'failed') ORDER BY timestamp ASC")
    suspend fun getPending(): List<CustomerReviewEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(review: CustomerReviewEntity)

    /**
     * Drops the local copy of a review that has since been read back.
     *
     * `submitCustomerReview()` stores the row under a bare uuid and uploads it
     * with that same id, so the server row carries the identical uuid. The pull
     * path keys everything by `remote_<uuid>`, so the two never met and the same
     * review was listed twice. The server's copy is authoritative.
     */
    @Query("DELETE FROM customer_reviews WHERE id = :id")
    suspend fun deleteById(id: String)

    /** Narrows the queue to the rows still awaiting upload. */
    @Query("UPDATE customer_reviews SET syncState = :syncState WHERE id = :id")
    suspend fun markSyncState(id: String, syncState: String)
}
