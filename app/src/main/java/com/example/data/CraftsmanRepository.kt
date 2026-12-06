package com.example.data

import com.example.BuildConfig
import com.example.data.db.BookmarkEntity
import com.example.data.db.CraftsmanDao
import com.example.data.db.CraftsmanEntity
import com.example.data.db.ReviewEntity
import com.example.data.model.AlgeriaWilayas
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

class CraftsmanRepository(
    private val dao: CraftsmanDao,
    /**
     * Demo craftsmen and reviews are only ever seeded in debug builds. A release build
     * starts empty and is filled exclusively from Supabase, so the directory never shows
     * fictional profiles carrying a verification badge.
     */
    private val seedDemoData: Boolean = BuildConfig.DEBUG
) {

    init {
        // Seed initial data if DB is empty (debug builds only)
        if (seedDemoData) {
            CoroutineScope(Dispatchers.IO).launch {
                val existing = dao.getAllCraftsmen().first()
                if (existing.isEmpty()) {
                    dao.insertCraftsmen(SeedData.initialCraftsmen)
                    for (review in SeedData.sampleReviews) {
                        dao.insertReview(review)
                    }
                }
            }
        }
    }

    fun getAllCraftsmen(): Flow<List<CraftsmanEntity>> = dao.getAllCraftsmen(limit = Int.MAX_VALUE)

    fun getCraftsmanById(id: String): Flow<CraftsmanEntity?> = dao.getCraftsmanById(id)

    suspend fun getCraftsmanByOwnerId(ownerId: String): CraftsmanEntity? =
        dao.getCraftsmanByOwnerId(ownerId)

    fun getReviewsForCraftsman(craftsmanId: String): Flow<List<ReviewEntity>> =
        dao.getReviewsForCraftsman(craftsmanId)

    fun getBookmarkIds(): Flow<List<String>> = dao.getBookmarkIds()

    suspend fun toggleBookmark(craftsmanId: String, currentBookmarks: List<String>) {
        if (currentBookmarks.contains(craftsmanId)) {
            dao.removeBookmark(craftsmanId)
        } else {
            dao.addBookmark(BookmarkEntity(craftsmanId = craftsmanId))
        }
    }

    suspend fun submitReview(
        craftsmanId: String,
        reviewerName: String,
        scoreTen: Double,
        comment: String,
        qualityScore: Double,
        punctualityScore: Double,
        tagsCsv: String,
        /**
         * Unused since the average became server-owned. Kept in the signature
         * because callers and tests pass it positionally; removing it is a
         * separate cleanup.
         */
        currentCraftsman: CraftsmanEntity?,
        currentUserId: String? = null,
        requestId: String? = null
    ): Boolean {
        val normalizedComment = comment.trim().take(500)
        val normalizedReviewer = reviewerName.trim().take(80).ifBlank { "مستعمل التطبيق" }
        val normalizedScore = scoreTen.coerceIn(0.0, 10.0)
        // A review only counts toward the published rating when it is tied to a
        // completed request, and only the server may grant that: the row starts
        // unverified and is promoted if, and only if, the upload succeeds. The
        // badge on the review row is painted from this column, so claiming it
        // here would show a review as verified that `review_request_guard` may
        // go on to reject (or that never left the device at all).
        //
        // The retry queue is keyed on "this row still owes the server a write",
        // not on the badge: a request-backed review is kept pending until the
        // upload lands, and a legacy review without a request is never retried
        // (there is no clock for it to be revealed against).
        val requestBacked = !requestId.isNullOrBlank()
        val review = ReviewEntity(
            id = UUID.randomUUID().toString(),
            craftsmanId = craftsmanId,
            reviewerName = normalizedReviewer,
            scoreTen = normalizedScore,
            comment = normalizedComment,
            qualityFinishScore = qualityScore.coerceIn(0.0, 10.0),
            punctualityScore = punctualityScore.coerceIn(0.0, 10.0),
            tagsCsv = tagsCsv.trim().take(250),
            requestId = requestId,
            reviewerId = currentUserId,
            isVerified = false,
            // P2-19: the row is saved before the upload so a network failure does
            // not lose the review; retryPendingReviews() flushes it later.
            syncState = if (requestBacked) ReviewEntity.SYNC_PENDING else ReviewEntity.SYNCED
        )
        dao.insertReview(review)

        // The server owns the published average: its trigger aggregates reviews
        // and, since 014, counts a review only once it is revealed. Recomputing
        // the average here would disagree with every other device and, worse,
        // would leave an invented number on screen when the upload below fails.

        // Upload the review to Supabase so every device can see it. The
        // server-side trigger review_self_guard additionally blocks
        // self-reviewing, and a blank reviewer_id is rejected by RLS.
        //
        // Returns true when the review reached the server. A local-only review
        // (offline craftsman, blank user id) is not an upload: the caller must not
        // report it as accepted.
        if (!craftsmanId.startsWith("remote_") || currentUserId.isNullOrBlank()) return false
        val api = com.example.data.remote.SupabaseApiProvider.create()
        val uploaded = api != null && runCatching {
            api.createReview(
                com.example.data.remote.CreateReviewBody(
                    id = review.id,
                    craftsman_id = craftsmanId.removePrefix("remote_"),
                    reviewer_id = currentUserId,
                    score_ten = normalizedScore,
                    comment = normalizedComment.ifBlank { normalizedReviewer },
                    reviewer_name = normalizedReviewer,
                    request_id = requestId,
                    // The guard recomputes this on the server from the request's
                    // status; sending `true` from here would be a claim, not a fact.
                    is_verified = false
                )
            )
        }.isSuccess
        dao.markReviewSyncState(
            review.id,
            if (uploaded) ReviewEntity.SYNCED else ReviewEntity.SYNC_FAILED
        )
        // A request-backed review the server accepted is verified: the guard
        // refuses anything whose request is not completed, so reaching this point
        // means the badge is true. A review without a request stays unverified
        // for good, which is what keeps the published average honest.
        if (uploaded && requestBacked) {
            dao.markReviewVerified(review.id, ReviewEntity.SYNCED)
            refreshCraftsmanRatingFromServer(craftsmanId)
        }
        return uploaded
    }

    /** Retries reviews saved locally while offline (P2-19). */
    suspend fun retryPendingReviews() {
        val api = com.example.data.remote.SupabaseApiProvider.create() ?: return
        for (review in dao.getPendingReviews()) {
            if (!review.craftsmanId.startsWith("remote_") || review.reviewerId.isNullOrBlank()) {
                dao.markReviewSyncState(review.id, ReviewEntity.SYNCED)
                continue
            }
            val uploaded = runCatching {
                api.createReview(
                    com.example.data.remote.CreateReviewBody(
                        id = review.id,
                        craftsman_id = review.craftsmanId.removePrefix("remote_"),
                        reviewer_id = review.reviewerId,
                        score_ten = review.scoreTen,
                        comment = review.comment.ifBlank { review.reviewerName },
                        reviewer_name = review.reviewerName,
                        request_id = review.requestId,
                        is_verified = false
                    )
                )
            }.isSuccess
            dao.markReviewSyncState(
                review.id,
                if (uploaded) ReviewEntity.SYNCED else ReviewEntity.SYNC_FAILED
            )
            // Same rule as the first attempt: the server's acceptance is what
            // makes a request-backed review verified.
            if (uploaded && !review.requestId.isNullOrBlank()) {
                dao.markReviewVerified(review.id, ReviewEntity.SYNCED)
                refreshCraftsmanRatingFromServer(review.craftsmanId)
            }
        }
    }

    /** P2-20: pull the trigger-computed rating instead of trusting local math. */
    private suspend fun refreshCraftsmanRatingFromServer(craftsmanId: String) {
        if (!craftsmanId.startsWith("remote_")) return
        val api = com.example.data.remote.SupabaseApiProvider.create() ?: return
        val remote = runCatching {
            api.getCraftsmanById("eq.${craftsmanId.removePrefix("remote_")}").firstOrNull()
        }.getOrNull() ?: return
        dao.updateCraftsmanRating(
            craftsmanId,
            remote.rating_score.coerceIn(0.0, 10.0),
            remote.rating_count.coerceAtLeast(0)
        )
    }

    /**
     * Craftsman -> customer review. Saved locally first, then uploaded.
     *
     * Returns true only when the server accepted the review. The UI must not tell
     * the craftsman "saved" for a review the server rejected: the row stays local
     * (pending for retry) and the caller reports the honest outcome.
     */
    suspend fun submitCustomerReview(
        requestId: String,
        customerId: String,
        craftsmanId: String,
        reviewerId: String,
        scoreTen: Double,
        clarity: Double?,
        punctuality: Double?,
        paymentReliability: Double?,
        respect: Double?,
        comment: String,
        tagsCsv: String,
        customerReviewDao: com.example.data.db.CustomerReviewDao
    ): Boolean {
        val review = com.example.data.db.CustomerReviewEntity(
            id = UUID.randomUUID().toString(),
            requestId = requestId,
            customerId = customerId,
            craftsmanId = craftsmanId,
            reviewerId = reviewerId,
            scoreTen = scoreTen.coerceIn(0.0, 10.0),
            clarity = clarity?.coerceIn(0.0, 10.0),
            punctuality = punctuality?.coerceIn(0.0, 10.0),
            paymentReliability = paymentReliability?.coerceIn(0.0, 10.0),
            respect = respect?.coerceIn(0.0, 10.0),
            comment = comment.trim().take(500),
            tagsCsv = tagsCsv.trim().take(250),
            // A review is only verified when the server confirms it against a
            // completed request (review_request_guard). Claiming it locally first
            // would show an unverified row as verified if the upload failed.
            isVerified = false,
            syncState = com.example.data.db.CustomerReviewEntity.SYNC_PENDING
        )
        customerReviewDao.insert(review)
        val api = com.example.data.remote.SupabaseApiProvider.create()
        val uploaded = api != null && runCatching {
            api.createCustomerReview(
                com.example.data.remote.CreateCustomerReviewBody(
                    id = review.id,
                    request_id = requestId,
                    customer_id = customerId,
                    craftsman_id = craftsmanId,
                    reviewer_id = reviewerId,
                    score = review.scoreTen,
                    clarity = review.clarity,
                    punctuality = review.punctuality,
                    payment_reliability = review.paymentReliability,
                    respect = review.respect,
                    comment = review.comment,
                    tags = review.tagsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() },
                    is_verified = true
                )
            )
        }.isSuccess
        customerReviewDao.markSyncState(
            review.id,
            if (uploaded) com.example.data.db.CustomerReviewEntity.SYNCED
            else com.example.data.db.CustomerReviewEntity.SYNC_FAILED
        )
        return uploaded
    }

    /** Retries customer reviews saved while offline (P2-19). */
    suspend fun retryPendingCustomerReviews(customerReviewDao: com.example.data.db.CustomerReviewDao) {
        val api = com.example.data.remote.SupabaseApiProvider.create() ?: return
        for (review in customerReviewDao.getPending()) {
            val uploaded = runCatching {
                api.createCustomerReview(
                    com.example.data.remote.CreateCustomerReviewBody(
                        id = review.id,
                        request_id = review.requestId,
                        customer_id = review.customerId,
                        craftsman_id = review.craftsmanId,
                        reviewer_id = review.reviewerId,
                        score = review.scoreTen,
                        clarity = review.clarity,
                        punctuality = review.punctuality,
                        payment_reliability = review.paymentReliability,
                        respect = review.respect,
                        comment = review.comment,
                        tags = review.tagsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() },
                        is_verified = review.isVerified
                    )
                )
            }.isSuccess
            customerReviewDao.markSyncState(
                review.id,
                if (uploaded) com.example.data.db.CustomerReviewEntity.SYNCED
                else com.example.data.db.CustomerReviewEntity.SYNC_FAILED
            )
        }
    }

    /**
     * Pulls the craftsman -> customer reviews the signed-in user can see.
     *
     * The reverse direction had no pull at all: the endpoint was declared on the
     * API and never called, so those rows existed only on the device that wrote
     * them. On the same craftsman's second phone, or after a reinstall, the
     * "already rated" state disappeared and the rate button came back — only the
     * server's unique index stopped the duplicate, as a raw conflict. The
     * customer who was reviewed could not read it either, although the policy
     * allows him.
     *
     * The fetched row is stored under `remote_<uuid>`, so the local copy — keyed
     * by the bare uuid it was uploaded with — is dropped first or the review is
     * listed twice. `is_verified` is taken from the server, never invented here.
     */
    suspend fun refreshCustomerReviews(
        customerReviewDao: com.example.data.db.CustomerReviewDao,
        currentUserId: String
    ): Boolean {
        val api = com.example.data.remote.SupabaseApiProvider.create() ?: return false
        val result = runCatching {
            val all = mutableListOf<com.example.data.remote.RemoteCustomerReview>()
            com.example.data.remote.Pagination.walk(
                fetch = { limit, offset ->
                    api.getCustomerReviewsForUser(
                        or = "(reviewer_id.eq.$currentUserId,customer_id.eq.$currentUserId)",
                        limit = limit,
                        offset = offset
                    )
                },
                onPage = { all += it }
            )
            all.forEach { review ->
                customerReviewDao.deleteById(review.id)
                customerReviewDao.insert(
                    com.example.data.db.CustomerReviewEntity(
                        id = "remote_${review.id}",
                        requestId = review.request_id,
                        customerId = review.customer_id,
                        craftsmanId = review.craftsman_id,
                        reviewerId = review.reviewer_id,
                        scoreTen = review.score.coerceIn(0.0, 10.0),
                        clarity = review.clarity?.coerceIn(0.0, 10.0),
                        punctuality = review.punctuality?.coerceIn(0.0, 10.0),
                        paymentReliability = review.payment_reliability?.coerceIn(0.0, 10.0),
                        respect = review.respect?.coerceIn(0.0, 10.0),
                        comment = review.comment.trim().take(500),
                        tagsCsv = review.tags?.joinToString(",")?.take(250) ?: "",
                        // Verification is the server's call (a completed request);
                        // a local row never starts verified and must not override
                        // what the server decided.
                        isVerified = review.is_verified,
                        timestamp = com.example.data.remote.IsoTimestamp.parse(review.created_at)
                            ?: System.currentTimeMillis(),
                        syncState = com.example.data.db.CustomerReviewEntity.SYNCED
                    )
                )
            }
            true
        }
        return result.getOrDefault(false)
    }

    /**
     * Inserts a craftsman profile owned by [ownerId].
     *
     * Returns [Result.failure] instead of throwing: callers run inside coroutines where a
     * thrown [IllegalArgumentException] would cancel the scope and crash the app.
     */
    suspend fun registerNewCraftsman(
        ownerId: String? = null,
        name: String,
        categoryKey: String,
        phone: String,
        whatsapp: String,
        wilayaCode: Int,
        commune: String,
        yearsExperience: Int,
        description: String,
        skillsCsv: String
    ): Result<CraftsmanEntity> {
        val normalizedName = name.trim().take(80)
        val normalizedPhone = phone.trim().take(24)
        if (normalizedName.isBlank()) return Result.failure(IllegalArgumentException("blank_name"))
        if (normalizedPhone.isBlank()) return Result.failure(IllegalArgumentException("blank_phone"))
        if (!AlgeriaWilayas.isValidCode(wilayaCode)) {
            return Result.failure(IllegalArgumentException("invalid_wilaya"))
        }

        val newWorker = CraftsmanEntity(
            id = "worker_${UUID.randomUUID()}",
            name = normalizedName,
            categoryKey = categoryKey.trim().ifBlank { "BUILDER" },
            phone = normalizedPhone,
            whatsapp = whatsapp.trim().take(24).ifBlank { normalizedPhone },
            wilayaCode = wilayaCode,
            commune = commune.trim().take(80).ifBlank { "المركز" },
            ratingScore = 0.0,
            ratingCount = 0,
            isVerified = false,
            yearsExperience = yearsExperience.coerceIn(0, 80),
            description = description.trim().take(1_000),
            skillsCsv = skillsCsv.trim().take(500),
            avatarIndex = (0..11).random(),
            isUserCreated = true,
            distanceKmSimulated = 1.0,
            ownerId = ownerId
        )
        dao.insertCraftsman(newWorker)
        return Result.success(newWorker)
    }

    suspend fun updateOwnedCraftsmanAvailability(id: String, available: Boolean) {
        dao.updateCraftsmanAvailability(id, available)
    }

    suspend fun updateOwnedCraftsmanProfile(
        id: String,
        name: String,
        phone: String,
        wilayaCode: Int,
        commune: String,
        description: String,
        available: Boolean
    ) {
        dao.updateCraftsmanProfile(id, name, phone, wilayaCode, commune, description, available)
    }

    suspend fun deleteOwnedCraftsman(id: String) {
        dao.deleteCraftsmanById(id)
    }
}
