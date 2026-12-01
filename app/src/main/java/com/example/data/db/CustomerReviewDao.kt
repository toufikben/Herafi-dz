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

    @Query("SELECT * FROM customer_reviews WHERE syncState IN ('pending', 'failed') ORDER BY timestamp ASC")
    suspend fun getPending(): List<CustomerReviewEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(review: CustomerReviewEntity)

    @Query("UPDATE customer_reviews SET syncState = :syncState WHERE id = :id")
    suspend fun markSyncState(id: String, syncState: String)
}
