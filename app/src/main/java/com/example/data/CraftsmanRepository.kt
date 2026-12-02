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
        currentCraftsman: CraftsmanEntity?,
        currentUserId: String? = null,
        requestId: String? = null
    ): Boolean {
        val normalizedComment = comment.trim().take(500)
        val normalizedReviewer = reviewerName.trim().take(80).ifBlank { "مستعمل التطبيق" }
        val normalizedScore = scoreTen.coerceIn(0.0, 10.0)
        // A review only counts toward the published rating when it is tied to a
        // completed request. Reviews without a request stay visible as "previous
        // reviews" but never change the verified average.
        val verified = !requestId.isNullOrBlank()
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
            isVerified = verified,
            // P2-19: the row is saved before the upload so a network failure does
            // not lose the review; retryPendingReviews() flushes it later.
            syncState = if (verified) ReviewEntity.SYNC_PENDING else ReviewEntity.SYNCED
        )
        dao.insertReview(review)

        // Verified reviews are already aggregated by the server trigger; the local
        // average is updated only for verified ones so the two stay consistent.
        if (verified && currentCraftsman != null) {
            val oldCount = currentCraftsman.ratingCount
            val oldScore = currentCraftsman.ratingScore
            val newCount = oldCount + 1
            val newAverage = ((oldScore * oldCount) + normalizedScore) / newCount
            val roundedAverage = Math.round(newAverage * 10.0) / 10.0
            dao.updateCraftsmanRating(craftsmanId, roundedAverage, newCount)
        }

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
                    is_verified = verified
                )
            )
        }.isSuccess
        dao.markReviewSyncState(
            review.id,
            if (uploaded) ReviewEntity.SYNCED else ReviewEntity.SYNC_FAILED
        )
        // P2-20: the server owns the published average; read it back so the
        // local row matches what every other device sees.
        if (uploaded && verified) refreshCraftsmanRatingFromServer(craftsmanId)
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
                        is_verified = review.isVerified
                    )
                )
            }.isSuccess
            dao.markReviewSyncState(
                review.id,
                if (uploaded) ReviewEntity.SYNCED else ReviewEntity.SYNC_FAILED
            )
            if (uploaded && review.isVerified) {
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
        dailyRateDzd: Int,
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
            dailyRateDzd = dailyRateDzd.coerceIn(0, 10_000_000),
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
        dailyRateDzd: Int,
        description: String,
        available: Boolean
    ) {
        dao.updateCraftsmanProfile(id, name, phone, wilayaCode, commune, dailyRateDzd, description, available)
    }

    suspend fun deleteOwnedCraftsman(id: String) {
        dao.deleteCraftsmanById(id)
    }
}
