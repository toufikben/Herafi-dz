package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import com.example.data.model.AppLanguage
import com.example.data.prefs.AppPreferencesManager
import com.example.data.remote.AdvertiseContacts
import com.example.ui.MainViewModel
import com.example.ui.components.AdvertiseDialog
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.theme.HerafiDzTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val themeMode = MutableStateFlow(AppPreferencesManager.ThemeMode.SYSTEM)
    private val langCode = MutableStateFlow("ar")

    /**
     * `null` while the stored flag is still being read.
     *
     * The first frame must not guess: settling on `false` would flash the
     * onboarding pages at a returning user for the frame it takes DataStore to
     * answer, and settling on `true` would skip them for a new one.
     */
    private val onboardingDone = MutableStateFlow<Boolean?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        lifecycleScope.launch {
            AppPreferencesManager.themeMode(this@MainActivity).collect {
                themeMode.value = it
            }
        }
        lifecycleScope.launch {
            AppPreferencesManager.onboardingDone(this@MainActivity).collect {
                onboardingDone.value = it
            }
        }
        lifecycleScope.launch {
            AppPreferencesManager.language(this@MainActivity).collect {
                langCode.value = it
                applyLanguage(it)
            }
        }

        // Apply persisted language immediately (before first composition)
        applyLanguage(langCode.value)

        setContent {
            val mode by themeMode.collectAsState()
            val languageOverride by langCode.collectAsState()
            val onboarded by onboardingDone.collectAsState()
            val darkTheme = when (mode) {
                AppPreferencesManager.ThemeMode.SYSTEM -> isSystemInDarkTheme()
                AppPreferencesManager.ThemeMode.DARK -> true
                AppPreferencesManager.ThemeMode.LIGHT -> false
            }
            HerafiDzTheme(darkTheme = darkTheme) {
                val language = AppLanguage.entries
                    .firstOrNull { it.code == languageOverride } ?: AppLanguage.AR
                val showAdvertise by viewModel.showAdvertisePage.collectAsState()

                if (onboarded == false) {
                    OnboardingScreen(
                        language = language,
                        onFinish = {
                            // Written first, then the flag flips: if the write
                            // fails the pages stay, which is recoverable. The
                            // reverse would mark a user as onboarded who never
                            // saw a page.
                            lifecycleScope.launch {
                                AppPreferencesManager.setOnboardingDone(
                                    this@MainActivity,
                                    true
                                )
                            }
                        },
                        onAdvertise = { viewModel.openAdvertisePage() }
                    )
                    // Drawn here, not inside OnboardingScreen: the screen owns
                    // the pager, the activity owns the dialog, so the same dialog
                    // is opened from onboarding, from the sponsored tab and from
                    // the footer without a second copy of the offer.
                    if (showAdvertise) {
                        AdvertiseDialog(
                            language = language,
                            onDismiss = { viewModel.closeAdvertisePage() },
                            whatsappNumber = AdvertiseContacts.WHATSAPP_NUMBER,
                            email = AdvertiseContacts.EMAIL,
                            telegramUser = AdvertiseContacts.TELEGRAM_USER
                        )
                    }
                } else if (onboarded == true) {
                    if (com.example.BuildConfig.IS_ADMIN) {
                        com.example.ui.screens.AdminScreen(
                            viewModel = viewModel,
                            language = language
                        )
                    } else {
                        HomeScreen(viewModel = viewModel, languageOverride = languageOverride)
                    }
                }
                // onboarded == null: the flag is still loading. Nothing is drawn
                // for one frame or two, which is invisible next to a flash of the
                // wrong screen.
            }
        }
    }

    private fun applyLanguage(code: String) {
        val lang = AppLanguage.entries.firstOrNull { it.code == code } ?: AppLanguage.AR
        val config = resources.configuration
        val locale = java.util.Locale(lang.code)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        resources.updateConfiguration(config, resources.displayMetrics)
    }
}
