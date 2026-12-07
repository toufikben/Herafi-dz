package com.example.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A paid placement, cached locally so the fourth tab opens without a network.
 *
 * The row mirrors `public.sponsored_listings` and is read-only on the device: the
 * table is sold through the operator, never written by a client, so nothing here
 * ever leaves as an upload. That is why there is no `syncState` — there is no
 * write to queue.
 *
 * `craftsmanName`, `categoryKey`, `wilayaCode` and `ratingScore` are denormalised
 * copies of the joined craftsman row. PostgREST returns them embedded, and the
 * page draws a card per placement; reading them back through a join on every
 * recomposition would touch two tables for data that only changes when the
 * craftsman edits his profile, which the next sync overwrites anyway.
 *
 * The badge shown on a card is `isVerified`, and it is copied from
 * `craftsmen.is_verified` — never set from the placement. A paid slot buys rank,
 * not trust.
 */
@Entity(
    tableName = "sponsored_listings",
    indices = [
        Index(value = ["tier", "wilayaCode", "endsAt"], name = "sponsored_tier_wilaya_idx"),
        Index(value = ["craftsmanId"], name = "sponsored_craftsman_idx"),
        Index(value = ["endsAt"], name = "sponsored_ends_idx")
    ]
)
data class SponsoredListingEntity(
    @PrimaryKey val id: String,
    val craftsmanId: String,
    /** `national` or `wilaya`; the server constrains the set. */
    val tier: String,
    /** Null for a national placement. */
    val wilayaCode: String? = null,
    val startsAt: Long = 0L,
    val endsAt: Long = 0L,
    val craftsmanName: String = "",
    val categoryKey: String = "",
    val craftsmanWilayaCode: Int = 0,
    val ratingScore: Double = 0.0,
    val ratingCount: Int = 0,
    val isVerified: Boolean = false,
    val phone: String = "",
    val whatsapp: String = "",
    val description: String = "",
    val yearsExperience: Int = 0,
    /** The craftsman row behind the placement, when the join returned it. */
    val avatarIndex: Int = 0
) {
    companion object {
        const val TIER_NATIONAL = "national"
        const val TIER_WILAYA = "wilaya"
    }
}
