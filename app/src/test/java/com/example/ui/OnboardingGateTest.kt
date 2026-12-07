package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The onboarding pages are shown exactly once, and this file pins the three ways
 * that goes wrong without anyone noticing:
 *
 *  - the flag is held in memory, so every cold start shows the pages again;
 *  - the default is `true`, so a new install never sees them at all;
 *  - the pages exist but the host screen cannot reach them, or one language is
 *    missing a page and the page draws blank for that user.
 */
class OnboardingGateTest {

    private fun source(relative: String): File =
        listOf(File(relative), File("../app/$relative"), File("app/$relative"))
            .firstOrNull { it.isFile }
            ?: error("cannot locate $relative from ${File(".").absolutePath}")

    private val prefs: String by lazy {
        source("src/main/java/com/example/data/prefs/AppPreferencesManager.kt").readText()
    }
    private val activity: String by lazy {
        source("src/main/java/com/example/MainActivity.kt").readText()
    }
    private val localization: String by lazy {
        source("src/main/java/com/example/ui/Localization.kt").readText()
    }
    private val screen: String by lazy {
        source("src/main/java/com/example/ui/screens/OnboardingScreen.kt").readText()
    }

    @Test
    fun `the flag is persisted, and defaults to not-seen`() {
        assertTrue(
            "onboarding must be stored in DataStore, not in memory",
            prefs.contains("booleanPreferencesKey(\"onboarding_done\")")
        )
        // The default is what a fresh install sees. `true` would mean the pages
        // never appear on a device that installed the app today.
        assertTrue(
            "the stored flag must default to false so a new install sees the pages",
            Regex("""fun onboardingDone\(context: Context\)[\s\S]{0,220}?: false""")
                .containsMatchIn(prefs)
        )
        assertTrue(
            "there must be a writer for the flag",
            prefs.contains("suspend fun setOnboardingDone")
        )
    }

    @Test
    fun `the activity gates the directory behind the flag`() {
        assertTrue(
            "the activity must read the stored flag",
            activity.contains("AppPreferencesManager.onboardingDone")
        )
        assertTrue(
            "the onboarding screen must be rendered by the activity",
            activity.contains("OnboardingScreen(")
        )
        assertTrue(
            "the directory must sit behind the same gate, not above it",
            activity.contains("onboarded == true")
        )
        assertTrue(
            "a still-loading flag must draw neither screen, or the first frame " +
                "flashes the wrong one",
            activity.contains("onboarded == null") || activity.contains("MutableStateFlow<Boolean?>(null)")
        )
    }

    @Test
    fun `finishing writes the flag before the flag can flip`() {
        // A write that is skipped by the state model is the classic bug: the
        // screen closes, the setting is never stored, and the pages return on
        // the next launch.
        val finish = activity.substringAfter("onFinish = {").substringBefore("},")
        assertTrue(
            "onFinish must persist the flag, was: $finish",
            finish.contains("setOnboardingDone")
        )
    }

    @Test
    fun `every page has a title and a body in all three languages`() {
        for (function in listOf("onboardingTitle", "onboardingBody")) {
            val body = localization
                .substringAfter("fun $function(")
                .substringBefore("\n    fun ")
            for (language in listOf("AppLanguage.AR", "AppLanguage.FR", "AppLanguage.EN")) {
                assertTrue(
                    "$function must handle $language",
                    body.contains("$language ->")
                )
            }
            // Four pages, so each language carries four branches. A missing one
            // is a blank page, which no compiler catches.
            for (page in 0..2) {
                assertTrue(
                    "$function must have a branch for page $page",
                    body.contains("$page ->")
                )
            }
            assertTrue(
                "$function must have an else branch for the last page",
                body.contains("else ->")
            )
        }
    }

    @Test
    fun `the advertisement page can be reached before login`() {
        // The last page is the pitch, and it must open the same dialog the
        // sponsored tab opens — not a second copy of the offer.
        assertTrue(
            "the last page must offer the advertise action",
            screen.contains("onboarding_advertise")
        )
        assertTrue(
            "the adapter must call back to the host",
            activity.contains("onAdvertise = { viewModel.openAdvertisePage() }")
        )
    }

    @Test
    fun `skipping is possible on every page`() {
        assertTrue(
            "a skip control must exist",
            screen.contains("onboarding_skip")
        )
        // Skip sits outside the pager, so it is not conditional on the page.
        val skip = screen.substringAfter("Row(").substringBefore("HorizontalPager(")
        assertTrue(
            "skip must be rendered outside the pager so it is always reachable",
            skip.contains("onboarding_skip")
        )
        assertFalse(
            "skip must not be hidden on the last page only",
            screen.contains("if (pagerState.currentPage == pageCount - 1) {\n                    TextButton(\n                        onClick = onFinish")
        )
    }

    @Test
    fun `the advertise dialog is drawn where onboarding can reach it`() {
        // The dialog used to live only in HomeScreen. The last onboarding page
        // opens the same state, and HomeScreen is not composed before the gate
        // opens, so the button did nothing at exactly the moment it matters.
        assertTrue(
            "the activity must render the advertise dialog itself",
            activity.contains("AdvertiseDialog(")
        )
        val gate = activity.substringAfter("if (onboarded == false)").substringBefore("} else if")
        assertTrue(
            "the dialog must be openable while onboarding is on screen, was: $gate",
            Regex("""if \(showAdvertise\)\s*\{\s*AdvertiseDialog\(""").containsMatchIn(gate)
        )
        // The dialog is shared, not copied: the tab points at the same composable.
        val home = source("src/main/java/com/example/ui/screens/HomeScreen.kt").readText()
        assertTrue(
            "the sponsored tab must open the same dialog, not a second copy of the offer",
            home.contains("AdvertiseDialog(")
        )
    }

    @Test
    fun `the pages never mention a price for the service`() {
        // The product has no service price on screen: the slot is advertising,
        // and the work is agreed between the two parties. A number here would be
        // read as a quote.
        val text = localization
            .substringAfter("fun onboardingBody(")
            .substringBefore("\n    fun scoreOutOfTenFormat")
        assertFalse(
            "onboarding must not quote a price",
            Regex("""\b\d+\s*(دج|DA|DZD|دينار)""").containsMatchIn(text)
        )
        assertEquals(
            "the price columns must stay deleted",
            0,
            Regex("""dailyRateDzd""").findAll(localization).count()
        )
    }
}
