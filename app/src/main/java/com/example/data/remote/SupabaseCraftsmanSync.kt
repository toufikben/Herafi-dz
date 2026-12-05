package com.example.data.remote

import com.example.data.db.CraftsmanDao
import com.example.data.db.CraftsmanEntity
import com.example.data.db.ReviewEntity
import com.example.data.model.AlgeriaWilayas
import retrofit2.HttpException
import java.io.IOException

sealed interface SyncResult {
    data class Success(val importedCount: Int) : SyncResult
    data object NotConfigured : SyncResult
    data class Failed(
        val message: String,
        val httpCode: Int? = null
    ) : SyncResult
}

class SupabaseCraftsmanSync(
    private val dao: CraftsmanDao,
    private val api: SupabaseApi?
) {    suspend fun refreshPublishedCraftsmen(): SyncResult {
        val supabaseApi = api ?: return SyncResult.NotConfigured
        return runCatching {
            // PostgREST caps a response at its configured limit, so a single
            // request only ever sees the first page. Treating that page as the
            // whole catalogue made the prune below delete every craftsman past
            // it -- on startup and again every 60 seconds -- so a catalogue that
            // grew past one page silently shrank back on the device.
            val all = mutableListOf<RemoteCraftsman>()
            Pagination.walk(
                fetch = { limit, offset ->
                    supabaseApi.getPublishedCraftsmen(limit = limit, offset = offset)
                },
                onPage = { page ->
                    val localRows = page.map { it.toLocalEntity() }
                    all += page
                    dao.insertCraftsmen(localRows)
                },
                onComplete = {
                    // Only once every page was read: a partial walk means the rows
                    // we did not see are unknown, not gone.
                    //
                    // The keep-list must hold the *local* ids. `toLocalEntity()`
                    // stores every server row as `remote_<uuid>`, and the prune
                    // query is `id LIKE 'remote_%' AND id NOT IN (:keepIds)`. This
                    // list used to be `all.map { it.id }` -- the bare uuid -- so
                    // no stored id ever matched and the query deleted the entire
                    // catalogue: on startup, and again every 60 seconds from
                    // `startCraftsmenSyncLoop`. Every page was inserted and then
                    // immediately wiped, so the list was empty most of the time
                    // and flickered with whatever the last page had written.
                    dao.deleteRemoteCraftsmenNotIn(all.map { "remote_${it.id}" })
                }
            )
            SyncResult.Success(all.size)
        }.getOrElse { error ->
            error.toSyncFailure("Supabase request failed")
        }
    }

    suspend fun upsertOwnedCraftsman(ownerId: String, local: CraftsmanEntity): SyncResult {
        val supabaseApi = api ?: return SyncResult.NotConfigured
        return runCatching {
            // PostgREST cannot use ON CONFLICT / merge-duplicates against the partial
            // unique index on owner_id, so resolve by fetching first, then PATCH or POST.
            val existing = supabaseApi.getCraftsmanForOwner(ownerId = "eq.$ownerId").firstOrNull()
            val body = UpsertCraftsmanBody(
                owner_id = ownerId,
                name = local.name.trim().take(80),
                category_key = local.categoryKey.trim().ifBlank { "BUILDER" },
                wilaya_code = AlgeriaWilayas.normalizeCode(local.wilayaCode).toString(),
                commune = local.commune.trim().take(80),
                phone = local.phone.trim().take(24),
                whatsapp = local.whatsapp.trim().take(24).ifBlank { null },
                description = local.description.trim().take(1_000),
                daily_rate_dzd = local.dailyRateDzd.coerceIn(0, 10_000_000),
                years_experience = local.yearsExperience.coerceIn(0, 80),
                skills_csv = local.skillsCsv.trim().take(500),
                status = if (local.isAvailable) "published" else "pending",
                is_available = local.isAvailable
            )
            val remote = if (existing != null) {
                supabaseApi.updateOwnedCraftsman(ownerId = "eq.$ownerId", body = body).firstOrNull()
                    ?: throw IllegalStateException("Supabase returned no craftsman profile")
            } else {
                val response = supabaseApi.upsertOwnedCraftsman(profile = body)
                response.firstOrNull()
                    ?: throw IllegalStateException("Supabase returned no craftsman profile")
            }
            val restored = remote.toLocalEntity(ownerIdOverride = ownerId, userCreated = true)
            dao.insertCraftsman(restored)
            dao.deleteOtherCraftsmanRowsForOwner(ownerId, restored.id)
            SyncResult.Success(1)
        }.getOrElse { error ->
            error.toSyncFailure("Supabase craftsman upsert failed")
        }
    }

    suspend fun restoreOwnedCraftsman(ownerId: String): SyncResult {
        val supabaseApi = api ?: return SyncResult.NotConfigured
        return runCatching {
            val remote = supabaseApi.getCraftsmanForOwner(ownerId = "eq.$ownerId").firstOrNull()
            if (remote == null) return@runCatching SyncResult.Success(0)
            val restored = remote.toLocalEntity(ownerIdOverride = ownerId, userCreated = true)
            dao.insertCraftsman(restored)
            dao.deleteOtherCraftsmanRowsForOwner(ownerId, restored.id)
            SyncResult.Success(1)
        }.getOrElse { error ->
            error.toSyncFailure("Supabase craftsman restore failed")
        }
    }

    suspend fun refreshReviewsForCraftsman(craftsmanId: String): SyncResult {
        val supabaseApi = api ?: return SyncResult.NotConfigured
        val remoteId = craftsmanId.removePrefix("remote_")
        return runCatching {
            // A craftsman with a long history has more reviews than one page; a
            // single fetch would show only the newest and hide the rest.
            val reviews = mutableListOf<RemoteReview>()
            Pagination.walk(
                fetch = { limit, offset ->
                    // Same rule as the requests filter: PostgREST rejects a bare
                    // uuid, so the reviews pull always failed with HTTP 400 and a
                    // craftsman's profile showed no server reviews at all.
                    supabaseApi.getReviewsForCraftsman("eq.$remoteId", limit = limit, offset = offset)
                },
                onPage = { reviews += it }
            )
            reviews.forEach { review ->
                val localId = "remote_${review.id}"
                // The same review may already be here under the bare uuid that
                // `submitReview()` used: it uploads the row with that id, so the
                // server returns the identical uuid and the two keys never met.
                // Without this the review was shown twice — once from the local
                // row and once from the fetched one. The server copy is
                // authoritative (real created_at, server-granted is_verified).
                dao.deleteReviewById(review.id)
                // Preserve the server's creation time; falling back to "now" on every sync
                // made every review look brand new and destroyed the ordering.
                val created = parseIsoTimestamp(review.created_at) ?: System.currentTimeMillis()
                dao.insertReview(
                    ReviewEntity(
                        id = localId,
                        craftsmanId = "remote_${review.craftsman_id}",
                        // Prefer the server-side name; never invent a shared placeholder.
                        reviewerName = review.reviewer_name
                            ?.trim()
                            ?.take(80)
                            ?.takeIf { it.isNotBlank() }
                            ?: defaultReviewerLabel(review.reviewer_id),
                        scoreTen = review.score_ten.coerceIn(0.0, 10.0),
                        comment = review.comment.trim().take(500),
                        timestamp = created,
                        qualityFinishScore = (review.quality_score ?: 9.0).coerceIn(0.0, 10.0),
                        punctualityScore = (review.punctuality_score ?: 9.0).coerceIn(0.0, 10.0),
                        tagsCsv = review.tags?.joinToString(",")?.take(250) ?: "",
                        requestId = review.request_id,
                        reviewerId = review.reviewer_id,
                        isVerified = review.is_verified
                    )
                )
            }
            SyncResult.Success(reviews.size)
        }.getOrElse { error ->
            error.toSyncFailure("Supabase reviews request failed")
        }
    }
}

