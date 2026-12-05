package com.example.data

import android.content.Context
import com.example.data.db.ServiceRequestDao
import com.example.data.db.ServiceRequestEntity
import com.example.data.remote.CreateServiceRequestBody
import com.example.data.remote.PhotoRef
import com.example.data.remote.RemoteServiceRequest
import com.example.data.remote.SupabaseApiProvider
import com.example.data.remote.SupabaseStorage
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.util.UUID

sealed interface ServiceRequestResult {
    data class Success(val request: ServiceRequestEntity) : ServiceRequestResult
    data class SavedOffline(val request: ServiceRequestEntity) : ServiceRequestResult
    data class Error(val message: String) : ServiceRequestResult
}

class ServiceRequestRepository(
    private val dao: ServiceRequestDao,
    private val userRepository: UserRepository,
    context: Context
) {
    private val appContext = context.applicationContext
    private val storage = SupabaseStorage(context)

    fun getForCurrentUser(): Flow<List<ServiceRequestEntity>> {
        val userId = userRepository.getCurrentUserId().orEmpty()
        return dao.getForCustomer(userId)
    }

    suspend fun getAssignedRequests(): List<ServiceRequestEntity> {
        // The inbox is read from the local cache: a refresh is what writes these
        // rows, and reading them back must not need a second round trip.
        //
        // This used to ask the server for the owned craftsman ids first and turn
        // any failure into `emptyList()`. Every pull-to-refresh and every live
        // poll then replaced `serviceRequests` with that empty list immediately
        // after the refresh had just written the rows into Room, so a transient
        // error cleared the craftsman's screen while the data was still there.
        //
        // The scope matches `deleteOtherCustomersRemoteRequests`, so what a
        // refresh prunes and what the screen shows are the same set by
        // construction.
        val ownerId = userRepository.getCurrentUserId().orEmpty()
        if (ownerId.isBlank()) return emptyList()
        return dao.getLocalInbox(ownerId)
    }

    /** Status update initiated by the craftsman (or by the customer confirming completion). */
    suspend fun updateRequestStatus(
        remoteRequestId: String,
        newStatus: String
    ): Result<Unit> {
        val userId = userRepository.getCurrentUserId()
            ?: return Result.failure(IllegalStateException("auth_required"))
        val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            ?: return Result.failure(IllegalStateException("not_configured"))
        return runCatching {
            val updated = api.updateServiceRequestStatus(
                requestId = "eq.$remoteRequestId",
                body = com.example.data.remote.UpdateServiceRequestStatusBody(newStatus)
            ).firstOrNull() ?: error("empty_response")
            // Reflect the new status locally immediately, before the next polling tick.
            // Local rows may be keyed by "remote_<id>" (imported) or by a UUID (created
            // on this device), so resolve by remoteId instead of guessing the primary key.
            val local = dao.findByRemoteId(remoteRequestId)
            if (local != null) {
                dao.setStatus(remoteRequestId, newStatus)
                dao.markSyncState(local.id, ServiceRequestEntity.SYNCED, System.currentTimeMillis())
            }
            Unit
        }
    }

    suspend fun refreshForCraftsmanDirect(): Result<Int> {
        val ownerId = userRepository.getCurrentUserId()
            ?: return Result.failure(IllegalStateException("auth_required"))
        val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            ?: return Result.failure(IllegalStateException("not_configured"))
        return runCatching {
            val remoteRequests = mutableListOf<com.example.data.remote.RemoteServiceRequest>()
            com.example.data.remote.Pagination.walk(
                fetch = { limit, offset ->
                    api.getServiceRequestsForCraftsman(
                        ownerFilter = "eq.$ownerId",
                        limit = limit,
                        offset = offset
                    )
                },
                onPage = { remoteRequests += it },
                onComplete = {
                    // The inbox must name the customer he is about to work for.
                    // This is the path the live update loop actually uses, so
                    // without the lookup every incoming request stayed anonymous.
                    val customerNames = fetchCustomerDisplayNames(
                        api,
                        remoteRequests.mapNotNull { it.customer_id.takeIf { id -> id.isNotBlank() } }.distinct()
                    )
                    // Only the craftsman-side rows are replaced. Deleting every
                    // remote row wiped the user's own customer requests on the
                    // same device. Pruning happens here, once every page was read.
                    dao.deleteOtherCustomersRemoteRequests(ownerId)
                    dao.insertAll(remoteRequests.map { remote ->
                        remote.toCraftsmanEntity(remote.craftsman_name, customerNames[remote.customer_id])
                    })
                }
            )
            // Requests assigned to any craftsman profile this user owns are managed
            // by this user, so surface them as own requests in the local list.
            remoteRequests.forEach { remote ->
                dao.markAsMine(remote.id)
            }
            remoteRequests.size
        }
    }

    private suspend fun refreshForCraftsman(
        ownerId: String,
        api: com.example.data.remote.SupabaseApi
    ): Result<Int> {
        return runCatching {
            // Find the craftsman profile this owner published (RLS allows owners to see theirs).
            val profile = api.getCraftsmanForOwner(
                ownerId = "eq.$ownerId",
                select = "id",
                limit = 1
            ).firstOrNull() ?: return@runCatching 0
            val remoteRequests = mutableListOf<com.example.data.remote.RemoteServiceRequest>()
            com.example.data.remote.Pagination.walk(
                fetch = { limit, offset ->
                    api.getServiceRequestsForCraftsman(
                        ownerFilter = "eq.$ownerId",
                        limit = limit,
                        offset = offset
                    )
                },
                onPage = { remoteRequests += it },
                onComplete = {
                    // The craftsman inbox must name the customer he is about to
                    // work for. Nothing used to fill customerDisplayName on this
                    // path, so every incoming request showed no name at all.
                    val customerNames = fetchCustomerDisplayNames(
                        api,
                        remoteRequests.mapNotNull { it.customer_id.takeIf { id -> id.isNotBlank() } }.distinct()
                    )
                    // Same scope as refreshForCraftsmanDirect: replace only the rows
                    // that belong to other customers, never the user's own orders.
                    dao.deleteOtherCustomersRemoteRequests(ownerId)
                    dao.insertAll(remoteRequests.map { remote ->
                        remote.toCraftsmanEntity(remote.craftsman_name, customerNames[remote.customer_id])
                    })
                }
            )
            remoteRequests.size
        }
    }

    private fun com.example.data.remote.RemoteServiceRequest.toCraftsmanEntity(
        craftsmanName: String?,
        customerDisplayName: String? = null
    ): ServiceRequestEntity {
        // Extract the embedded craftsman details from the JSON join payload.
        val craft = craftsmanPayload
        return ServiceRequestEntity(
            id = "remote_$id",
            clientRequestId = client_request_id ?: id,
            remoteId = id,
            customerId = customer_id,
            craftsmanId = craftsman_id,
            categoryKey = category_key,
            wilayaCode = wilaya_code,
            commune = commune,
            description = description,
            imageUrls = stringListToJson(image_urls),
            pendingPhotoPaths = "[]",
            status = status,
            syncState = ServiceRequestEntity.SYNCED,
            createdAt = parseTimestamp(created_at) ?: System.currentTimeMillis(),
            updatedAt = parseTimestamp(updated_at) ?: System.currentTimeMillis(),
            craftsmanName = craft?.name ?: craftsmanName,
            craftsmanPhone = craft?.phone,
            craftsmanRating = craft?.rating_score ?: 0.0,
            craftsmanCategory = craft?.category_key,
            craftsmanWilaya = craft?.wilaya_code,
            customerDisplayName = customerDisplayName,
            isMine = false
        )
    }

    private suspend fun com.example.data.remote.RemoteServiceRequest.toEntity(
        customerId: String,
        dao: ServiceRequestDao,
        customerDisplayName: String? = null
    ): ServiceRequestEntity {
        val existing = dao.findByRemoteId(id)
        // A customer sees the request he sent. The craftsman he asked is part of
        // that: without the embedded row the list showed a category, a location
        // and a description, and nothing said who was asked. The craftsman path
        // already read the join; this one never did.
        val craft = craftsmanPayload
        return ServiceRequestEntity(
            id = existing?.id ?: "remote_$id",
            clientRequestId = existing?.clientRequestId ?: client_request_id ?: id,
            remoteId = id,
            customerId = customerId,
            craftsmanId = craftsman_id,
            categoryKey = category_key,
            wilayaCode = wilaya_code,
            commune = commune,
            description = description,
            imageUrls = stringListToJson(image_urls),
            // The photo retry queue is local state, and this row is written with
            // REPLACE on every refresh. Resetting it to "[]" dropped whatever
            // uploads were still owed: `syncPendingRequests()` uploads what it
            // can and stores the rest here, and the very next refresh erased that
            // list, so a photo whose upload failed while offline was never tried
            // again. Keep it for the row we already have.
            pendingPhotoPaths = existing?.pendingPhotoPaths ?: "[]",
            status = status,
            syncState = ServiceRequestEntity.SYNCED,
            createdAt = parseTimestamp(created_at) ?: existing?.createdAt ?: System.currentTimeMillis(),
            updatedAt = parseTimestamp(updated_at) ?: existing?.updatedAt ?: System.currentTimeMillis(),
            customerDisplayName = customerDisplayName,
            craftsmanName = craft?.name,
            craftsmanPhone = craft?.phone,
            craftsmanRating = craft?.rating_score ?: 0.0,
            craftsmanCategory = craft?.category_key,
            craftsmanWilaya = craft?.wilaya_code,
            isMine = true
        )
    }

    private suspend fun fetchCustomerDisplayNames(
        api: com.example.data.remote.SupabaseApi,
        customerIds: List<String>
    ): Map<String, String> {
        if (customerIds.isEmpty()) return emptyMap()
        return runCatching {
            api.getProfiles(
                id = "in.(${customerIds.joinToString(",") { "\"$it\"" }})",
                select = "id,display_name"
            ).associate { it.id to (it.display_name ?: it.id) }
        }.getOrDefault(emptyMap())
    }

    suspend fun refreshCurrentUserRequests(): Result<Int> {
        val customerId = userRepository.getCurrentUserId()
            ?: return Result.failure(IllegalStateException("auth_required"))
        val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            ?: return Result.failure(IllegalStateException("not_configured"))

        return runCatching {
            val remoteRequests = mutableListOf<com.example.data.remote.RemoteServiceRequest>()
            com.example.data.remote.Pagination.walk(
                fetch = { limit, offset ->
                    api.getServiceRequestsForCustomer(
                        // PostgREST needs an operator in the value: a bare
                        // `customer_id=<uuid>` is rejected with HTTP 400
                        // ("failed to parse filter"), and the 400 was swallowed
                        // by the outer runCatching, so a customer's request list
                        // was always empty.
                        customerId = "eq.$customerId",
                        limit = limit,
                        offset = offset
                    )
                },
                onPage = { remoteRequests += it }
            )
            val customerNames = fetchCustomerDisplayNames(api, remoteRequests.mapNotNull { it.customer_id.takeIf { it.isNotBlank() } }.distinct())
            dao.insertAll(remoteRequests.map { remote -> remote.toEntity(customerId, dao, customerNames[remote.customer_id]) })
            remoteRequests.size
        }.onFailure {
            // The caller turns a failure into "show whatever Room already has",
            // which is right for the user but left this path completely silent:
            // a decode or insert error looked exactly like "no requests yet".
            android.util.Log.w("HerafiSync", "customer request refresh failed", it)
        }
    }

    private suspend fun findExistingRemoteRequest(
        api: com.example.data.remote.SupabaseApi,
        customerId: String,
        clientRequestId: String
    ): RemoteServiceRequest? = runCatching {
        api.findServiceRequestByClientId(
            customerId = "eq.$customerId",
            clientRequestId = "eq.$clientRequestId"
        ).firstOrNull()
    }.getOrNull()

    suspend fun syncPendingRequests(): Int {
        val customerId = userRepository.getCurrentUserId() ?: return 0
        val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken()) ?: return 0
        var syncedCount = 0
        dao.getPendingForCustomer(customerId).forEach { localRequest ->
            runCatching {
                // Re-upload photos that failed while offline before syncing the request.
                val failedFiles = localRequest.pendingPhotoPathsList().map { File(it) }
                val (newUrls, stillFailedFiles) = if (failedFiles.isNotEmpty()) {
                    storage.uploadPendingFiles(failedFiles, localRequest.id)
                } else emptyList<String>() to emptyList<File>()
                val finalImageUrls = runCatching {
                    val existing: List<String> = moshiStringList().fromJson(localRequest.imageUrls) ?: emptyList()
                    (existing + newUrls).take(MAX_PHOTOS)
                }.getOrDefault(emptyList())
                val remote = runCatching {
                    api.createServiceRequest(
                        CreateServiceRequestBody(
                            id = localRequest.id,
                            client_request_id = localRequest.clientRequestId,
                            customer_id = customerId,
                            craftsman_id = localRequest.craftsmanId.toRemoteCraftsmanId(),
                            category_key = localRequest.categoryKey,
                            wilaya_code = localRequest.wilayaCode,
                            commune = localRequest.commune,
                            description = localRequest.description,
                            status = localRequest.status,
                            image_urls = finalImageUrls
                        )
                    ).firstOrNull() ?: error("empty_response")
                }.getOrElse {
                    // A timeout may happen after Supabase committed the row. Reconcile by the
                    // unique (customer_id, client_request_id) key before retrying later.
                    findExistingRemoteRequest(api, customerId, localRequest.clientRequestId)
                        ?: throw it
                }
                dao.markSynced(
                    localId = localRequest.id,
                    remoteId = remote.id,
                    status = remote.status,
                    syncState = ServiceRequestEntity.SYNCED,
                    updatedAt = System.currentTimeMillis()
                )
                if (stillFailedFiles.isNotEmpty()) {
                    dao.updatePendingPhotoPaths(
                        localRequest.id,
                        moshiStringList().toJson(stillFailedFiles.map { it.absolutePath }),
                        System.currentTimeMillis()
                    )
                }
                syncedCount++
            }.onFailure {
                dao.markSyncState(localRequest.id, ServiceRequestEntity.SYNC_FAILED, System.currentTimeMillis())
            }
        }
        // Rows that are already synced can still owe a photo; walk them too.
        runCatching { retryPendingPhotos() }
        return syncedCount
    }

    /**
     * Uploads photos still owed by requests the server already has.
     *
     * This is the path `syncPendingRequests()` cannot cover: once the request
     * itself is accepted the row is `synced`, and the pending/failed filter
     * never returns it again. A photo whose upload failed offline stayed queued
     * forever and the request reached the customer's list with fewer photos than
     * were attached — `updateServiceRequestImages()` existed on the API but no
     * code ever called it.
     *
     * Uploads are sent to the server as a PATCH (never a create) and the row is
     * updated in one shot so a crash cannot leave `imageUrls` and the retry
     * queue disagreeing.
     */
    suspend fun retryPendingPhotos(): Int {
        val customerId = userRepository.getCurrentUserId() ?: return 0
        val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken()) ?: return 0
        var uploaded = 0
        dao.getRowsOwingPhotos(customerId).forEach { localRequest ->
            val remoteId = localRequest.remoteId ?: return@forEach
            runCatching {
                val failedFiles = localRequest.pendingPhotoPathsList().map { File(it) }
                if (failedFiles.isEmpty()) return@forEach
                val (newUrls, stillFailedFiles) = storage.uploadPendingFiles(failedFiles, localRequest.id)
                if (newUrls.isNotEmpty()) {
                    val merged = runCatching {
                        val existing: List<String> =
                            moshiStringList().fromJson(localRequest.imageUrls) ?: emptyList()
                        (existing + newUrls).take(MAX_PHOTOS)
                    }.getOrDefault(newUrls.take(MAX_PHOTOS))
                    // The row already exists on the server; patching is the only
                    // correct write. A create would collide on the primary key.
                    api.updateServiceRequestImages(
                        requestId = "eq.$remoteId",
                        body = com.example.data.remote.UpdateServiceRequestImagesBody(merged)
                    )
                    uploaded++
                }
                dao.updatePhotos(
                    localId = localRequest.id,
                    imageUrls = moshiStringList().toJson(
                        runCatching {
                            val existing: List<String> =
                                moshiStringList().fromJson(localRequest.imageUrls) ?: emptyList()
                            (existing + newUrls).take(MAX_PHOTOS)
                        }.getOrDefault(newUrls.take(MAX_PHOTOS))
                    ),
                    paths = moshiStringList().toJson(stillFailedFiles.map { it.absolutePath }),
                    updatedAt = System.currentTimeMillis()
                )
            }.onFailure {
                // Keep the queue; the next pass will retry.
            }
        }
        return uploaded
    }

    suspend fun createRequest(
        requestId: String,
        craftsmanId: String?,
        categoryKey: String,
        wilayaCode: String,
        commune: String,
        description: String,
        imageUrls: List<String> = emptyList()
    ): ServiceRequestResult {
        val customerId = userRepository.getCurrentUserId()
            ?: return ServiceRequestResult.Error("auth_required")
        val cleanDescription = description.trim()
        if (cleanDescription.length !in 10..2000) {
            return ServiceRequestResult.Error("description_invalid")
        }
        // A row created from the "add worker" tab (`worker_<uuid>`) has no server
        // account behind it, so `toRemoteCraftsmanId()` maps it to null and the
        // server would accept an unassigned open request that no craftsman ever
        // sees — and the next refresh would then replace the local craftsman link
        // with that null. That worker is a directory entry to be contacted by
        // phone or WhatsApp (both offered on his card), not a platform user.
        val remoteCraftsmanId = craftsmanId.toRemoteCraftsmanId()
        if (craftsmanId != null && remoteCraftsmanId == null) {
            return ServiceRequestResult.Error("craftsman_not_registered")
        }

        // The dialog already uploaded the photos under this id, so the row must
        // carry it: a server-generated id would leave the photos filed under a
        // request that does not exist.
        val localId = requestId
        // The UI hands over object paths for photos it already uploaded and the
        // absolute path of the local file for a photo whose upload failed. Both
        // are stored as-is: remote refs in imageUrls, local paths in
        // pendingPhotoPaths for the retry pass. The image bytes never travel
        // through this list.
        //
        // This used to test `startsWith("http")`. Since 016 the bucket is private
        // and `storage.upload` returns an object path, which does not start with
        // `http` - so every uploaded photo was filed as a pending local file, the
        // row was created with an empty `image_urls`, and the retry pass then
        // looked for a file at `{userId}/{requestId}/photo.jpg` that never
        // existed. PhotoRef classifies by "is this a local resource", which is
        // correct for both shapes.
        val remoteRefs = imageUrls.filter { PhotoRef.isRemote(it) }
        val pendingPaths = imageUrls.filter { !PhotoRef.isRemote(it) }.filter { it.isNotBlank() }
        val localRequest = ServiceRequestEntity(
            id = localId,
            clientRequestId = localId,
            customerId = customerId,
            craftsmanId = craftsmanId,
            categoryKey = categoryKey.trim().take(80),
            wilayaCode = wilayaCode.trim().take(10),
            commune = commune.trim().take(100),
            description = cleanDescription,
            imageUrls = moshiStringList().toJson(remoteRefs.take(MAX_PHOTOS)),
            pendingPhotoPaths = moshiStringList().toJson(pendingPaths.take(MAX_PHOTOS)),
            status = ServiceRequestEntity.STATUS_OPEN,
            syncState = ServiceRequestEntity.SYNC_PENDING
        )
        dao.insert(localRequest)

        val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            ?: return ServiceRequestResult.SavedOffline(localRequest)
        return runCatching {
            val remote = runCatching {
                api.createServiceRequest(
                    CreateServiceRequestBody(
                        id = localRequest.id,
                        client_request_id = localRequest.clientRequestId,
                        customer_id = customerId,
                        craftsman_id = localRequest.craftsmanId.toRemoteCraftsmanId(),
                        category_key = localRequest.categoryKey,
                        wilaya_code = localRequest.wilayaCode,
                        commune = localRequest.commune,
                        description = localRequest.description,
                        image_urls = remoteRefs.take(MAX_PHOTOS)
                    )
                ).firstOrNull() ?: error("empty_response")
            }.getOrElse {
                findExistingRemoteRequest(api, customerId, localRequest.clientRequestId)
                    ?: throw it
            }

            dao.markSynced(
                localId = localId,
                remoteId = remote.id,
                status = remote.status,
                syncState = ServiceRequestEntity.SYNCED,
                updatedAt = System.currentTimeMillis()
            )
            ServiceRequestResult.Success(localRequest.copy(
                remoteId = remote.id,
                status = remote.status,
                syncState = ServiceRequestEntity.SYNCED
            ))
        }.getOrElse {
            dao.markSyncState(localId, ServiceRequestEntity.SYNC_FAILED, System.currentTimeMillis())
            ServiceRequestResult.SavedOffline(localRequest.copy(syncState = ServiceRequestEntity.SYNC_FAILED))
        }
    }

    companion object {
        const val MAX_PHOTOS = 3

        private fun moshiStringList(): com.squareup.moshi.JsonAdapter<List<String>> {
            val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
            return moshi.adapter<List<String>>(Types.newParameterizedType(List::class.java, String::class.java))
        }

        private fun stringListToJson(value: List<String>?): String =
            runCatching { moshiStringList().toJson(value ?: emptyList()) }.getOrDefault("[]")
    }

    private fun String?.toRemoteCraftsmanId(): String? =
        this?.let { value ->
            when {
                value.startsWith("remote_") -> value.removePrefix("remote_")
                runCatching { UUID.fromString(value) }.isSuccess -> value
                else -> null
            }
        }

    private fun parseTimestamp(value: String?): Long? =
        com.example.data.remote.IsoTimestamp.parse(value)
}
