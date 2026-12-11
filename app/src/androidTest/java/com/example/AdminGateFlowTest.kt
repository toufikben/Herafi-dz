package com.example

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.model.AppLanguage
import com.example.data.prefs.AppPreferencesManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Operator-gate proof for the ADMIN flavor (see admin-gate-emulator-test.yml):
 * the pre-confirmed EMU test craftsman is a real account but NOT the
 * operator. Signing in through the gate form must end with him signed
 * straight back out and the gate still on screen — never the admin home.
 *
 * The positive path (real operator signs in) cannot run in CI without the
 * operator password; it is exercised on the owner's phone instead. The
 * server-side half (approval RPCs) is covered by 030/032 SQL checks.
 *
 * UI driving mirrors AdRequestFlowTest: accessibility tree + node taps,
 * labels instead of testTags (which never reach the UiAutomator tree).
 */
@RunWith(AndroidJUnit4::class)
class AdminGateFlowTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val instrumentation: Instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    private val outputDir: File by lazy {
        File(context.filesDir, "ad-flow").apply { mkdirs() }
    }

    private fun collect(root: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        out += root
        for (i in 0 until root.childCount) root.getChild(i)?.let { collect(it, out) }
    }

    private fun screenNodes(): List<AccessibilityNodeInfo> {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return emptyList()
        val all = mutableListOf<AccessibilityNodeInfo>()
        collect(root, all)
        return all
    }

    private fun textOf(node: AccessibilityNodeInfo): String =
        node.text?.toString() ?: node.contentDescription?.toString() ?: ""

    private fun bounds(node: AccessibilityNodeInfo): Rect =
        Rect().also { node.getBoundsInScreen(it) }

    private fun findByTextExact(text: String): AccessibilityNodeInfo? =
        screenNodes().firstOrNull { textOf(it).trim() == text }

    private fun findByTextContains(text: String): AccessibilityNodeInfo? =
        screenNodes().firstOrNull { textOf(it).contains(text) }

    private fun editTextNodes(): List<AccessibilityNodeInfo> =
        screenNodes()
            .filter { (it.className?.toString() ?: "").contains("EditText") }
            .sortedBy { bounds(it).top }

    private fun awaitNode(
        timeoutMs: Long = 30_000,
        what: String,
        finder: () -> AccessibilityNodeInfo?
    ): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            finder()?.let { return it }
            Thread.sleep(500)
        }
        dumpEvidence(what.replace(" ", "_"))
        fail("node never appeared: $what")
        error("unreachable")
    }

    private fun clickNode(node: AccessibilityNodeInfo) {
        if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Thread.sleep(2_000)
            return
        }
        val rect = bounds(node)
        val x = rect.exactCenterX().toFloat()
        val y = rect.exactCenterY().toFloat()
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

    private fun setText(node: AccessibilityNodeInfo, value: String) {
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                value
            )
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            fail("ACTION_SET_TEXT refused for field")
        }
        Thread.sleep(800)
    }

    private fun capture(name: String) {
        val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot()
        val file = File(outputDir, "$name.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun dumpEvidence(name: String) {
        val tree = StringBuilder()
        for (node in screenNodes()) {
            tree.append("clickable=").append(node.isClickable)
                .append(" cls=").append(node.className?.toString() ?: "")
                .append(" bounds=").append(bounds(node))
                .append(" text='").append(textOf(node)).append("'")
                .append('\n')
        }
        File(outputDir, "tree_$name.txt").writeText(tree.toString())
        runCatching { capture("failure_$name") }
    }

    @Test
    fun nonOperatorIsRejectedAtTheGate() {
        outputDir.mkdirs()
        val args = InstrumentationRegistry.getArguments()
        val email = args.getString("emuEmail").orEmpty()
        val password = args.getString("emuPassword").orEmpty()
        assertTrue(
            "missing instrumentation args emuEmail/emuPassword (set EMU_TEST_* secrets)",
            email.isNotBlank() && password.isNotBlank()
        )

        runBlocking {
            AppPreferencesManager.setOnboardingDone(context, true)
            AppPreferencesManager.setLanguage(context, AppLanguage.AR.code)
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            // The admin flavor must land on the gate, not the directory.
            awaitNode(what = "admin gate title") { findByTextContains("لوحة المشرف") }
            capture("gate")

            val emailInput = awaitNode(what = "gate email input") {
                editTextNodes().firstOrNull()
            }
            setText(emailInput, email)
            val passInput = awaitNode(what = "gate password input") {
                editTextNodes().getOrNull(1)
            }
            setText(passInput, password)
            val submit = awaitNode(what = "gate submit") {
                screenNodes()
                    .filter { textOf(it).trim() == "دخول" }
                    .maxByOrNull { b -> bounds(b).top }
            }
            clickNode(submit)

            // The credentials are real, so sign-in itself succeeds — then
            // the gate must bounce the session and stay on screen. Poll:
            // if the admin home ever replaces the gate, the gate is broken.
            val deadline = SystemClock.uptimeMillis() + 30_000
            var enteredHome = false
            while (SystemClock.uptimeMillis() < deadline) {
                if (findByTextContains("طلبات إعلانات بانتظار موافقتك") != null) {
                    enteredHome = true
                    break
                }
                if (findByTextContains("لوحة المشرف") == null &&
                    findByTextContains("الإعلانات النشطة") != null
                ) {
                    enteredHome = true
                    break
                }
                Thread.sleep(500)
            }
            if (enteredHome) {
                dumpEvidence("non_operator_entered_home")
                fail("non-operator reached the admin home")
            }
            // Still gated: login form present again after the bounce.
            awaitNode(what = "gate email input after rejection") {
                editTextNodes().firstOrNull()
            }
            assertTrue(
                "gate title missing after rejection",
                findByTextContains("لوحة المشرف") != null
            )
            capture("gate_after_reject")
        }
    }
}
