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
        val isOurProject = request.url.host == projectHost

        if (!isStorage || !isOurProject || anonKey.isBlank()) return chain.proceed(request)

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

        /**
         * Coil 2.x interceptors belong on its OkHttp client. Returns a builder with
         * the interceptor installed, so the caller owns when the loader is built.
         */
        fun installImageLoader(context: Context): ImageLoader {
            val repo = UserRepository(
                AppDatabase.getInstance(context.applicationContext).userDao(),
                context.applicationContext
            )
            val client = OkHttpClient.Builder()
                .addInterceptor(SupabaseImageAuthInterceptor(BuildConfig.SUPABASE_ANON_KEY) {
                    repo.getSupabaseAccessToken()
                })
                .build()
            return ImageLoader.Builder(context.applicationContext)
                .okHttpClient(client)
                .build()
        }
    }
}
