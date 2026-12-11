package com.example.data.remote

import com.example.BuildConfig
import com.squareup.moshi.Json
import com.squareup.moshi.Moshi
import com.squareup.moshi.JsonClass
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Headers
import retrofit2.http.PATCH
import retrofit2.http.HTTP
import retrofit2.http.POST
import retrofit2.http.Query

/**
 * Read-only Supabase gateway for the migration phase.
 * Never use the service_role key in this client.
 */
interface SupabaseApi {
    @GET("rest/v1/craftsmen")
    @Headers("Accept-Profile: public")
    suspend fun getPublishedCraftsmen(
        @Query("status") status: String = "eq.published",
        @Query("select") select: String = "*",
        @Query("order") order: String = "rating_score.desc,id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): List<RemoteCraftsman>

    /**
     * Live sponsored placements, with the craftsman row embedded.
     *
     * The select is narrowed to the columns the card draws. Every field in
     * [RemoteSponsoredListing] therefore carries a default: Moshi treats a
     * non-default property as required, so a partial select without defaults
     * fails to decode.
     *
     * The window filter is repeated here as well as in the policy. The policy
     * already hides a dead row from every device, but a cached pull and this
     * query disagreeing for a few minutes would put an expired placement on
     * screen; asking for the live rows makes it agree with what the page draws.
     */
    @GET("rest/v1/sponsored_listings")
    @Headers("Accept-Profile: public")
    suspend fun getLiveSponsoredListings(
        @Query("select") select: String =
            "id,craftsman_id,tier,wilaya_code,starts_at,ends_at,is_active," +
                "craftsmen(name,category_key,wilaya_code,phone,whatsapp,description," +
                "years_experience,rating_score,rating_count,is_verified)",
        @Query("is_active") isActive: String = "eq.true",
        @Query("ends_at") endsAfter: String = "gt.now()",
        @Query("order") order: String = "tier.asc,ends_at.desc",
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0
    ): List<RemoteSponsoredListing>

    @GET("rest/v1/subscriptions")
    @Headers("Accept-Profile: public")
    suspend fun getMySubscription(
        // RLS already restricts this to the caller's own rows.
        @Query("select") select: String = "status,product_id,expires_at,auto_renew,updated_at",
        @Query("order") order: String = "expires_at.desc.nullslast",
        @Query("limit") limit: Int = 1
    ): List<RemoteSubscription>

    /** One-tap ad request from the craftsman's own profile (030). RLS forces
     *  craftsman_id to be a row the caller owns; any other insert is refused. */
    @POST("rest/v1/ad_requests")
    @Headers("Content-Profile: public", "Prefer: return=minimal")
    suspend fun createAdRequest(@Body body: AdRequestInsertBody)

    /**
     * Pending ad requests for the operator queue. RLS already restricts the
     * rows: everyone else sees only their own, the operator sees the queue.
     */
    @GET("rest/v1/ad_requests")
    @Headers("Accept-Profile: public")
    suspend fun getPendingAdRequests(
        @Query("select") select: String =
            "id,craftsman_id,tier,status,requested_at,created_at," +
                "craftsmen(name,phone,whatsapp,wilaya_code,category_key)",
        @Query("status") status: String = "eq.pending",
        @Query("order") order: String = "requested_at.asc",
        @Query("limit") limit: Int = 100
    ): List<RemoteAdRequest>

    /** Operator decisions (030). The RPCs re-check the operator email server-side. */
    @POST("rest/v1/rpc/approve_ad_request")
    suspend fun approveAdRequest(@Body body: Map<String, String>): String

    @POST("rest/v1/rpc/reject_ad_request")
    @Headers("Prefer: return=minimal")
    suspend fun rejectAdRequest(@Body body: Map<String, String>)

    /** Operator-only (admin flavor): creates the craftsman's auth account,
     *  directory row and optional paid placement server-side. The Edge
     *  Function re-checks the operator email from the JWT before writing. */
    @POST("functions/v1/admin-create-craftsman")
    suspend fun adminCreateCraftsman(@Body body: Map<String, Any>): AdminCreateResult

    /** Operator-only (admin flavor): manual placement sale for an existing
     *  craftsman. The RPC re-checks the operator email (032). */
    @POST("rest/v1/rpc/admin_create_sponsored_listing")
    suspend fun adminCreateListing(@Body body: Map<String, String>): String

    @POST("rest/v1/reviews")
    @Headers("Content-Profile: public", "Prefer: return=minimal")
    suspend fun createReview(
        @Body review: CreateReviewBody
    )

    @GET("rest/v1/reviews")
    @Headers("Accept-Profile: public")
    suspend fun getReviewsForCraftsman(
        @Query("craftsman_id") craftsmanId: String,
        @Query("select") select: String = "*",
        @Query("order") order: String = "created_at.desc,id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): List<RemoteReview>

    @POST("rest/v1/customer_reviews")
    @Headers("Content-Profile: public", "Prefer: return=minimal")
    suspend fun createCustomerReview(
        @Body review: CreateCustomerReviewBody
    )

    @GET("rest/v1/customer_reviews")
    @Headers("Accept-Profile: public")
    suspend fun getCustomerReviewsForUser(
        // Rows the signed-in user is either the author or the subject of, which is
        // exactly what the "customer reviews readable by parties" policy allows.
        // A plain filter cannot express this, and without this endpoint the whole
        // craftsman -> customer direction stayed on the device that wrote it.
        @Query("or") or: String,
        @Query("select") select: String = "*",
        @Query("order") order: String = "created_at.desc,id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): List<RemoteCustomerReview>

    /**
     * RemoteCustomerReview by craftsman, kept for the caller of the craftsman's
     * own profile. Not used while app display is server-owned.
     */
    @GET("rest/v1/customer_reviews")
    @Headers("Accept-Profile: public")
    suspend fun getCustomerReviewsForCraftsman(
        @Query("craftsman_id") craftsmanId: String,
        @Query("select") select: String = "*",
        @Query("order") order: String = "created_at.desc,id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): List<RemoteCustomerReview>

    @GET("rest/v1/craftsmen")
    @Headers("Accept-Profile: public")
    suspend fun getCraftsmanById(
        @Query("id") id: String,
        @Query("select") select: String = "*",
        @Query("limit") limit: Int = 1
    ): List<RemoteCraftsman>

    @GET("rest/v1/craftsmen")
    @Headers("Accept-Profile: public")
    suspend fun getCraftsmanForOwner(
        @Query("owner_id") ownerId: String,
        @Query("select") select: String = "*",
        @Query("limit") limit: Int = 1
    ): List<RemoteCraftsman>

    @POST("rest/v1/craftsmen")
    @Headers("Content-Profile: public", "Prefer: resolution=merge-duplicates, return=representation")
    suspend fun upsertOwnedCraftsman(
        @Body profile: UpsertCraftsmanBody
    ): List<RemoteCraftsman>

    @POST("rest/v1/profiles")
    @Headers("Content-Profile: public", "Prefer: resolution=merge-duplicates, return=representation")
    suspend fun upsertProfile(
        @Body profile: UpsertProfileBody
    ): List<RemoteProfile>

    @GET("rest/v1/service_requests")
    @Headers("Accept-Profile: public")
    suspend fun getServiceRequestsForCraftsman(
        @Query("craftsmen.owner_id") ownerFilter: String,
        @Query("select") select: String = "*,craftsmen!inner(id,name,phone,category_key,wilaya_code,commune,rating_score)",
        @Query("order") order: String = "created_at.desc,id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): List<RemoteServiceRequest>

    @GET("rest/v1/profiles")
    @Headers("Accept-Profile: public")
    suspend fun getProfiles(
        @Query("id") id: String,
        @Query("select") select: String = "*"
    ): List<RemoteProfile>

    @GET("rest/v1/service_requests")
    @Headers("Accept-Profile: public")
    suspend fun getServiceRequestsForCustomer(
        @Query("customer_id") customerId: String,
        // The customer has to see who he asked. `craftsmen` is a LEFT join here:
        // a request may legitimately have no craftsman yet, and an inner join
        // would drop it from the list entirely.
        @Query("select") select: String =
            "*,craftsmen(id,name,phone,category_key,wilaya_code,commune,rating_score)",
        @Query("order") order: String = "created_at.desc,id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): List<RemoteServiceRequest>

    @POST("rest/v1/service_requests")
    @Headers("Content-Profile: public", "Prefer: return=representation")
    suspend fun createServiceRequest(
        @Body request: CreateServiceRequestBody
    ): List<RemoteServiceRequest>

    @GET("rest/v1/service_requests")
    @Headers("Accept-Profile: public")
    suspend fun findServiceRequestByClientId(
        @Query("customer_id") customerId: String,
        @Query("client_request_id") clientRequestId: String,
        @Query("select") select: String = "*",
        @Query("limit") limit: Int = 1
    ): List<RemoteServiceRequest>

    @PATCH("rest/v1/service_requests")
    @Headers("Content-Profile: public", "Prefer: return=representation")
    suspend fun updateServiceRequestStatus(
        @Query("id") requestId: String,
        @Body body: UpdateServiceRequestStatusBody
    ): List<RemoteServiceRequest>

    @PATCH("rest/v1/service_requests")
    @Headers("Content-Profile: public", "Prefer: return=representation")
    suspend fun updateServiceRequestImages(
        @Query("id") requestId: String,
        @Body body: UpdateServiceRequestImagesBody
    ): List<RemoteServiceRequest>

    @PATCH("rest/v1/craftsmen")
    @Headers("Content-Profile: public", "Prefer: return=representation")
    suspend fun updateOwnedCraftsman(
        @Query("owner_id") ownerId: String,
        @Body body: UpsertCraftsmanBody
    ): List<RemoteCraftsman>

    @HTTP(method = "DELETE", path = "rest/v1/craftsmen", hasBody = false)
    @Headers("Content-Profile: public", "Prefer: return=minimal")
    suspend fun deleteOwnedCraftsman(
        @Query("owner_id") ownerId: String
    ): retrofit2.Response<Unit>

    /**
     * Generic authenticated request for Auth endpoints.
     * Supabase exposes `PUT /auth/v1/user` to update the current account; `POST` is not
     * routed and returns 405.
     */
    @HTTP(method = "PUT", path = "auth/v1/user", hasBody = true)
    suspend fun updateAuthUser(
        @Body body: Map<String, String>
    ): retrofit2.Response<Map<String, Any>>

    /** Exchanges a refresh token for a fresh access/refresh pair. */
    @POST("auth/v1/token?grant_type=refresh_token")
    @Headers("Content-Type: application/json")
    suspend fun refreshSession(
        @Body body: Map<String, String>
    ): SupabaseAuthResponse

    /**
     * Creates a confirmed email account without SMTP.
     *
     * `POST /auth/v1/signup` depends on the project's mailer: with the shared
     * built-in sender and `mailer_autoconfirm = false` it fails with
     * `over_email_send_rate_limit` for every real user. This RPC writes the
     * same `auth.users` / `auth.identities` rows GoTrue would (bcrypt password,
     * confirmed email) and the app then signs in with the password grant.
     */
    @POST("rest/v1/rpc/register_email_account")
    @Headers("Content-Type: application/json", "Accept-Profile: public", "Content-Profile: public")
    suspend fun registerEmailAccount(
        @Body body: RegisterEmailAccountRequest
    ): RegisterEmailAccountResult
}

@JsonClass(generateAdapter = true)
data class RegisterEmailAccountRequest(
    @Json(name = "p_email") val email: String,
    @Json(name = "p_password") val password: String,
    @Json(name = "p_full_name") val fullName: String,
    @Json(name = "p_user_type") val userType: String,
    @Json(name = "p_phone") val phone: String? = null,
    @Json(name = "p_wilaya_code") val wilayaCode: Int? = null
)

/**
 * The RPC returns HTTP 200 with `ok = false` for a rejected sign-up, so a
 * duplicate address is a normal result rather than an exception.
 */
@JsonClass(generateAdapter = true)
data class RegisterEmailAccountResult(
    val ok: Boolean = false,
    val error: String? = null,
    val id: String? = null,
    val email: String? = null
)

@JsonClass(generateAdapter = true)
data class UpdateServiceRequestImagesBody(
    val image_urls: List<String>
)

@JsonClass(generateAdapter = true)
data class UpdateServiceRequestStatusBody(
    val status: String
)

/**
 * A row from `public.craftsmen`.
 *
 * Every field carries a default, because the table is fetched with partial
 * `select`s. `getCraftsmanForOwner()` is called with `select = "id"` and the
 * caller only reads `id`. Moshi treats a constructor parameter without a default
 * as required, so the seventeen strictly-typed fields here made decoding
 * `[{"id": "..."}]` throw `Required value 'owner_id' missing`, and the
 * `runCatching` around it turned that into an empty list.
 */
@JsonClass(generateAdapter = true)
data class RemoteCraftsman(
    val id: String,
    val owner_id: String? = null,
    val name: String = "",
    val category_key: String = "BUILDER",
    val wilaya_code: String = "0",
    val commune: String = "",
    val phone: String = "",
    val whatsapp: String? = null,
    val description: String = "",
    val years_experience: Int = 0,
    val skills_csv: String = "",
    val is_verified: Boolean = false,
    val status: String = "pending",
    val rating_score: Double = 0.0,
    val rating_count: Int = 0,
    val is_available: Boolean = true
)

@JsonClass(generateAdapter = true)
data class RemoteSponsoredListing(
    val id: String = "",
    val craftsman_id: String = "",
    val tier: String = "national",
    val wilaya_code: String? = null,
    val starts_at: String? = null,
    val ends_at: String? = null,
    val is_active: Boolean = true,
    /**
     * The embedded craftsman row, or null when PostgREST returned the placement
     * without it (an RLS-hidden row, or a listing whose craftsman was deleted).
     * A card with no name behind it is not rendered.
     */
    val craftsmen: RemoteSponsoredCraftsman? = null
)

/**
 * The craftsman columns a sponsored card draws.
 *
 * Separate from [RemoteCraftsman] because the embedded select is narrower: a
 * default on every property is what lets Moshi decode a partial row.
 */
@JsonClass(generateAdapter = true)
data class RemoteSponsoredCraftsman(
    val name: String = "",
    val category_key: String = "BUILDER",
    val wilaya_code: String = "0",
    val phone: String = "",
    val whatsapp: String? = null,
    val description: String = "",
    val years_experience: Int = 0,
    val rating_score: Double = 0.0,
    val rating_count: Int = 0,
    /** The server's verdict, never the placement's. */
    val is_verified: Boolean = false
)

@JsonClass(generateAdapter = true)
data class CreateReviewBody(
    val id: String,
    val craftsman_id: String,
    val reviewer_id: String,
    val score_ten: Double,
    val comment: String,
    val reviewer_name: String? = null,
    val request_id: String? = null,
    /** False for legacy imports; true only for a completed request review. */
    val is_verified: Boolean = false
)

@JsonClass(generateAdapter = true)
data class RemoteReview(
    val id: String,
    val craftsman_id: String,
    val reviewer_id: String,
    val score_ten: Double,
    val comment: String,
    val created_at: String,
    /** Optional: present only after the reviews table gains the column. */
    val reviewer_name: String? = null,
    val request_id: String? = null,
    val quality_score: Double? = null,
    val punctuality_score: Double? = null,
    val communication_score: Double? = null,
    val professionalism_score: Double? = null,
    val tags: List<String>? = null,
    val is_verified: Boolean = false
)

@JsonClass(generateAdapter = true)
data class UpsertCraftsmanBody(
    val owner_id: String,
    val name: String,
    val category_key: String,
    val wilaya_code: String,
    val commune: String,
    val phone: String,
    val whatsapp: String? = null,
    val description: String = "",
    val years_experience: Int = 0,
    val skills_csv: String = "",
    val status: String = "pending",
    val is_available: Boolean = true
)

@JsonClass(generateAdapter = true)
data class UpsertProfileBody(
    val id: String,
    val display_name: String,
    val phone: String? = null,
    val role: String = "customer"
)

/**
 * A row from `public.profiles`.
 *
 * Both fields a partial `select` can leave out carry defaults. PostgREST returns
 * exactly the columns asked for, and the customer-name lookup asks for
 * `id,display_name` only: with `role` (and a nullable `display_name`) declared as
 * required, Moshi threw `Required value 'role' missing` on every row and the
 * lookup's `getOrDefault(emptyMap())` swallowed it — every incoming request
 * stayed anonymous and nothing in the logs said why.
 */
@JsonClass(generateAdapter = true)
data class RemoteProfile(
    val id: String,
    val display_name: String? = null,
    val phone: String? = null,
    val role: String = "customer"
)

@JsonClass(generateAdapter = true)
data class CreateServiceRequestBody(
    val id: String,
    val client_request_id: String,
    val customer_id: String,
    val craftsman_id: String?,
    val category_key: String,
    val wilaya_code: String,
    val commune: String,
    val description: String,
    val status: String = "open",
    val image_urls: List<String>? = null
)

@JsonClass(generateAdapter = true)
data class RemoteServiceRequest(
    val id: String,
    val client_request_id: String? = null,
    val customer_id: String,
    val craftsman_id: String? = null,
    val category_key: String,
    val wilaya_code: String,
    val commune: String,
    val description: String,
    val status: String,
    val created_at: String? = null,
    val updated_at: String? = null,
    val image_urls: List<String>? = null,
    /**
     * The joined craftsman row. PostgREST names an embedded resource after the
     * table it comes from, so the key is `craftsmen`; without this `@Json` name
     * Moshi looked for `craftsmanPayload`, never found it, and every request
     * arrived with no craftsman attached.
     */
    @Json(name = "craftsmen") val craftsmanPayload: EmbeddedCraftsman? = null,
    /** Present only on queries that alias the column; not a real table column. */
    val craftsman_name: String? = null
)

@JsonClass(generateAdapter = true)
data class EmbeddedCraftsman(
    val id: String,
    val name: String = "",
    val phone: String = "",
    val category_key: String = "BUILDER",
    val wilaya_code: String = "0",
    val commune: String = "",
    val rating_score: Double = 0.0
)

/**
 * Bridge between the OkHttp layer and the session store.
 *
 * `UserRepository` registers the two lambdas at construction time, so the interceptor can
 * read the freshest token and renew an expired one without depending on the repository
 * (which would create a cycle).
 */
/** Operator (the person who approves ad requests) — client-side gate only;
 *  the server re-checks this email inside the approval RPCs (030). */
const val OPERATOR_EMAIL = "www.toufik.bendjeddah@gmail.com"

fun isOperatorEmail(email: String?): Boolean =
    email?.trim()?.equals(OPERATOR_EMAIL, ignoreCase = true) == true

object SupabaseSessionBridge {
    @Volatile
    var tokenProvider: (() -> String?)? = null

    @Volatile
    var tokenRefresher: (suspend () -> Boolean)? = null

    /** Refreshes the session and returns the new access token, or null on failure. */
    fun refreshTokenBlocking(): String? = runBlocking {
        val refreshed = runCatching { tokenRefresher?.invoke() == true }.getOrDefault(false)
        if (refreshed) tokenProvider?.invoke() else null
    }
}

private class SupabaseHeadersInterceptor(
    private val accessToken: String?
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val builder = chain.request().newBuilder()
            .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .addHeader("Accept", "application/json")
        // Prefer the live token so a renewal performed elsewhere is picked up.
        val liveToken = SupabaseSessionBridge.tokenProvider?.invoke()
        val effectiveToken = liveToken?.takeIf { it.isNotBlank() } ?: accessToken
        if (!effectiveToken.isNullOrBlank()) {
            builder.addHeader("Authorization", "Bearer $effectiveToken")
        }
        val response = chain.proceed(builder.build())

        // A single retry after renewing an expired token. Anything else is returned as-is
        // so callers keep their existing error handling.
        if (response.code != 401 || effectiveToken.isNullOrBlank()) return response
        if (chain.request().url.encodedPath.contains("auth/v1/token")) return response

        val renewed = SupabaseSessionBridge.refreshTokenBlocking() ?: return response
        response.close()
        return chain.proceed(
            chain.request().newBuilder()
                .removeHeader("Authorization")
                .addHeader("Authorization", "Bearer $renewed")
                .build()
        )
    }
}

object SupabaseApiProvider {
    fun create(accessToken: String? = null): SupabaseApi? {
        val baseUrl = BuildConfig.SUPABASE_URL.trim().let {
            if (it.isBlank() || it.contains("YOUR_PROJECT_REF")) return null
            if (it.endsWith("/")) it else "$it/"
        }
        if (BuildConfig.SUPABASE_ANON_KEY.isBlank() || BuildConfig.SUPABASE_ANON_KEY.contains("YOUR_PUBLIC_ANON_KEY")) {
            return null
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(SupabaseHeadersInterceptor(accessToken))
            .build()
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(
                MoshiConverterFactory.create(
                    Moshi.Builder()
                        .addLast(KotlinJsonAdapterFactory())
                        .build()
                )
            )
            .build()
            .create(SupabaseApi::class.java)
    }
}

/** Latest subscription row for the signed-in craftsman, as written by the
 * verify-play-purchase Edge Function. Absent row = never subscribed. */
@JsonClass(generateAdapter = true)
data class RemoteSubscription(
    val status: String = "expired",
    val product_id: String = "",
    val expires_at: String? = null,
    val auto_renew: Boolean = false,
    val updated_at: String? = null
)

/** Body of an ad request (030). Only the owned craftsman row + tier: every
 *  display field is read back from that row, never trusted from the client. */
@JsonClass(generateAdapter = true)
data class AdRequestInsertBody(
    val craftsman_id: String,
    val tier: String
)

/** Result of the admin-create-craftsman Edge Function (admin flavor). */
@JsonClass(generateAdapter = true)
data class AdminCreateResult(
    val user_id: String = "",
    val craftsman_id: String = "",
    val listing_id: String? = null
)

/** One pending ad request in the operator queue (030). */
@JsonClass(generateAdapter = true)
data class RemoteAdRequest(
    val id: String = "",
    val craftsman_id: String = "",
    val tier: String = "wilaya",
    val status: String = "pending",
    val requested_at: String? = null,
    val created_at: String? = null,
    val craftsmen: RemoteSponsoredCraftsman? = null
)
