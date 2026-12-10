package com.example.data.remote

import com.example.BuildConfig
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Headers
import retrofit2.http.POST

@JsonClass(generateAdapter = true)
data class SupabaseSignUpRequest(
    val email: String,
    val password: String,
    val data: Map<String, String> = emptyMap()
)

@JsonClass(generateAdapter = true)
data class SupabaseSignInRequest(
    val email: String,
    val password: String
)

@JsonClass(generateAdapter = true)
data class SupabaseOtpRequest(
    val phone: String,
    @Json(name = "create_user") val createUser: Boolean = true
)

@JsonClass(generateAdapter = true)
data class SupabaseVerifyOtpRequest(
    val phone: String,
    val token: String,
    val type: String = "sms"
)

@JsonClass(generateAdapter = true)
data class SupabaseAuthIdentity(
    val id: String? = null
)

@JsonClass(generateAdapter = true)
data class SupabaseAuthUser(
    val id: String,
    val email: String? = null,
    // GoTrue injects non-string values here for dashboard/admin-created
    // users (email_verified is a JSON boolean). Map<String, String> made
    // Moshi throw JsonDataException on sign-in for every such account, so
    // values stay untyped and are stringified at the read site.
    @Json(name = "user_metadata") val userMetadata: Map<String, Any?>? = null,
    val identities: List<SupabaseAuthIdentity>? = null
)

@JsonClass(generateAdapter = true)
data class SupabaseAuthResponse(
    @Json(name = "access_token") val accessToken: String? = null,
    @Json(name = "refresh_token") val refreshToken: String? = null,
    val user: SupabaseAuthUser? = null
)

interface SupabaseAuthApi {
    @POST("signup")
    @Headers("Content-Type: application/json")
    suspend fun signUp(@Body request: SupabaseSignUpRequest): SupabaseAuthResponse

    @POST("token?grant_type=password")
    @Headers("Content-Type: application/json")
    suspend fun signIn(@Body request: SupabaseSignInRequest): SupabaseAuthResponse

    @POST("otp")
    @Headers("Content-Type: application/json")
    suspend fun requestSmsOtp(@Body request: SupabaseOtpRequest): retrofit2.Response<Unit>

    @POST("verify")
    @Headers("Content-Type: application/json")
    suspend fun verifySmsOtp(@Body request: SupabaseVerifyOtpRequest): SupabaseAuthResponse

    @GET("user")
    suspend fun getCurrentUser(): SupabaseAuthUser

    /** Exchanges a refresh token for a fresh access/refresh pair. */
    @POST("token?grant_type=refresh_token")
    @Headers("Content-Type: application/json")
    suspend fun refreshSession(
        @Body body: Map<String, String>
    ): SupabaseAuthResponse
}

private class SupabaseAuthHeadersInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        // Supabase's token endpoint accepts the current access token as a Bearer in
        // some configurations; never send a stale one from the app session here.
        val builder = chain.request().newBuilder()
            .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .addHeader("Accept", "application/json")
        SupabaseSessionBridge.tokenProvider?.invoke()?.let { token ->
            if (token.isNotBlank()) builder.addHeader("Authorization", "Bearer $token")
        }
        return chain.proceed(builder.build())
    }
}

object SupabaseAuthApiProvider {
    fun create(): SupabaseAuthApi? {
        val baseUrl = BuildConfig.SUPABASE_URL.trim().let {
            if (it.isBlank() || it.contains("YOUR_PROJECT_REF")) return null
            if (it.endsWith("/")) it else "$it/"
        }
        if (BuildConfig.SUPABASE_ANON_KEY.isBlank() || BuildConfig.SUPABASE_ANON_KEY.contains("YOUR_PUBLIC_ANON_KEY")) {
            return null
        }
        return Retrofit.Builder()
            .baseUrl("${baseUrl}auth/v1/")
            .client(
                OkHttpClient.Builder()
                    .addInterceptor(SupabaseAuthHeadersInterceptor())
                    .build()
            )
            .addConverterFactory(MoshiConverterFactory.create())
            .build()
            .create(SupabaseAuthApi::class.java)
    }
}
