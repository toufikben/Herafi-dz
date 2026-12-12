package com.example.data

import android.content.Context
import android.util.Log
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.data.db.UserDao
import com.example.data.db.UserEntity
import com.example.data.remote.SupabaseAuthApi
import com.example.data.remote.SupabaseAuthApiProvider
import com.example.data.remote.SupabaseSessionBridge
import com.example.data.remote.SupabaseApiProvider
import com.example.data.remote.SupabaseOtpRequest
import com.example.data.remote.SupabaseSignInRequest
import com.example.data.remote.SupabaseVerifyOtpRequest
import com.example.data.remote.UpsertProfileBody
import java.io.IOException
import java.util.Locale
import java.util.UUID
import retrofit2.HttpException

sealed class AuthResult {
    data class Success(val user: UserEntity) : AuthResult()
    data class EmailConfirmationRequired(
        val email: String,
        val userType: String,
        val userId: String
    ) : AuthResult()
    data class Error(val messageKey: String) : AuthResult()
}

class UserRepository(
    private val userDao: UserDao,
    context: Context
) {
    private val legacyPrefs: SharedPreferences = context.getSharedPreferences(
        "herafi_user_session",
        Context.MODE_PRIVATE
    )
    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        "herafi_user_session_secure",
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )
    private val supabaseAuth: SupabaseAuthApi? = SupabaseAuthApiProvider.create()

    init {
        migrateLegacySession()
        // Let the OkHttp interceptor read the live token and renew it on 401.
        SupabaseSessionBridge.tokenProvider = { getSupabaseAccessToken() }
        SupabaseSessionBridge.tokenRefresher = { refreshSession() }
    }

    private fun migrateLegacySession() {
        if (prefs.getString("current_user_id", null) != null) return
        val userId = legacyPrefs.getString("current_user_id", null) ?: return
        prefs.edit()
            .putString("current_user_id", userId)
            .putString("supabase_access_token", legacyPrefs.getString("supabase_access_token", null))
            .putString("supabase_refresh_token", legacyPrefs.getString("supabase_refresh_token", null))
            .apply()
        legacyPrefs.edit()
            .remove("current_user_id")
            .remove("supabase_access_token")
            .remove("supabase_refresh_token")
            .apply()
    }

    suspend fun registerUser(
        fullName: String,
        email: String,
        password: String,
        userType: String = "CLIENT",
        phone: String = "",
        wilayaCode: Int = 16
    ): AuthResult {
        val trimmedName = fullName.trim()
        val trimmedEmail = email.trim().lowercase()
        if (trimmedName.isBlank()) return AuthResult.Error("error_name_empty")
        if (trimmedEmail.isBlank() || !isValidEmail(trimmedEmail)) {
            return AuthResult.Error("error_invalid_email")
        }
        if (password.length < 8) return AuthResult.Error("error_password_too_short")

        // Supabase is authoritative when configured. A stale local row from a
        // previous interrupted sign-up must not block a new cloud registration.
        val existing = userDao.getUserByEmail(trimmedEmail)
        val api = SupabaseApiProvider.create()
        if (api != null) {
            val result = runCatching {
                api.registerEmailAccount(
                    com.example.data.remote.RegisterEmailAccountRequest(
                        email = trimmedEmail,
                        password = password,
                        fullName = trimmedName,
                        userType = userType,
                        phone = phone.trim().ifBlank { null },
                        wilayaCode = wilayaCode
                    )
                )
            }.getOrElse { throwable ->
                return AuthResult.Error(classifyAuthError(throwable, isSignIn = false))
            }
            if (!result.ok) {
                return AuthResult.Error(
                    when (result.error) {
                        "email_taken" -> "error_email_already_registered"
                        "invalid_email" -> "error_invalid_email"
                        "weak_password" -> "error_password_too_short"
                        else -> "error_auth_unknown"
                    }
                )
            }
            // The account exists now. Sign in through GoTrue so the app holds a
            // real session and the server decides the role; `registerUser` used
            // to read the access token out of the sign-up response, which is
            // empty while email confirmation is enabled.
            return loginUser(trimmedEmail, password)
        }

        if (existing != null) {
            return AuthResult.Error("error_email_already_registered")
        }

        val salt = PasswordHasher.newSalt()
        val newUser = UserEntity(
            id = UUID.randomUUID().toString(),
            fullName = trimmedName,
            email = trimmedEmail,
            passwordHash = PasswordHasher.hash(password, salt),
            passwordSalt = salt,
            userType = userType,
            phone = phone.trim(),
            wilayaCode = wilayaCode
        )

        userDao.insertUser(newUser)
        saveSession(newUser.id)
        return AuthResult.Success(newUser)
    }

    suspend fun loginUser(email: String, password: String): AuthResult {
        val trimmedEmail = email.trim().lowercase()
        if (trimmedEmail.isBlank() || !isValidEmail(trimmedEmail)) {
            return AuthResult.Error("error_invalid_email")
        }
        if (password.isBlank()) return AuthResult.Error("error_password_empty")

        val authApi = supabaseAuth
        if (authApi != null) {
            val remote = runCatching {
                authApi.signIn(SupabaseSignInRequest(trimmedEmail, password))
            }.getOrElse { throwable ->
                return AuthResult.Error(classifySignInError(throwable))
            }
            val remoteUser = remote.user ?: return AuthResult.Error("error_user_not_found")
            // Store the new session before reading anything else: the API client
            // prefers the live stored token, so with the previous account's token
            // still in place the profile read was authorized as the wrong user.
            saveSession(remoteUser.id, remote.accessToken, remote.refreshToken)
            val serverRole = fetchServerProfileRole(remote.accessToken, remoteUser.id)
            val user = mergeRemoteUser(
                remoteUser = remoteUser,
                fallbackEmail = trimmedEmail,
                fallbackName = trimmedEmail.substringBefore("@"),
                fallbackType = "CLIENT",
                fallbackPhone = "",
                fallbackWilaya = 16,
                serverProfileRole = serverRole
            )
            ensureRemoteProfile(user)
            return AuthResult.Success(user)
        }

        val user = userDao.getUserByEmail(trimmedEmail)
            ?: return AuthResult.Error("error_user_not_found")

        if (!PasswordHasher.verify(password, user.passwordSalt, user.passwordHash)) {
            return AuthResult.Error("error_incorrect_password")
        }

        saveSession(user.id)
        return AuthResult.Success(user)
    }

    /** Requests a one-time SMS code through Supabase Auth. Returns null on success. */
    suspend fun requestPhoneOtp(phone: String): String? {
        val normalizedPhone = normalizePhone(phone) ?: return "error_invalid_phone"
        val authApi = supabaseAuth ?: return "error_auth_not_configured"
        return try {
            val response = authApi.requestSmsOtp(SupabaseOtpRequest(phone = normalizedPhone))
            if (response.isSuccessful) null else "error_auth_server"
        } catch (throwable: Throwable) {
            classifyAuthError(throwable, isSignIn = true)
        }
    }

    /** Verifies an SMS code, persists the authenticated user locally, and stores the Supabase session. */
    suspend fun verifyPhoneOtp(
        phone: String,
        token: String,
        fullName: String = "",
        userType: String = "CLIENT",
        wilayaCode: Int = 16
    ): AuthResult {
        val normalizedPhone = normalizePhone(phone) ?: return AuthResult.Error("error_invalid_phone")
        if (!token.matches(Regex("[0-9]{6}"))) return AuthResult.Error("error_invalid_otp")
        val authApi = supabaseAuth ?: return AuthResult.Error("error_auth_not_configured")
        val remote = runCatching {
            authApi.verifySmsOtp(SupabaseVerifyOtpRequest(phone = normalizedPhone, token = token))
        }.getOrElse { throwable -> return AuthResult.Error(classifyAuthError(throwable, isSignIn = true)) }
        val remoteUser = remote.user ?: return AuthResult.Error("error_auth_unknown")
        // Same ordering as the email path: the session must be the new one
        // before the profile read, or it is authorized as the previous account.
        saveSession(remoteUser.id, remote.accessToken, remote.refreshToken)
        val serverRole = fetchServerProfileRole(remote.accessToken, remoteUser.id)
        val user = mergeRemoteUser(
            remoteUser = remoteUser,
            fallbackEmail = "$normalizedPhone@phone.herafi.local",
            fallbackName = fullName.trim().ifBlank { normalizedPhone },
            fallbackType = userType,
            fallbackPhone = normalizedPhone,
            fallbackWilaya = wilayaCode,
            serverProfileRole = serverRole
        )
        ensureRemoteProfile(user)
        return AuthResult.Success(user)
    }

    /**
     * Reconciles the Supabase user with the local Room row on every login/OTP.
     * `user_metadata` is authoritative for profile fields; a name changed on the server
     * must show up locally after the next sign-in. Local password fields are preserved.
     */
    private suspend fun mergeRemoteUser(
        remoteUser: com.example.data.remote.SupabaseAuthUser,
        fallbackEmail: String,
        fallbackName: String,
        fallbackType: String,
        fallbackPhone: String,
        fallbackWilaya: Int,
        /**
         * The role the server profile actually holds, when it could be read.
         *
         * Without this the type came from `user_metadata` or the caller's
         * default, and `loginUser()` passed `"CLIENT"`: a craftsman who signed
         * in by email was treated as a customer and `ensureRemoteProfile()`
         * then rewrote his server profile to `role = customer`.
         */
        serverProfileRole: String? = null
    ): UserEntity {
        // Stringify once here: user_metadata can carry non-strings
        // (email_verified boolean on dashboard-created users); every read
        // below wants text.
        val metadata = remoteUser.userMetadata.orEmpty()
            .mapValues { (_, value) -> value?.toString() }
        val existing = userDao.getUserById(remoteUser.id)
        val resolvedType = UserTypeResolution.resolve(
            serverProfileRole = serverProfileRole,
            metadataType = metadata["user_type"],
            existingLocalType = existing?.userType,
            fallback = fallbackType
        )
        val merged = UserEntity(
            id = remoteUser.id,
            fullName = metadata["full_name"]?.takeIf { it.isNotBlank() } ?: fallbackName,
            email = remoteUser.email?.takeIf { it.isNotBlank() } ?: fallbackEmail,
            passwordHash = "",
            passwordSalt = "",
            userType = resolvedType,
            phone = metadata["phone"]?.takeIf { it.isNotBlank() } ?: fallbackPhone,
            wilayaCode = metadata["wilaya_code"]?.toIntOrNull() ?: fallbackWilaya
        )
        val finalUser = if (existing == null) merged else merged.copy(
            passwordHash = existing.passwordHash,
            passwordSalt = existing.passwordSalt
        )
        userDao.insertUser(finalUser)
        return finalUser
    }

    /**
     * Reads the role the account already has on the server.
     *
     * Returns null when the row is unreadable; the caller then falls back to the
     * metadata and the local row rather than inventing a role.
     */
    private suspend fun fetchServerProfileRole(accessToken: String?, userId: String): String? =
        runCatching {
            com.example.data.remote.SupabaseApiProvider.create(accessToken)
                // `id` must be selected too: `RemoteProfile.id` has no default,
                // so a `select=role` payload fails Moshi decoding with
                // "Required value 'id' missing" and the role silently fell back
                // to CLIENT — a craftsman signing in by email became a customer.
                ?.getProfiles(id = "eq.$userId", select = "id,role")
                ?.firstOrNull()
                ?.role
        }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun normalizePhone(phone: String): String? {
        val value = phone.trim().replace(" ", "").replace("-", "")
        val normalized = when {
            value.startsWith("+213") -> value
            value.startsWith("00213") -> "+${value.drop(2)}"
            value.startsWith("0") && value.length == 10 -> "+213${value.drop(1)}"
            else -> value
        }
        return normalized.takeIf { it.matches(Regex("""\+213[567][0-9]{8}""")) }
    }

    suspend fun getSavedUser(): UserEntity? {
        val savedUserId = prefs.getString("current_user_id", null) ?: return null
        return userDao.getUserById(savedUserId)
    }

    fun getSupabaseAccessToken(): String? = prefs.getString("supabase_access_token", null)

    fun getCurrentUserId(): String? = prefs.getString("current_user_id", null)

    /**
     * Opt-in "remember my password": the same EncryptedSharedPreferences file
     * that already holds the session tokens, so the password is never stored
     * weaker than the tokens it can replace. Written only after a successful
     * sign-in with the box ticked; cleared when the box is unticked at sign-in.
     * Logout deliberately keeps it, so the gate can prefill after sign-out.
     */
    fun saveRememberedCredentials(email: String, password: String) {
        prefs.edit()
            .putString("remembered_email", email.trim().lowercase())
            .putString("remembered_password", password)
            .apply()
    }

    fun clearRememberedCredentials() {
        prefs.edit()
            .remove("remembered_email")
            .remove("remembered_password")
            .apply()
    }

    fun rememberedEmail(): String = prefs.getString("remembered_email", null) ?: ""

    fun rememberedPassword(): String = prefs.getString("remembered_password", null) ?: ""

    /**
     * Converts transport/API failures into stable UI keys without exposing raw
     * server responses, URLs, tokens, or implementation details to the user.
     */
    private fun classifySignInError(throwable: Throwable): String =
        classifyAuthError(throwable, isSignIn = true)

    private fun classifyAuthError(throwable: Throwable, isSignIn: Boolean): String {
        // Diagnostic only: class + HTTP status, never bodies or credentials.
        // (The emulator flow surfaced error_auth_unknown for a sign-in that
        // succeeds over raw REST with the same credentials.)
        Log.w(
            "HerafiAuth",
            "classifyAuthError signIn=$isSignIn type=${throwable.javaClass.name} " +
                "httpCode=${(throwable as? HttpException)?.code()} msg=${throwable.message}"
        )
        if (throwable is IOException) return "error_auth_network"

        if (throwable is HttpException) {
            val statusCode = throwable.code()
            val serverBody = runCatching {
                throwable.response()?.errorBody()?.string().orEmpty()
            }.getOrDefault("").lowercase(Locale.ROOT)

            if (serverBody.contains("email not confirmed") ||
                serverBody.contains("email_not_confirmed")
            ) {
                return "error_email_confirmation_required"
            }

            if (!isSignIn && (
                    statusCode == 400 || statusCode == 422
                ) && (
                    serverBody.contains("already registered") ||
                    serverBody.contains("already exists") ||
                    serverBody.contains("user_already_exists")
                )
            ) {
                return "error_email_already_registered"
            }

            if (isSignIn && statusCode == 400 && (
                    serverBody.contains("invalid login credentials") ||
                    serverBody.contains("invalid_credentials")
                )
            ) {
                return "error_incorrect_password"
            }

            return when (statusCode) {
                400, 401 -> if (isSignIn) "error_incorrect_password" else "error_auth_unknown"
                // Rate limiting is a temporary server-side throttle; presenting a
                // red "too many attempts" banner encourages repeated presses and
                // repeated failed sign-ups. Treat it as a retryable hiccup instead.
                429 -> if (isSignIn) "error_auth_server" else "error_auth_server"
                in 500..599 -> "error_auth_server"
                else -> "error_auth_unknown"
            }
        }

        return "error_auth_unknown"
    }

    private suspend fun ensureRemoteProfile(user: UserEntity) {
        val api = com.example.data.remote.SupabaseApiProvider.create(getSupabaseAccessToken()) ?: return
        runCatching {
            api.upsertProfile(
                UpsertProfileBody(
                    id = user.id,
                    display_name = user.fullName,
                    phone = user.phone.ifBlank { null },
                    role = if (user.userType.equals("CRAFTSMAN", ignoreCase = true)) "craftsman" else "customer"
                )
            )
        }
    }

    /**
     * Change the current user's password via `PUT /auth/v1/user`.
     *
     * The response is the updated user object, not a token pair, so the existing session
     * stays valid and must not be overwritten from it.
     */
    suspend fun changePassword(newPassword: String): Boolean {
        val token = getSupabaseAccessToken() ?: return false
        if (token.isBlank()) return false
        val api = SupabaseApiProvider.create(token) ?: return false
        return try {
            api.updateAuthUser(mapOf("password" to newPassword)).isSuccessful
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Refreshes the stored Supabase session using the refresh token.
     * Returns true when a new access token was persisted.
     */
    suspend fun refreshSession(): Boolean = try {
        val refreshToken = prefs.getString("supabase_refresh_token", null)
        val uid = getCurrentUserId()
        val authApi = supabaseAuth
        if (refreshToken.isNullOrBlank() || uid.isNullOrBlank() || authApi == null) {
            false
        } else {
            val response = authApi.refreshSession(mapOf("refresh_token" to refreshToken))
            val newAccess = response.accessToken
            if (newAccess.isNullOrBlank()) {
                false
            } else {
                saveSession(uid, newAccess, response.refreshToken ?: refreshToken)
                true
            }
        }
    } catch (e: Exception) {
        false
    }

    fun logoutUser() {
        prefs.edit()
            .remove("current_user_id")
            .remove("supabase_access_token")
            .remove("supabase_refresh_token")
            .apply()
    }

    private fun saveSession(userId: String, accessToken: String? = null, refreshToken: String? = null) {
        prefs.edit()
            .putString("current_user_id", userId)
            .apply {
                if (!accessToken.isNullOrBlank()) putString("supabase_access_token", accessToken)
                else remove("supabase_access_token")
                if (!refreshToken.isNullOrBlank()) putString("supabase_refresh_token", refreshToken)
                else remove("supabase_refresh_token")
            }
            .apply()
    }

    private fun isValidEmail(email: String): Boolean {
        return android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()
    }
}
