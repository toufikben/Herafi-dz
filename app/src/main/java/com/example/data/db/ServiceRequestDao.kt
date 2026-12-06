package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ServiceRequestDao {
    @Query("SELECT * FROM service_requests WHERE customerId = :customerId ORDER BY createdAt DESC")
    fun getForCustomer(customerId: String): Flow<List<ServiceRequestEntity>>

    @Query("SELECT * FROM service_requests WHERE craftsmanId = :craftsmanId ORDER BY createdAt DESC")
    fun getForCraftsman(craftsmanId: String): Flow<List<ServiceRequestEntity>>

    @Query("SELECT * FROM service_requests WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): ServiceRequestEntity?

    /**
     * Look a request up by its server id.
     *
     * This must be `suspend`: a DAO method that is neither suspending nor
     * returning a `Flow` runs on the calling thread after
     * `RoomDatabase.assertNotMainThread()`, and the database is built without
     * `allowMainThreadQueries()`. Every caller here is inside
     * `viewModelScope.launch` (main thread), so the blocking form threw
     * `IllegalStateException` on every call — a customer's list never picked up
     * a server-side status change, and an accepted status update was reported
     * to the user as failed.
     */
    @Query("SELECT * FROM service_requests WHERE remoteId = :remoteId LIMIT 1")
    suspend fun findByRemoteId(remoteId: String): ServiceRequestEntity?

    @Query("SELECT * FROM service_requests WHERE customerId = :customerId AND syncState IN ('pending', 'failed') ORDER BY createdAt ASC")
    suspend fun getPendingForCustomer(customerId: String): List<ServiceRequestEntity>

    /**
     * Requests that still owe a photo, whatever their sync state.
     *
     * `syncPendingRequests()` marks a row `synced` the moment the request is on
     * the server, including when a photo upload failed and was written to
     * `pendingPhotoPaths`. The query above then excludes that row forever, so
     * the request keeps fewer photos than the customer attached. This is the
     * only query that can find it again.
     */
    @Query("SELECT * FROM service_requests WHERE customerId = :customerId AND pendingPhotoPaths != '[]' AND remoteId IS NOT NULL")
    suspend fun getRowsOwingPhotos(customerId: String): List<ServiceRequestEntity>

    /**
     * The craftsman inbox, read from the local cache.
     *
     * A refresh is what writes these rows; reading them back must not need a
     * second network round trip. The old lookup asked the server for the owned
     * craftsman ids on every read and turned any failure into an empty list, so
     * a transient error emptied the craftsman's screen even though every row was
     * still in Room.
     */
    @Query("SELECT * FROM service_requests WHERE remoteId IS NOT NULL AND customerId <> :currentUserId ORDER BY createdAt DESC")
    suspend fun getLocalInbox(currentUserId: String): List<ServiceRequestEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(request: ServiceRequestEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(requests: List<ServiceRequestEntity>)

    @Query("UPDATE service_requests SET remoteId = :remoteId, status = :status, syncState = :syncState, updatedAt = :updatedAt WHERE id = :localId")
    suspend fun markSynced(localId: String, remoteId: String, status: String, syncState: String, updatedAt: Long)

    @Query("UPDATE service_requests SET syncState = :syncState, updatedAt = :updatedAt WHERE id = :localId")
    suspend fun markSyncState(localId: String, syncState: String, updatedAt: Long)

    @Query("UPDATE service_requests SET isMine = 1 WHERE remoteId = :remoteId")
    suspend fun markAsMine(remoteId: String)

    @Query("UPDATE service_requests SET status = :status, updatedAt = :now WHERE remoteId = :remoteId")
    suspend fun setStatus(remoteId: String, status: String, now: Long = System.currentTimeMillis())

    /**
     * Drop the craftsman-side remote rows before a refresh.
     *
     * Scoped to requests the signed-in user is NOT the customer of: the same
     * device holds the user's own customer requests, and the old unscoped delete
     * removed those too, so a craftsman who also orders services lost their
     * request list until the next customer refresh. Local unsynced rows have no
     * remoteId and are never touched.
     */
    @Query("DELETE FROM service_requests WHERE remoteId IS NOT NULL AND customerId <> :currentUserId")
    suspend fun deleteOtherCustomersRemoteRequests(currentUserId: String): Int

    @Query("UPDATE service_requests SET pendingPhotoPaths = :paths, updatedAt = :updatedAt WHERE id = :localId")
    suspend fun updatePendingPhotoPaths(localId: String, paths: String, updatedAt: Long)

    /**
     * Replaces both photo columns for a request that already reached the server.
     *
     * `imageUrls` is server-owned and must mirror what the PATCH sent; the
     * retry queue holds only the files that still failed. Writing the two
     * together keeps the row consistent if the process dies mid-sync.
     */
    @Query("UPDATE service_requests SET imageUrls = :imageUrls, pendingPhotoPaths = :paths, updatedAt = :updatedAt WHERE id = :localId")
    suspend fun updatePhotos(localId: String, imageUrls: String, paths: String, updatedAt: Long)

    /**
     * Removes every server-backed request from the cache.
     *
     * Rows with a `remoteId` are a copy of the server's data and re-sync on the
     * next sign-in. Rows without one are locally queued writes that belong to
     * their author and are kept. Called on sign-out: the request dialog opens
     * before its refresh finishes, and a failed refresh falls back to this
     * cache, so leftovers here were readable by the next account on a shared
     * device.
     */
    @Query("DELETE FROM service_requests WHERE remoteId IS NOT NULL")
    suspend fun deleteSyncedRemoteRequests()
}
