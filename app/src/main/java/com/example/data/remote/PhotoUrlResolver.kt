package com.example.data.remote

/**
 * Resolves a stored photo value into a URL Coil can load.
 *
 * Since 016 the `request-photos` bucket is private, so a stored value is an
 * object path (`{userId}/{requestId}/{file}.jpg`), not a URL. Display code used
 * to hand that path straight to Coil, which cannot fetch it — the photos would
 * silently stop rendering.
 *
 * The app now reads through the authenticated storage endpoint, which requires
 * the session credentials. Coil is configured with an interceptor that adds them
 * (see `HerafiApplication`), so nothing is signed per image and no link expires
 * while the screen is open.
 *
 * Kept as a plain object with no Android dependency so the rule is unit-testable:
 * local previews pass through untouched, legacy public links are rewritten to
 * the authenticated endpoint, and blank input yields null rather than a broken
 * image request.
 */
object PhotoUrlResolver {

    const val BUCKET = "request-photos"
    private const val PUBLIC_MARKER = "/object/public/$BUCKET/"
    private const val AUTHENTICATED_MARKER = "/object/authenticated/$BUCKET/"

    private val localSchemes = listOf("content://", "file://", "android.resource://")

    /**
     * @param stored whatever the row holds: a stored object path, a legacy
     *   public URL, a local preview URI, or an already-resolved URL.
     * @param baseUrl the Supabase project URL, e.g. `https://xyz.supabase.co`.
     */
    fun resolve(stored: String?, baseUrl: String): String? {
        if (stored.isNullOrBlank()) return null
        if (localSchemes.any { stored.startsWith(it) }) return stored

        val base = baseUrl.trim().trimEnd('/')

        // Already pointed at the authenticated endpoint.
        if (stored.contains(AUTHENTICATED_MARKER)) return stored

        // A legacy permanent public URL. The bucket is private now, so it would
        // 400; rewrite it to the authenticated endpoint instead of showing a gap.
        if (stored.contains(PUBLIC_MARKER)) {
            val path = stored.substringAfter(PUBLIC_MARKER).substringBefore('?')
            return if (path.isBlank()) null else "$base/storage/v1/object/authenticated/$BUCKET/$path"
        }

        // A bare path: build the authenticated URL.
        if (!stored.startsWith("http://") && !stored.startsWith("https://")) {
            if (base.isBlank()) return null
            return "$base/storage/v1/object/authenticated/$BUCKET/${stored.trimStart('/')}"
        }

        // Some other absolute URL (already resolved, or a third-party avatar).
        return stored
    }
}
