package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [CraftsmanEntity::class, ReviewEntity::class, BookmarkEntity::class, UserEntity::class, ServiceRequestEntity::class, CustomerReviewEntity::class, SponsoredListingEntity::class],
    version = 16,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun craftsmanDao(): CraftsmanDao
    abstract fun userDao(): UserDao
    abstract fun serviceRequestDao(): ServiceRequestDao
    abstract fun customerReviewDao(): CustomerReviewDao
    abstract fun sponsoredListingDao(): SponsoredListingDao

    companion object {
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS service_requests (
                        id TEXT NOT NULL,
                        remoteId TEXT,
                        customerId TEXT NOT NULL,
                        craftsmanId TEXT,
                        categoryKey TEXT NOT NULL,
                        wilayaCode TEXT NOT NULL,
                        commune TEXT NOT NULL,
                        description TEXT NOT NULL,
                        status TEXT NOT NULL,
                        syncState TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(id)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS service_requests_customer_idx ON service_requests(customerId, createdAt)")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE service_requests ADD COLUMN imageUrls TEXT NOT NULL DEFAULT '[]'")
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE service_requests ADD COLUMN pendingPhotoPaths TEXT NOT NULL DEFAULT '[]'")
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // P2: verified two-way reviews. Legacy rows stay unverified and keep
                // their existing scores, so no data is lost.
                db.execSQL("ALTER TABLE reviews ADD COLUMN requestId TEXT")
                db.execSQL("ALTER TABLE reviews ADD COLUMN reviewerId TEXT")
                db.execSQL("ALTER TABLE reviews ADD COLUMN isVerified INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE reviews DROP COLUMN priceFairnessScore")
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS craftsmen_owner_idx ON craftsmen(ownerId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS craftsmen_available_idx ON craftsmen(isAvailable, ratingScore DESC)")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE service_requests ADD COLUMN customerDisplayName TEXT")
                db.execSQL("ALTER TABLE service_requests ADD COLUMN craftsmanName TEXT")
                db.execSQL("ALTER TABLE service_requests ADD COLUMN craftsmanPhone TEXT")
                db.execSQL("ALTER TABLE service_requests ADD COLUMN craftsmanRating REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE service_requests ADD COLUMN craftsmanCategory TEXT")
                db.execSQL("ALTER TABLE service_requests ADD COLUMN craftsmanWilaya TEXT")
                db.execSQL("ALTER TABLE service_requests ADD COLUMN isMine INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS service_requests_craftsman_idx ON service_requests(craftsmanId, createdAt)")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS craftsmen_category_idx ON craftsmen(categoryKey)")
                db.execSQL("CREATE INDEX IF NOT EXISTS craftsmen_wilaya_idx ON craftsmen(wilayaCode)")
                db.execSQL("CREATE INDEX IF NOT EXISTS craftsmen_rating_idx ON craftsmen(ratingScore DESC)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE service_requests ADD COLUMN clientRequestId TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE service_requests SET clientRequestId = id WHERE clientRequestId = ''")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS service_requests_client_request_idx ON service_requests(customerId, clientRequestId)")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Old local users contained plaintext passwords. They cannot be safely
                // converted without the original password, so require re-registration.
                db.execSQL("DROP TABLE IF EXISTS users")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS users (
                        id TEXT NOT NULL,
                        fullName TEXT NOT NULL,
                        email TEXT NOT NULL,
                        passwordHash TEXT NOT NULL,
                        passwordSalt TEXT NOT NULL,
                        userType TEXT NOT NULL,
                        phone TEXT NOT NULL,
                        wilayaCode INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL,
                        PRIMARY KEY(id)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // P2: craftsman -> customer reviews plus retry state for both directions.
                db.execSQL("ALTER TABLE reviews ADD COLUMN syncState TEXT NOT NULL DEFAULT 'synced'")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS customer_reviews (
                        id TEXT NOT NULL,
                        requestId TEXT NOT NULL,
                        customerId TEXT NOT NULL,
                        craftsmanId TEXT NOT NULL,
                        reviewerId TEXT NOT NULL,
                        scoreTen REAL NOT NULL,
                        clarity REAL,
                        punctuality REAL,
                        paymentReliability REAL,
                        respect REAL,
                        comment TEXT NOT NULL,
                        tagsCsv TEXT NOT NULL,
                        isVerified INTEGER NOT NULL DEFAULT 1,
                        timestamp INTEGER NOT NULL,
                        syncState TEXT NOT NULL DEFAULT 'synced',
                        PRIMARY KEY(id)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_customer_reviews_requestId_reviewerId ON customer_reviews(requestId, reviewerId)")
            }
        }

        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Room validates the schema on every open and compares the indices
                // of a table by name. A database created by Room for a v13 fresh
                // install carries the generated name
                // `index_service_requests_customerId_clientRequestId`, while the
                // names the entity now declares (and the ones the older migrations
                // create) are the explicit ones. Without this migration every
                // existing install fails to open with
                // "Migration didn't properly handle: service_requests".
                db.execSQL(
                    "DROP INDEX IF EXISTS index_service_requests_customerId_clientRequestId"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS service_requests_customer_idx " +
                        "ON service_requests(customerId, createdAt)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS service_requests_craftsman_idx " +
                        "ON service_requests(craftsmanId, createdAt)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS service_requests_client_request_idx " +
                        "ON service_requests(customerId, clientRequestId)"
                )
                // customer_reviews: the generated name and the migration name agree,
                // but recreate defensively so the set matches exactly on both paths.
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "index_customer_reviews_requestId_reviewerId " +
                        "ON customer_reviews(requestId, reviewerId)"
                )
            }
        }

        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // The price was removed from the product: the app never shows or
                // sends one, and a published rate made customers compare quotes
                // the platform cannot honour. SQLite DROP COLUMN needs 3.35 (not
                // available on older Android), so the table is rebuilt. Room
                // validates the table, and the craftsmen entity declares no
                // indices, so the rebuild creates none.
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS craftsmen_new (
                        id TEXT NOT NULL,
                        name TEXT NOT NULL,
                        categoryKey TEXT NOT NULL,
                        phone TEXT NOT NULL,
                        whatsapp TEXT NOT NULL,
                        wilayaCode INTEGER NOT NULL,
                        commune TEXT NOT NULL,
                        ratingScore REAL NOT NULL,
                        ratingCount INTEGER NOT NULL,
                        isVerified INTEGER NOT NULL,
                        yearsExperience INTEGER NOT NULL,
                        description TEXT NOT NULL,
                        skillsCsv TEXT NOT NULL,
                        isAvailable INTEGER NOT NULL,
                        avatarIndex INTEGER NOT NULL,
                        isUserCreated INTEGER NOT NULL,
                        distanceKmSimulated REAL NOT NULL,
                        ownerId TEXT,
                        PRIMARY KEY(id)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO craftsmen_new (
                        id, name, categoryKey, phone, whatsapp, wilayaCode, commune,
                        ratingScore, ratingCount, isVerified, yearsExperience,
                        description, skillsCsv, isAvailable, avatarIndex,
                        isUserCreated, distanceKmSimulated, ownerId
                    ) SELECT
                        id, name, categoryKey, phone, whatsapp, wilayaCode, commune,
                        ratingScore, ratingCount, isVerified, yearsExperience,
                        description, skillsCsv, isAvailable, avatarIndex,
                        isUserCreated, distanceKmSimulated, ownerId
                    FROM craftsmen
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE craftsmen")
                db.execSQL("ALTER TABLE craftsmen_new RENAME TO craftsmen")
                // DROP TABLE took the indices with it, which is exactly what this
                // needs: migrations 6→11 had created the rating index DESC, and
                // Room compares an index's sort order too, so keeping them would
                // fail validation against the plain indices the entity declares.
                // Recreating them here makes the migrated table identical to the
                // one a fresh install generates.
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS craftsmen_category_idx ON craftsmen(categoryKey)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS craftsmen_wilaya_idx ON craftsmen(wilayaCode)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS craftsmen_rating_idx ON craftsmen(ratingScore)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS craftsmen_owner_idx ON craftsmen(ownerId)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS craftsmen_available_idx ON craftsmen(isAvailable, ratingScore)")
            }
        }

        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // The sponsored tab is a read-only cache of paid placements. It is
                // a new table rather than a column on `craftsmen`: one craftsman
                // can hold a national slot and a wilaya slot at once, and the tab
                // outlives the listing it advertises.
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS sponsored_listings (
                        id TEXT NOT NULL,
                        craftsmanId TEXT NOT NULL,
                        tier TEXT NOT NULL,
                        wilayaCode TEXT,
                        startsAt INTEGER NOT NULL,
                        endsAt INTEGER NOT NULL,
                        craftsmanName TEXT NOT NULL,
                        categoryKey TEXT NOT NULL,
                        craftsmanWilayaCode INTEGER NOT NULL,
                        ratingScore REAL NOT NULL,
                        ratingCount INTEGER NOT NULL,
                        isVerified INTEGER NOT NULL,
                        phone TEXT NOT NULL,
                        whatsapp TEXT NOT NULL,
                        description TEXT NOT NULL,
                        yearsExperience INTEGER NOT NULL,
                        avatarIndex INTEGER NOT NULL,
                        PRIMARY KEY(id)
                    )
                    """.trimIndent()
                )
                // Same names Room derives from the entity: it compares them
                // literally when it validates a migrated database.
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS sponsored_tier_wilaya_idx " +
                        "ON sponsored_listings(tier, wilayaCode, endsAt)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS sponsored_craftsman_idx " +
                        "ON sponsored_listings(craftsmanId)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS sponsored_ends_idx " +
                        "ON sponsored_listings(endsAt)"
                )
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "herafi_dz_database.db"
                )
                    .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
