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
import com.example.ui.Localization
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * End-to-end ad-request flow on a CI emulator (see
 * ad-request-emulator-test.yml): a pre-created, pre-confirmed test
 * craftsman signs in over REST, logs in through the real UI, opens his own
 * profile, and the one-tap ad request (030) lands as a pending row. A
 * stranger's profile must NOT show the button.
 *
 * Credentials arrive as instrumentation arguments (emuEmail/emuPassword)
 * from GitHub secrets: Supabase email confirmations are enforced on this
 * project, so the test cannot sign up a fresh address and use it in the
 * same run. The craftsman row is created over REST here because the app's
 * own registration form is a long multi-field walk; the part under test is
 * the owner gate + submit path, which needs a real owned row and a real
 * session. Cleanup deletes the craftsman row afterwards (ad_requests
 * cascade).
 *
 * UI driving follows StoreScreenshotTest: accessibility tree + node taps,
 * never fixed coordinates, because Compose's wait-until-idle never settles
 * behind the emulator launcher dialogs. Compose testTags do not surface in
 * the UiAutomator tree (viewIdResourceName stays empty), so every step
 * finds nodes by their visible Arabic label instead.
 */
@RunWith(AndroidJUnit4::class)
class AdRequestFlowTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val instrumentation: Instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    private val outputDir: File by lazy {
        File(context.filesDir, "ad-flow").apply { mkdirs() }
    }

    private val language = AppLanguage.AR

    // ---- REST helpers -----------------------------------------------------

    private class TestAccount(
        val email: String,
        val password: String,
        var userId: String = "",
        var accessToken: String = "",
        var craftsmanId: String = ""
    )

    private fun http(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun apiUrl(path: String): String =
        com.example.BuildConfig.SUPABASE_URL.trim().trimEnd('/') + path

    private fun loginAndCraftsman(): TestAccount {
        val args = InstrumentationRegistry.getArguments()
        val email = args.getString("emuEmail").orEmpty()
        val password = args.getString("emuPassword").orEmpty()
        assertTrue(
            "missing instrumentation args emuEmail/emuPassword (set EMU_TEST_* secrets)",
            email.isNotBlank() && password.isNotBlank()
        )
        val account = TestAccount(email = email, password = password)
        val client = http()
        val jsonType = "application/json; charset=utf-8".toMediaType()

        fun call(req: Request): Pair<Int, String> =
            client.newCall(req).execute().use { resp ->
                resp.code to (resp.body?.string().orEmpty())
            }

        // Sign in with the pre-confirmed test account (confirmations are
        // enforced on this project; see the class doc).
        val (signinCode, signinBody) = call(
            Request.Builder()
                .url(apiUrl("/auth/v1/token?grant_type=password"))
                .post(
                    JSONObject()
                        .put("email", account.email)
                        .put("password", account.password)
                        .toString().toRequestBody(jsonType)
                )
                .header("apikey", com.example.BuildConfig.SUPABASE_ANON_KEY)
                .build()
        )
        assertTrue("signin failed ($signinCode): $signinBody", signinCode in 200..299)
        val root = JSONObject(signinBody)
        account.accessToken = root.optString("access_token")
        account.userId = root.optJSONObject("user")?.optString("id").orEmpty()
        assertTrue("no user id in auth response: $signinBody", account.userId.isNotBlank())
        assertTrue("no access token", account.accessToken.isNotBlank())

        // The app resolves the account type from profiles.role first; a
        // dashboard-created user has no profile row, lands as CLIENT, and
        // ownedCraftsman never resolves. Seed the craftsman role the way a
        // real craftsman registration would leave it.
        val (profileCode, profileBody) = call(
            Request.Builder()
                .url(apiUrl("/rest/v1/profiles?on_conflict=id"))
                .post(
                    JSONObject()
                        .put("id", account.userId)
                        .put("display_name", "EM AdTest")
                        .put("role", "craftsman")
                        .toString().toRequestBody(jsonType)
                )
                .header("apikey", com.example.BuildConfig.SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer ${account.accessToken}")
                .header("Prefer", "resolution=merge-duplicates")
                .build()
        )
        assertTrue("profile upsert failed ($profileCode): $profileBody", profileCode in 200..299)

        // This account exists only for this test: drop leftovers from a
        // previously interrupted run so the directory has exactly one
        // "EM AdTest Craftsman" card to find.
        runCatching {
            val req = Request.Builder()
                .url(apiUrl("/rest/v1/craftsmen?owner_id=eq.${account.userId}"))
                .delete()
                .header("apikey", com.example.BuildConfig.SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer ${account.accessToken}")
                .build()
            client.newCall(req).execute().close()
        }

        // Owned craftsman row, published so the directory shows it.
        val (insertCode, insertBody) = call(
            Request.Builder()
                .url(apiUrl("/rest/v1/craftsmen"))
                .post(
                    JSONObject()
                        .put("owner_id", account.userId)
                        .put("name", "EM AdTest Craftsman")
                        .put("category_key", "BUILDER")
                        .put("wilaya_code", "16")
                        .put("commune", "Alger Centre")
                        .put("phone", "0550000000")
                        .put("whatsapp", "213550000000")
                        .put("description", "Emulator test craftsman for the ad-request flow.")
                        .put("years_experience", 3)
                        .put("skills_csv", "Test")
                        .put("status", "published")
                        .put("is_available", true)
                        .toString().toRequestBody(jsonType)
                )
                .header("apikey", com.example.BuildConfig.SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer ${account.accessToken}")
                .header("Prefer", "return=representation")
                .build()
        )
        assertTrue("craftsman insert failed ($insertCode): $insertBody", insertCode in 200..299)
        // PostgREST representation is a JSON array.
        val created = JSONArray(insertBody.trim())
        account.craftsmanId =
            if (created.length() > 0) created.getJSONObject(0).optString("id") else ""
        assertTrue("no craftsman id in insert response: $insertBody", account.craftsmanId.isNotBlank())
        return account
    }

    private fun pendingRequestExists(account: TestAccount): Boolean {
        val req = Request.Builder()
            .url(
                apiUrl(
                    "/rest/v1/ad_requests?craftsman_id=eq.${account.craftsmanId}&status=eq.pending&select=id,tier"
                )
            )
            .header("apikey", com.example.BuildConfig.SUPABASE_ANON_KEY)
            .header("Authorization", "Bearer ${account.accessToken}")
            .build()
        return http().newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            resp.isSuccessful && body.contains("wilaya")
        }
    }

    private fun cleanup(account: TestAccount) {
        runCatching {
            val req = Request.Builder()
                .url(apiUrl("/rest/v1/craftsmen?id=eq.${account.craftsmanId}"))
                .delete()
                .header("apikey", com.example.BuildConfig.SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer ${account.accessToken}")
                .build()
            http().newCall(req).execute().close()
        }
    }

    // ---- Accessibility helpers (mirrors StoreScreenshotTest) ---------------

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

    private fun findByTag(tag: String): AccessibilityNodeInfo? =
        screenNodes().firstOrNull { (it.viewIdResourceName ?: "").contains(tag) }

    private fun findByTextExact(text: String): AccessibilityNodeInfo? =
        screenNodes().firstOrNull { textOf(it).trim() == text }

    private fun findByTextContains(text: String): AccessibilityNodeInfo? =
        screenNodes().firstOrNull { textOf(it).contains(text) }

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

    private fun awaitGone(timeoutMs: Long, what: String, finder: () -> AccessibilityNodeInfo?) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (finder() == null) return
            Thread.sleep(500)
        }
        dumpEvidence(what.replace(" ", "_"))
        fail("node never disappeared: $what")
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
            clickNode(node)
            Thread.sleep(500)
            // Fall back to key events through the IME-less input path.
            val input = instrumentation.uiAutomation
            value.forEach { ch ->
                val t = SystemClock.uptimeMillis()
                try {
                    input.injectInputEvent(
                        MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 0f, 0f, 0), true
                    )
                } catch (_: Exception) {
                }
            }
            fail("ACTION_SET_TEXT refused for field; cannot type via fallback reliably")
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
                .append(" focusable=").append(node.isFocusable)
                .append(" cls=").append(node.className?.toString() ?: "")
                .append(" id=").append(node.viewIdResourceName ?: "")
                .append(" bounds=").append(bounds(node))
                .append(" text='").append(textOf(node)).append("'")
                .append('\n')
        }
        File(outputDir, "tree_$name.txt").writeText(tree.toString())
        runCatching { capture("failure_$name") }
    }

    private fun editTextNodes(): List<AccessibilityNodeInfo> =
        screenNodes()
            .filter { (it.className?.toString() ?: "").contains("EditText") }
            .sortedBy { bounds(it).top }

    // ---- The flow ----------------------------------------------------------

    @Test
    fun ownerCanRequestAdAndStrangerCannot() {
        outputDir.mkdirs() // ensure the evidence dir exists even on early failure
        val account = loginAndCraftsman()
        try {
            runBlocking {
                AppPreferencesManager.setOnboardingDone(context, true)
                AppPreferencesManager.setLanguage(context, language.code)
            }

            ActivityScenario.launch(MainActivity::class.java).use {
                // Sign in with the test account (email tab).
                val loginBtn = awaitNode(what = "login icon button") {
                    findByTextExact("تسجيل دخول المستعمل")
                }
                clickNode(loginBtn)

                val emailTab = awaitNode(what = "email login tab") {
                    findByTextExact("الدخول بالبريد")
                }
                clickNode(emailTab)

                val emailInput = awaitNode(what = "email input") {
                    editTextNodes().firstOrNull()
                }
                setText(emailInput, account.email)
                val passInput = awaitNode(what = "password input") {
                    editTextNodes().getOrNull(1)
                }
                setText(passInput, account.password)
                // Two nodes read exactly "دخول": the login tab at the top and
                // the submit button below the fields. Take the lowest one.
                val submit = awaitNode(what = "auth submit") {
                    screenNodes()
                        .filter { textOf(it).trim() == "دخول" }
                        .maxByOrNull { bounds(it).top }
                }
                clickNode(submit)
                awaitGone(30_000, "auth dialog password field") {
                    findByTextContains("كلمة المرور")
                }
                capture("after_login")
                Thread.sleep(3_000) // let the session / owned-craftsman load settle

                // Filter the directory to the test craftsman (the default
                // rating sort would bury a zero-review row), then open it.
                val searchInput = awaitNode(what = "directory search") {
                    editTextNodes().firstOrNull()
                }
                setText(searchInput, "EM AdTest")
                Thread.sleep(3_000)
                val ownCard = awaitNode(what = "own craftsman card", timeoutMs = 30_000) {
                    findByTextContains("EM AdTest Craftsman")
                }
                clickNode(ownCard)
                val adButton = awaitNode(what = "ad request button", timeoutMs = 30_000) {
                    findByTextContains("اطلب إعلاناً لهذا المحل")
                }
                capture("own_detail")
                clickNode(adButton)

                // Tier chooser -> wilaya.
                val wilayaBtn = awaitNode(what = "wilaya tier button") {
                    findByTextContains("إعلان ولائي")
                }
                capture("tier_dialog")
                clickNode(wilayaBtn)

                // The confirmation is a Toast (LENGTH_LONG), which never
                // enters the accessibility tree: capture immediately in
                // case it is on screen, then verify authoritatively via REST.
                capture("after_submit")

                val deadline = SystemClock.uptimeMillis() + 30_000
                var landed = false
                while (SystemClock.uptimeMillis() < deadline && !landed) {
                    landed = pendingRequestExists(account)
                    if (!landed) Thread.sleep(1_500)
                }
                assertTrue("ad request never landed on the server", landed)

                // Close the sheet, clear the filter, open someone else's
                // profile: no ad-request button there.
                instrumentation.uiAutomation.performGlobalAction(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                )
                Thread.sleep(2_000)
                val searchAgain = awaitNode(what = "directory search after back") {
                    editTextNodes().firstOrNull()
                }
                setText(searchAgain, "")
                Thread.sleep(3_000)
                val otherCard = awaitNode(what = "another craftsman card", timeoutMs = 30_000) {
                    findByTextContains("سفيان تكنو كهرباء")
                }
                clickNode(otherCard)
                Thread.sleep(3_000)
                val leaked = findByTextContains("اطلب إعلاناً لهذا المحل")
                if (leaked != null) {
                    dumpEvidence("button_on_stranger")
                    fail("ad request button visible on a stranger's profile")
                }
                capture("stranger_detail")
            }
        } finally {
            cleanup(account)
        }
    }
}