/** Parses the ISO-8601 timestamps Supabase returns, with or without milliseconds. */
internal fun parseIsoTimestamp(value: String?): Long? =
    com.example.data.remote.IsoTimestamp.parse(value)

/**
 * Label shown when the server has no display name yet. It is derived from the reviewer id
 * so two different reviewers never collapse into the same visible name.
 */
private fun defaultReviewerLabel(reviewerId: String): String {
    val short = reviewerId.replace("-", "").take(4).uppercase()
    return if (short.isBlank()) "مستخدم" else "مستخدم $short"
}

private fun Throwable.toSyncFailure(defaultMessage: String): SyncResult.Failed {
    val httpException = this as? HttpException
    val code = httpException?.code()
    val serverMessage = runCatching { httpException?.response()?.errorBody()?.string() }.getOrNull()
        ?.trim()
        ?.takeIf { it.isNotBlank() }
    val message = when {
        code != null && !serverMessage.isNullOrBlank() -> "HTTP $code: $serverMessage"
        code != null -> "HTTP $code: ${httpException.message()}"
        this is IOException -> "Network error: ${this.message ?: defaultMessage}"
        !this.message.isNullOrBlank() -> this.message!!
        else -> defaultMessage
    }
    return SyncResult.Failed(message = message.take(500), httpCode = code)
}

private fun RemoteCraftsman.toLocalEntity(
    ownerIdOverride: String? = owner_id,
    userCreated: Boolean = false
): CraftsmanEntity {
    val localId = "remote_$id"
    return CraftsmanEntity(
        id = localId,
        name = name.trim().take(80),
        categoryKey = category_key.trim().ifBlank { "BUILDER" },
        phone = phone.trim().take(24),
        whatsapp = (whatsapp ?: phone).trim().take(24),
        wilayaCode = wilaya_code.toIntOrNull()?.let(AlgeriaWilayas::normalizeCode) ?: 0,
        commune = commune.trim().take(80),
        ratingScore = rating_score.coerceIn(0.0, 10.0),
        ratingCount = rating_count.coerceAtLeast(0),
        dailyRateDzd = (daily_rate_dzd ?: 0).coerceIn(0, 10_000_000),
        isVerified = is_verified,
        yearsExperience = years_experience.coerceIn(0, 80),
        description = description.trim().take(1_000),
        skillsCsv = skills_csv.trim().take(500),
        isAvailable = is_available,
        avatarIndex = kotlin.math.abs(id.hashCode()) % 12,
        isUserCreated = userCreated,
        distanceKmSimulated = 0.0,
        ownerId = ownerIdOverride
    )
}
