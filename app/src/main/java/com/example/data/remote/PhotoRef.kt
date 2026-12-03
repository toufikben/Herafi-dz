package com.example.data.remote

/**
 * Decides whether a stored photo reference already lives on the server or is
 * still a local file waiting for the retry pass.
 *
 * This used to be `it.startsWith("http")`. That was correct while
 * `SupabaseStorage.upload` returned a public URL, but 016 made the bucket
 * private and upload now returns the object path
 * (`{userId}/{requestId}/{file}.jpg`). A path does not start with `http`, so
 * every successful upload was classified as a pending local file: the request
 * reached the server with an empty `image_urls`, and the retry pass then tried
 * to re-upload a file named `{userId}/{requestId}/photo.jpg`, which never
 * existed on disk. The photos vanished.
 *
 * The rule here is the inverse and is safe in both directions: a reference is
 * local only if it names a local resource (a filesystem path or a local URI
 * scheme). Anything else — an object path, a public URL, an authenticated URL —
 * is already on the server.
 */
object PhotoRef {

    private val localPrefixes = listOf(
        "content://",
        "file://",
        "android.resource://"
    )

    /**
     * @return true when [ref] points at an object already stored on the server.
     */
    fun isRemote(ref: String): Boolean {
        val value = ref.trim()
        if (value.isEmpty()) return false
        if (localPrefixes.any { value.startsWith(it, ignoreCase = true) }) return false

        // Absolute filesystem paths: `/data/user/0/...` on Android, `C:\...` on
        // Windows, `\\server\share` on a UNC path.
        if (value.startsWith("/") || value.startsWith("\\\\")) return false
        if (value.length >= 3 && value[1] == ':' && (value[2] == '\\' || value[2] == '/')) {
            return false
        }

        // A bare relative filename such as `photo.jpg` is a leftover local name,
        // not an object path: real object paths always carry the two folders that
        // the storage policy reads (`{userId}/{requestId}/`).
        return value.count { it == '/' } >= 2 || value.contains("://")
    }
}
