package com.example

import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.prefs.AppPreferencesManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Captures the store screenshots on a real device or emulator.
 *
 * The physical test phone is shared with other inspection sessions, so this
 * runs on the CI emulator instead: the shots must not depend on who is holding
 * the device at the moment.
 *
 * Why the app is driven instead of posed: the fourth tab, the empty sponsored
 * state and the registration form only exist inside the running app. A
 * screenshot of a hand-built preview would be a picture of code that is not
 * what ships, which is exactly what the store listing must not show.
 *
 * Language is the thing being varied. The app persists it in DataStore and the
 * store listing needs a screenshot set per language, and a shot taken in Arabic
 * for a French listing is wrong. The preference is written before the activity
 * starts, because the first frame already reads it.
 *
 * The files land in the app's internal `files/store-screenshots` and are pulled
 * with `run-as` (the debug build is debuggable); `/sdcard/Android/data` is not
 * readable by the adb shell user on API 30+.
 *
 * The first shot of each language is taken unconditionally, before waiting for
 * anything. When the run fails, that file is the evidence of what the screen
 * actually showed, instead of a bare timeout with nothing to look at.
 */
@RunWith(AndroidJUnit4::class)
class StoreScreenshotTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val outputDir: File by lazy {
        File(context.filesDir, "store-screenshots").apply { mkdirs() }
    }

    /** Tabs in the order a visitor would walk them, ending back on the directory. */
    private val tabs = listOf("tab_saved", "tab_vip", "tab_add_worker", "tab_explore")

    private val languages = listOf("ar", "fr", "en")

    private fun capture(name: String): File {
        // waitForIdle throws while no Compose hierarchy exists yet; the shot is
        // still worth taking then, because it shows what is on the screen.
        runCatching { compose.waitForIdle() }
        // Let the first frame after a tab switch settle: a shot taken during the
        // crossfade shows two screens at half opacity.
        Thread.sleep(1_500)
        val bitmap: Bitmap = InstrumentationRegistry.getInstrumentation()
            .uiAutomation.takeScreenshot()
        val file = File(outputDir, "$name.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    private fun directoryVisible(): Boolean = runCatching {
        compose.onAllNodesWithTag("bottom_navigation_bar")
            .fetchSemanticsNodes().isNotEmpty()
    }.getOrDefault(false)

    @Test
    fun capturesEveryTabInEveryLanguage() {
        val written = mutableListOf<File>()
        var everyLanguageReachedTheDirectory = true

        for (language in languages) {
            runBlocking {
                // Onboarding is done and the language is set before the process
                // composes: onboardingDone defaults to false, so a fresh install
                // would otherwise photograph the four intro pages for every
                // language.
                AppPreferencesManager.setOnboardingDone(context, true)
                AppPreferencesManager.setLanguage(context, language)
            }

            ActivityScenario.launch(MainActivity::class.java).use {
                // Evidence first: this file exists even when the wait below times
                // out, so a failed run still shows the screen it was stuck on.
                Thread.sleep(4_000)
                written += capture("boot_$language")

                val ready = runCatching {
                    compose.waitUntil(timeoutMillis = 30_000) { directoryVisible() }
                }.isSuccess

                written += capture("home_$language")
                if (!ready) {
                    everyLanguageReachedTheDirectory = false
                    return@use
                }

                for (tab in tabs) {
                    compose.onNodeWithTag(tab).performClick()
                    written += capture("${tab.removePrefix("tab_")}_$language")
                }
            }
        }

        assertTrue("no screenshot was written", written.isNotEmpty())
        for (file in written) {
            assertTrue("missing screenshot: ${file.name}", file.exists())
            assertTrue("empty screenshot: ${file.name}", file.length() > 20_000)
        }
        assertTrue(
            "the craftsman directory never rendered; see boot_*.png",
            everyLanguageReachedTheDirectory
        )
    }
}
