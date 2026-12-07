package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * The sponsored tab is a read-only mirror of `public.sponsored_listings`.
 *
 * Every method here is either `suspend` or returns a `Flow` — Room refuses to
 * compile a blocking DAO call on the main thread, and the tab is drawn from a
 * Flow so a sync that lands while the page is open redraws it.
 */
@Dao
interface SponsoredListingDao {

    /**
     * Placements this device may show: national first, then the given wilaya,
     * newest first inside each tier.
     *
     * The server already filters on the window (`is_active` and
     * `now() between starts_at and ends_at`), and this query repeats the time
     * test on purpose: a cached row outlives the connection, so the tab would
     * otherwise keep advertising a placement that expired while the phone was
     * offline.
     *
     * `wilayaCode` is matched as text because that is how the server stores it.
     * A caller with no wilaya (`null`) still sees the national rows.
     */
    @Query(
        """
        SELECT * FROM sponsored_listings
         WHERE endsAt > :now
           AND (tier = 'national' OR (tier = 'wilaya' AND wilayaCode = :wilayaCode))
         ORDER BY CASE WHEN tier = 'national' THEN 0 ELSE 1 END ASC,
                  endsAt DESC
        """
    )
    fun visibleListings(wilayaCode: String?, now: Long): Flow<List<SponsoredListingEntity>>

    @Query("SELECT * FROM sponsored_listings ORDER BY tier ASC, endsAt DESC")
    fun allListings(): Flow<List<SponsoredListingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(listings: List<SponsoredListingEntity>)

    @Query("DELETE FROM sponsored_listings WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM sponsored_listings")
    suspend fun clear()

    /**
     * Drops the rows the last full pull did not return.
     *
     * The caller passes every id it just wrote, so this removes placements that
     * were sold out, cancelled, or expired server-side. It must only be called
     * after a complete walk: a partial pull means the missing rows are unknown,
     * not gone.
     */
    @Query("DELETE FROM sponsored_listings WHERE id NOT IN (:keepIds)")
    suspend fun deleteNotIn(keepIds: List<String>)
}
