package com.example

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.model.AppLanguage
import com.example.data.prefs.AppPreferencesManager
import com.example.ui.Localization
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
 * Why the accessibility tree and not a fixed tap coordinate: the first attempt
 * guessed a point near the bottom edge, and on a 1080x1920 screen that landed
 * inside a craftsman card and opened its detail sheet — so three "different"
 * tabs were three copies of the same sheet. The bottom bar's items carry their
 * label as text, so the test finds the clickable node with that label and
 * clicks it, wherever the layout puts it.
 *
 * Why not the Compose test rule: on a software-rendered emulator the launcher
 * hits ANR and its dialog sits over the app, and Compose's wait-until-idle
 * never settles behind another window. The accessibility tree reports what is
 * actually on screen, which is what a screenshot is of.
 *
 * Language is the thing being varied. The app persists it in DataStore and the
 * store listing needs a screenshot set per language, and a shot taken in Arabic
 * for a French listing is wrong. The preference is written before the activity
 * starts, because the first frame already reads it.
 *
 * The files land in the app's internal `files/store-screenshots` and are pulled
 * with `adb pull` after `adb root` (the app is installed by the workflow, not by
 * `connectedDebugAndroidTest`, which would uninstall it and take the files with
 * it).
 */
@RunWith(AndroidJUnit4::class)
class StoreScreenshotTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val outputDir: File by lazy {
        File(context.filesDir, "store-screenshots").apply { mkdirs() }
    }

    private val instrumentation: Instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    private val languages = listOf(AppLanguage.AR, AppLanguage.FR, AppLanguage.EN)

    /** The four bottom-bar labels, in bar order, as the app itself renders them. */
    private fun tabLabels(language: AppLanguage) = listOf(
        "explore" to Localization.tabDirectory(language),
        "saved" to Localization.bookmarksTab(language),
        "vip" to Localization.vipTab(language),
        "add_worker" to Localization.tabRegister(language)
    )

    private fun capture(name: String): File {
        val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot()
        val file = File(outputDir, "$name.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    private fun collect(root: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        out += root
        for (i in 0 until root.childCount) {
            root.getChild(i)?.let { collect(it, out) }
        }
    }

    private fun screenNodes(): List<AccessibilityNodeInfo> {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return emptyList()
        val all = mutableListOf<AccessibilityNodeInfo>()
        collect(root, all)
        return all
    }

    private fun textOf(node: AccessibilityNodeInfo): String =
        node.text?.toString() ?: node.contentDescription?.toString() ?: ""

    /**
     * `getBoundsInScreen(Rect)` takes an out parameter, so it is a method and
     * not a Kotlin property: `node.boundsInScreen` does not compile.
     */
    private fun bounds(node: AccessibilityNodeInfo): Rect =
        Rect().also { node.getBoundsInScreen(it) }

    /**
     * The nav item is clickable and sits in the bottom bar, so among the nodes
     * carrying this label take the clickable one that reaches furthest down.
     * The same wording can also be a heading on the tab's own screen.
     */
    private fun findTab(label: String): AccessibilityNodeInfo? =
        screenNodes()
            .filter { it.isClickable && textOf(it) == label }
            .maxByOrNull { bounds(it).bottom }

    private fun awaitTab(label: String, timeoutMs: Long = 20_000): AccessibilityNodeInfo? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            findTab(label)?.let { return it }
            Thread.sleep(500)
        }
        return null
    }

    /**
     * What the accessibility tree actually held, plus the screen itself. A
     * failed walk has to leave evidence: the previous attempt only said "never
     * appeared", which cannot tell a missing node from an unreachable window.
     */
    private fun dumpEvidence(name: String) {
        val tree = StringBuilder()
        for (node in screenNodes()) {
            tree.append("clickable=").append(node.isClickable)
                .append(" focusable=").append(node.isFocusable)
                .append(" cls=").append(node.className?.toString() ?: "")
                .append(" bounds=").append(bounds(node))
                .append(" text='").append(textOf(node)).append("'")
                .append('\n')
        }
        File(outputDir, "tree_$name.txt").writeText(tree.toString())
        runCatching { capture("failure_$name") }
    }

    /**
     * The strict match wants a clickable node; if Compose exposed the label as a
     * plain text node inside the bar, its bounds still point at the item, so the
     * loose match is used for the coordinate tap.
     */
    private fun findTabLoose(label: String): AccessibilityNodeInfo? =
        screenNodes()
            .filter { textOf(it).trim() == label.trim() }
            .maxByOrNull { bounds(it).bottom }

    private fun awaitTabLoose(label: String, timeoutMs: Long = 10_000): AccessibilityNodeInfo? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            findTabLoose(label)?.let { return it }
            Thread.sleep(500)
        }
        return null
    }

    /** Clicks by node first; the bounds tap is the fallback for a node that refuses ACTION_CLICK. */
    private fun clickTab(label: String) {
        // Assert.fail is Unit in Kotlin, so `?: fail(...)` would widen the type
        // to Any and the click below would not compile.
        val clickable = awaitTab(label)
        val node: AccessibilityNodeInfo? = clickable ?: awaitTabLoose(label)
        if (node == null) {
            dumpEvidence("missing_tab")
            throw AssertionError(
                "bottom tab '$label' never appeared; nodes=${screenNodes().size}"
            )
        }
        if (clickable != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Thread.sleep(2_000)
            return
        }
        val rect = bounds(node)
        val x = rect.exactCenterX()
        val y = rect.exactCenterY()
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
        Thread.sleep(2_000)
    }

    /** Every bottom-bar label must be on screen; a modal sheet would have hidden the bar. */
    private fun assertBottomBarVisible(language: AppLanguage, where: String) {
        val texts = screenNodes().map { textOf(it).trim() }
        for ((slug, label) in tabLabels(language)) {
            if (texts.none { it == label.trim() }) {
                dumpEvidence("missing_bar_${language.code}_$slug")
                throw AssertionError(
                    "the bottom bar is not visible $where: '$label' is missing"
                )
            }
        }
    }

    @Test
    fun capturesEveryTabInEveryLanguage() {
        val written = mutableListOf<File>()

        for (language in languages) {
            runBlocking {
                // Onboarding is done and the language is set before the process
                // composes: onboardingDone defaults to false, so a fresh install
                // would otherwise photograph the four intro pages for every
                // language.
                AppPreferencesManager.setOnboardingDone(context, true)
                AppPreferencesManager.setLanguage(context, language.code)
            }

            ActivityScenario.launch(MainActivity::class.java).use {
                // The directory is fetched from the backend on the first frame.
                // The bottom bar appearing is the signal that the screen is up —
                // a fixed sleep was both slower and less certain.
                clickTab(tabLabels(language).first().second)
                assertBottomBarVisible(language, "on the directory")
                written += capture("explore_${language.code}")

                for ((slug, label) in tabLabels(language).drop(1)) {
                    clickTab(label)
                    assertBottomBarVisible(language, "on the $slug tab")
                    written += capture("${slug}_${language.code}")
                }

                // Back to the directory, so the next language starts where this
                // one did.
                clickTab(tabLabels(language).first().second)
            }
            Thread.sleep(1_000)
        }

        assertTrue("no screenshot was written", written.isNotEmpty())
        for (file in written) {
            assertTrue("missing screenshot: ${file.name}", file.exists())
            assertTrue("empty screenshot: ${file.name}", file.length() > 20_000)
        }

        // 3 languages x 4 tabs.
        assertEquals("unexpected number of screenshots", 12, written.size)

        // Four tabs must not photograph as the same picture: that is what a
        // missed tap looks like.
        for (language in languages) {
            val shots = listOf("explore", "saved", "vip", "add_worker")
                .map { File(outputDir, "${it}_${language.code}.png").length() }
            assertEquals(
                "the tabs of ${language.code} do not look distinct: $shots",
                4, shots.toSet().size
            )
        }
    }
}
