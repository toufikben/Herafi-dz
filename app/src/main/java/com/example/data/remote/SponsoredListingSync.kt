package com.example.data.remote

import com.example.data.db.SponsoredListingDao
import com.example.data.db.SponsoredListingEntity
import com.example.data.model.AlgeriaWilayas

/**
 * Pulls the paid placements shown on the fourth tab.
 *
 * Read-only by design: `public.sponsored_listings` has no insert policy, so a
 * placement is sold through the operator and this device only mirrors it. There
 * is nothing to push and therefore no retry queue.
 *
 * Two rules the tab depends on:
 *
 *  - a placement with no craftsman row behind it is not written. The card would
 *    have no name, no phone and no badge, so it would be an empty rectangle
 *    paying for space;
 *  - the local cache is pruned only after a complete page walk. A partial pull
 *    means the rows it did not mention are unknown, not gone.
 */
class SponsoredListingSync(
    private val dao: SponsoredListingDao,
    private val api: SupabaseApi?
) {

    suspend fun refresh(): SyncResult {
        val supabaseApi = api ?: return SyncResult.NotConfigured
        return runCatching {
            val seen = mutableListOf<String>()
            Pagination.walk(
                fetch = { limit, offset ->
                    supabaseApi.getLiveSponsoredListings(limit = limit, offset = offset)
                },
                onPage = { page ->
                    val rows = page.mapNotNull { it.toLocal() }
                    if (rows.isNotEmpty()) dao.insertAll(rows)
                    seen += rows.map { it.id }
                },
                onComplete = {
                    dao.deleteNotIn(seen)
                }
            )
            SyncResult.Success(seen.size)
        }.getOrElse { error ->
            SyncResult.Failed(
                message = error.message ?: "sponsored listings pull failed",
                httpCode = (error as? retrofit2.HttpException)?.code()
            )
        }
    }

    /**
     * Turns a server row into the cached one, or null when it cannot be drawn.
     *
     * `wilaya_code` on the placement is text on the server (`"16"`) while the
     * craftsman column is an integer in the local model, so both are normalised
     * here rather than at the call sites.
     */
    private fun RemoteSponsoredListing.toLocal(): SponsoredListingEntity? {
        val craft = craftsmen ?: return null
        if (id.isBlank() || craftsman_id.isBlank() || craft.name.isBlank()) return null
        val tier = when (tier) {
            SponsoredListingEntity.TIER_WILAYA -> SponsoredListingEntity.TIER_WILAYA
            else -> SponsoredListingEntity.TIER_NATIONAL
        }
        return SponsoredListingEntity(
            id = id,
            craftsmanId = craftsman_id,
            tier = tier,
            // A national placement carries no wilaya; a wilaya placement without
            // one cannot be placed, so it is dropped rather than shown everywhere.
            wilayaCode = when {
                tier == SponsoredListingEntity.TIER_NATIONAL -> null
                wilaya_code.isNullOrBlank() -> return null
                else -> wilaya_code.trim()
            },
            startsAt = IsoTimestamp.parse(starts_at) ?: 0L,
            endsAt = IsoTimestamp.parse(ends_at) ?: 0L,
            craftsmanName = craft.name.trim().take(80),
            categoryKey = craft.category_key.trim().ifBlank { "BUILDER" },
            craftsmanWilayaCode = AlgeriaWilayas.normalizeCode(craft.wilaya_code.toIntOrNull() ?: 0),
            ratingScore = craft.rating_score.coerceIn(0.0, 10.0),
            ratingCount = craft.rating_count.coerceAtLeast(0),
            isVerified = craft.is_verified,
            phone = craft.phone.trim(),
            whatsapp = craft.whatsapp?.trim().orEmpty(),
            description = craft.description.trim().take(1_000),
            yearsExperience = craft.years_experience.coerceIn(0, 80)
        )
    }
}
