package com.example.data.remote

import android.content.Context
import com.example.BuildConfig
import com.example.data.db.AppDatabase
import com.example.data.UserRepository
import coil.ImageLoader
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response

/**
 * Adds the Supabase session credentials to image requests.
 *
 * Since 016 the `request-photos` bucket is private, so photos are read through
 * `/storage/v1/object/authenticated/...`, which requires the anon key and the
 * signed-in user's access token. Coil loads images on its own HTTP stack, so
 * without this interceptor every request photo would 400 and the thumbnails
 * would silently disappear.
 *
 * Only our own storage URLs are touched: credentials must never be attached to a
 * third-party host that happens to appear in an image URL.
 */
class SupabaseImageAuthInterceptor(
    private val anonKey: String,
    private val accessToken: () -> String?
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val isStorage = request.url.encodedPath.contains("/storage/v1/object/")

        if (!isStorage || !isOurProject(request.url.host) || anonKey.isBlank()) {
            return chain.proceed(request)
        }

        val builder = request.newBuilder().header("apikey", anonKey)
        accessToken()?.takeIf { it.isNotBlank() }?.let {
            builder.header("Authorization", "Bearer $it")
        }
        return chain.proceed(builder.build())
    }

    companion object {
        /** Derived from the build config so a different project is never authenticated. */
        val projectHost: String by lazy {
            runCatching {
                BuildConfig.SUPABASE_URL.trim()
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .trimEnd('/')
                    .substringBefore('/')
            }.getOrDefault("")
        }

        fun isOurProject(host: String?): Boolean =
            projectHost.isNotBlank() && host == projectHost

        /** Interceptor with the anon key and a token supplier. */
        fun create(accessToken: () -> String?) =
            SupabaseImageAuthInterceptor(BuildConfig.SUPABASE_ANON_KEY, accessToken)

        /**
         * Coil 2.x interceptors belong on its OkHttp client.
         *
         * The token supplier builds `UserRepository`, whose constructor opens
         * `EncryptedSharedPreferences` and therefore needs the Android keystore.
         * That is unavailable under Robolectric, so the repository is created
         * lazily on the first image request: application startup never touches it,
         * and unit tests that never load a photo never reach the keystore.
         */
        fun installImageLoader(context: Context): ImageLoader {
            val app = context.applicationContext
            val repo by lazy {
                UserRepository(AppDatabase.getInstance(app).userDao(), app)
            }
            val client = OkHttpClient.Builder()
                .addInterceptor(create { repo.getSupabaseAccessToken() })
                .build()
            return ImageLoader.Builder(app)
                .okHttpClient(client)
                .build()
        }
    }
}
