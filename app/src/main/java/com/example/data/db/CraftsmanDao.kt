package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CraftsmanDao {
    @Query("SELECT * FROM craftsmen ORDER BY ratingScore DESC LIMIT :limit")
    fun getAllCraftsmen(limit: Int = Int.MAX_VALUE): Flow<List<CraftsmanEntity>>

    /** Paged query used by the UI to avoid materializing the full list on every scroll tick. */
    @Query("SELECT * FROM craftsmen ORDER BY ratingScore DESC LIMIT :limit OFFSET :offset")
    fun getCraftsmenPage(limit: Int, offset: Int): Flow<List<CraftsmanEntity>>

    @Query("SELECT * FROM craftsmen WHERE categoryKey = :categoryKey AND isAvailable = :available ORDER BY ratingScore DESC LIMIT :limit")
    fun getCraftsmenByCategory(categoryKey: String, available: Boolean, limit: Int): Flow<List<CraftsmanEntity>>

    @Query("SELECT COUNT(*) FROM craftsmen")
    fun countCraftsmen(): kotlinx.coroutines.flow.Flow<Int>

    @Query("SELECT * FROM craftsmen WHERE id = :id")
    fun getCraftsmanById(id: String): Flow<CraftsmanEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCraftsman(craftsman: CraftsmanEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCraftsmen(craftsmen: List<CraftsmanEntity>)

    @Query("SELECT * FROM craftsmen WHERE ownerId = :ownerId LIMIT 1")
    suspend fun getCraftsmanByOwnerId(ownerId: String): CraftsmanEntity?

    @Query("DELETE FROM craftsmen WHERE ownerId = :ownerId AND id != :keepId")
    suspend fun deleteOtherCraftsmanRowsForOwner(ownerId: String, keepId: String)

    @Query("DELETE FROM craftsmen WHERE id = :id")
    suspend fun deleteCraftsmanById(id: String)

    /**
     * Removes locally cached server rows that are no longer published.
     * User-created craftsmen (no `remote_` prefix) are never touched here.
     */
    @Query("DELETE FROM craftsmen WHERE id LIKE 'remote_%' AND id NOT IN (:keepIds)")
    suspend fun deleteRemoteCraftsmenNotIn(keepIds: List<String>)

    @Query("DELETE FROM craftsmen WHERE id LIKE 'remote_%'")
    suspend fun deleteAllRemoteCraftsmen()

    @Query("UPDATE craftsmen SET ratingScore = :newScore, ratingCount = :newCount WHERE id = :id")
    suspend fun updateCraftsmanRating(id: String, newScore: Double, newCount: Int)

    @Query("UPDATE craftsmen SET isAvailable = :available WHERE id = :id")
    suspend fun updateCraftsmanAvailability(id: String, available: Boolean)

    @Query("UPDATE craftsmen SET name = :name, phone = :phone, wilayaCode = :wilayaCode, commune = :commune, description = :description, isAvailable = :available WHERE id = :id")
    suspend fun updateCraftsmanProfile(id: String, name: String, phone: String, wilayaCode: Int, commune: String, description: String, available: Boolean)

    // Reviews
    @Query("SELECT * FROM reviews WHERE craftsmanId = :craftsmanId ORDER BY timestamp DESC")
    fun getReviewsForCraftsman(craftsmanId: String): Flow<List<ReviewEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReview(review: ReviewEntity)

    @Query("UPDATE reviews SET syncState = :syncState WHERE id = :id")
    suspend fun markReviewSyncState(id: String, syncState: String)

    /**
     * Grants the verified badge once the server accepted a request-backed
     * review.
     *
     * The row is written unverified, because only the server can decide whether
     * a review belongs to a completed request. The badge shown on screen is read
     * from this column, so it must be raised here — after the upload returned —
     * and nowhere else.
     */
    @Query("UPDATE reviews SET isVerified = 1, syncState = :syncState WHERE id = :id")
    suspend fun markReviewVerified(id: String, syncState: String)

    /**
     * Drops the local copy of a review that has since been read back from the
     * server.
     *
     * `submitReview()` stores the row under a bare uuid and uploads it with that
     * same id, so the server row carries the identical uuid. The pull path keys
     * everything by `remote_<uuid>`, so the two never met and the same review
     * was displayed twice: once from the local row and once from the fetched
     * one. The server's copy is authoritative (it has the real `created_at` and
     * the server-granted `is_verified`), so the local row goes.
     */
    @Query("DELETE FROM reviews WHERE id = :id")
    suspend fun deleteReviewById(id: String)

    @Query("SELECT * FROM reviews WHERE syncState IN ('pending', 'failed') ORDER BY timestamp ASC")
    suspend fun getPendingReviews(): List<ReviewEntity>

    /** True when this request already carries a review by [reviewerId]. */
    @Query("SELECT COUNT(*) FROM reviews WHERE requestId = :requestId AND reviewerId = :reviewerId")
    suspend fun countForRequest(requestId: String, reviewerId: String): Int

    @Query("SELECT COALESCE(requestId, '') FROM reviews WHERE reviewerId = :reviewerId AND requestId IS NOT NULL")
    fun reviewedRequestIds(reviewerId: String): Flow<List<String>>

    // Bookmarks
    @Query("SELECT craftsmanId FROM bookmarks")
    fun getBookmarkIds(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addBookmark(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE craftsmanId = :craftsmanId")
    suspend fun removeBookmark(craftsmanId: String)

    /**
     * Empties the favourites table.
     *
     * `bookmarks` has no owner column — the device keeps one list for whoever is
     * signed in. Without this, the next account on the same phone inherited the
     * previous account's saved craftsmen.
     */
    @Query("DELETE FROM bookmarks")
    suspend fun clearBookmarks()
}
