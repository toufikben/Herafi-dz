package com.example.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A craftsman listing in the local directory.
 *
 * The indices are declared here, and named explicitly, because Room compares
 * index names literally when it validates a migrated database. They existed
 * only as `CREATE INDEX` statements in migrations 6→11, so a rebuild of this
 * table (see `MIGRATION_14_15`) would have dropped them silently while a fresh
 * install never created them — the two paths must produce the same table.
 */
@Entity(
    tableName = "craftsmen",
    indices = [
        Index(value = ["categoryKey"], name = "craftsmen_category_idx"),
        Index(value = ["wilayaCode"], name = "craftsmen_wilaya_idx"),
        Index(value = ["ratingScore"], name = "craftsmen_rating_idx"),
        Index(value = ["ownerId"], name = "craftsmen_owner_idx"),
        Index(value = ["isAvailable", "ratingScore"], name = "craftsmen_available_idx")
    ]
)
data class CraftsmanEntity(
    @PrimaryKey val id: String,
    val name: String,
    val categoryKey: String,
    val phone: String,
    val whatsapp: String,
    val wilayaCode: Int,
    val commune: String,
    val ratingScore: Double, // Out of 10.0 (e.g., 9.4)
    val ratingCount: Int,
    val isVerified: Boolean = false,
    val yearsExperience: Int = 5,
    val description: String = "",
    val skillsCsv: String = "", // e.g. "Villa building,Tilework,Plaster"
    val isAvailable: Boolean = true,
    val avatarIndex: Int = 0,
    val isUserCreated: Boolean = false,
    val distanceKmSimulated: Double = 2.5,
    /** Supabase auth user that owns this profile, when it is user-created. */
    val ownerId: String? = null
)
