package com.example

import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.prefs.AppPreferencesManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
 * Why raw taps and not the Compose test rule: on a software-rendered emulator
 * the launcher throws ANR dialogs and the notification prompt lands on top, and
 * Compose's wait-until-idle never settles behind them — the first run timed out
 * while the directory was in fact drawn. The bottom bar is four equal columns at
 * a fixed height, so a coordinate tap is both simpler and immune to that.
 *
 * Language is the thing being varied. The app persists it in DataStore and the
 * store listing needs a screenshot set per language, and a shot taken in Arabic
 * for a French listing is wrong. The preference is written before the activity
 * starts, because the first frame already reads it.
 *
 * The files land in the app's internal `files/store-screenshots` and are pulled
 * with `adb pull` after `adb root` (the app is installed by the workflow, not by
 * `connectedAndroidTest`, which would uninstall it and take the files with it).
 */
@RunWith(AndroidJUnit4::class)
class StoreScreenshotTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val outputDir: File by lazy {
        File(context.filesDir, "store-screenshots").apply { mkdirs() }
    }

    /**
     * The bottom bar in [HomeScreen]: directory, saved, sponsored, register.
     * Equal columns, so the centres are the odd eighths of the width.
     */
    private val tabOrder = listOf("explore", "saved", "vip", "add_worker")

    private val languages = listOf("ar", "fr", "en")

    private fun capture(name: String): File {
        val bitmap: Bitmap = InstrumentationRegistry.getInstrumentation()
            .uiAutomation.takeScreenshot()
        val file = File(outputDir, "$name.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    private fun tap(column: Int) {
        val metrics = context.resources.displayMetrics
        val x = metrics.widthPixels * (2 * column + 1) / 8f
        // The navigation bar is 80dp; this lands in its middle from the bottom.
        val y = metrics.heightPixels - 220f
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 60, MotionEvent.ACTION_UP, x, y, 0)
        try {
            instrumentation.uiAutomation.injectInputEvent(down, true)
            instrumentation.uiAutomation.injectInputEvent(up, true)
        } finally {
            down.recycle()
            up.recycle()
        }
        // The screen crossfades; a shot taken during it shows two screens at
        // half opacity.
        Thread.sleep(2_000)
    }

    @Test
    fun capturesEveryTabInEveryLanguage() {
        val written = mutableListOf<File>()
        val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()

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
                // The directory is fetched from the backend on the first frame;
                // the splash and the list need a moment on a software renderer.
                Thread.sleep(10_000)
                written += capture("boot_$language")
                written += capture("explore_$language")

                for (column in 1 until tabOrder.size) {
                    tap(column)
                    written += capture("${tabOrder[column]}_$language")
                }

                // Back to the directory, so the next language starts where this
                // one did.
                tap(0)
            }
            Thread.sleep(1_000)
        }

        assertTrue("no screenshot was written", written.isNotEmpty())
        for (file in written) {
            assertTrue("missing screenshot: ${file.name}", file.exists())
            assertTrue("empty screenshot: ${file.name}", file.length() > 20_000)
        }

        // 3 languages x (directory + 3 other tabs) + 3 boot shots = 15.
        assertEquals("unexpected number of screenshots", 15, written.size)

        // A tap that misses leaves the same picture three times. Distinct file
        // lengths are a cheap proof that the screen really changed.
        for (language in languages) {
            val shots = listOf("explore", "saved", "vip", "add_worker")
                .map { File(outputDir, "${it}_$language.png").length() }
            assertTrue(
                "the tabs of $language look identical; the taps missed: $shots",
                shots.toSet().size >= 3
            )
        }
    }
}
