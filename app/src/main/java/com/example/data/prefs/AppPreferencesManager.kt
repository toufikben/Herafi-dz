package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Central store for persistent app preferences (theme, language) backed by DataStore.
 */
object AppPreferencesManager {

    private const val PREFS_NAME = "herafi_prefs"
    private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = PREFS_NAME)

    private val KEY_THEME_DARK = stringPreferencesKey("theme_dark") // "dark", "light", "system"
    private val KEY_LANGUAGE = stringPreferencesKey("app_language") // "ar", "fr", "en"
    private val KEY_REQUEST_NOTIFICATIONS = booleanPreferencesKey("request_notifications_enabled")
    private val KEY_CRAFTSMEN_NOTIFICATIONS = booleanPreferencesKey("craftsmen_notifications_enabled")
    private val KEY_NOTIFICATION_INTERVAL = stringPreferencesKey("notification_interval_seconds")
    private val KEY_ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")

    enum class ThemeMode(val value: String, val displayName: String) {
        SYSTEM("system", "النظام"),
        LIGHT("light", "فاتح"),
        DARK("dark", "داكن");

        companion object {
            fun from(value: String?): ThemeMode =
                entries.firstOrNull { it.value == value } ?: SYSTEM
        }
    }

    fun themeMode(context: Context): Flow<ThemeMode> =
        context.dataStore.data.map { ThemeMode.from(it[KEY_THEME_DARK]) }

    fun language(context: Context): Flow<String> =
        context.dataStore.data.map { it[KEY_LANGUAGE] ?: "ar" }

    suspend fun setThemeMode(context: Context, mode: ThemeMode) {
        context.dataStore.edit { it[KEY_THEME_DARK] = mode.value }
    }

    suspend fun setLanguage(context: Context, code: String) {
        context.dataStore.edit { it[KEY_LANGUAGE] = code }
    }

    // Notification preferences. They used to live only in memory, so a user who
    // switched notifications off got them back after every restart.

    fun requestNotificationsEnabled(context: Context): Flow<Boolean> =
        context.dataStore.data.map { it[KEY_REQUEST_NOTIFICATIONS] ?: true }

    fun craftsmenNotificationsEnabled(context: Context): Flow<Boolean> =
        context.dataStore.data.map { it[KEY_CRAFTSMEN_NOTIFICATIONS] ?: false }

    fun notificationIntervalSeconds(context: Context): Flow<Int> =
        context.dataStore.data.map { it[KEY_NOTIFICATION_INTERVAL]?.toIntOrNull() ?: 30 }

    suspend fun setRequestNotificationsEnabled(context: Context, enabled: Boolean) {
        context.dataStore.edit { it[KEY_REQUEST_NOTIFICATIONS] = enabled }
    }

    suspend fun setCraftsmenNotificationsEnabled(context: Context, enabled: Boolean) {
        context.dataStore.edit { it[KEY_CRAFTSMEN_NOTIFICATIONS] = enabled }
    }

    suspend fun setNotificationIntervalSeconds(context: Context, seconds: Int) {
        context.dataStore.edit { it[KEY_NOTIFICATION_INTERVAL] = seconds.toString() }
    }

    // The pre-login pages. Stored, not held in memory: the whole point is that
    // they are shown once, on the first launch, and never again — an in-memory
    // flag would bring them back on every cold start.
    //
    // The default is `false`, so an existing install that upgrades sees them
    // once. That is deliberate: the pages explain the fourth tab, which is new,
    // and a user who updated has never seen either.

    fun onboardingDone(context: Context): Flow<Boolean> =
        context.dataStore.data.map { it[KEY_ONBOARDING_DONE] ?: false }

    suspend fun setOnboardingDone(context: Context, done: Boolean) {
        context.dataStore.edit { it[KEY_ONBOARDING_DONE] = done }
    }
}
