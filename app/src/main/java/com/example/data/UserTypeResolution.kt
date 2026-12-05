package com.example.data

/**
 * Decides the local `userType` for an account, preferring what the server knows.
 *
 * `mergeRemoteUser()` used to resolve the type from `user_metadata`, falling
 * back to a caller-supplied default. `loginUser()` passed `"CLIENT"`, so:
 *
 *   - a craftsman signing in with an email and password was treated as a
 *     customer on that device, and his inbox and profile editor disappeared;
 *   - worse, `ensureRemoteProfile()` immediately upserted the profile with
 *     `role = customer`, because it derives the role from that same guessed
 *     type. One email sign-in could downgrade a craftsman's server profile.
 *
 * The `profiles.role` column is the authoritative answer and the owner may read
 * his own row. Metadata and any existing local row come next; the caller's
 * default is the last resort.
 */
internal object UserTypeResolution {

    const val CRAFTSMAN = "CRAFTSMAN"
    const val CLIENT = "CLIENT"
    const val ADMIN = "ADMIN"

    fun resolve(
        serverProfileRole: String?,
        metadataType: String?,
        existingLocalType: String?,
        fallback: String?
    ): String {
        val chosen = listOf(serverProfileRole, metadataType, existingLocalType, fallback)
            .firstOrNull { !it.isNullOrBlank() }
            ?.trim()
            ?.uppercase()
        // `profiles.role` spells the customer as `customer`; the app's own value
        // for that role has always been `CLIENT`.
        return when (chosen) {
            CRAFTSMAN -> CRAFTSMAN
            ADMIN -> ADMIN
            else -> CLIENT
        }
    }
}
