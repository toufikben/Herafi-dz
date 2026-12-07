package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The store listing is a build artifact like any other, and it is the one with
 * hard limits that fail at upload time, in a console, hours after the code was
 * finished.
 *
 * These are the limits Google Play actually enforces:
 *
 *  - title: 30 characters;
 *  - short description: 80 characters;
 *  - full description: 4000 characters.
 *
 * They are counted in characters, not bytes, so an Arabic title is not charged
 * double. Each locale is checked on its own: it is entirely normal to have a
 * French title that fits and an Arabic one that does not, and the failure only
 * appears for the locale whose asset is too long.
 *
 * The listing is also checked for the claims this product must not make. A store
 * description is marketing text nobody re-reads, and "verified craftsmen only"
 * or a quoted price would be a promise the app does not keep.
 */
class StoreListingTest {

    private fun metadata(): File? =
        listOf(
            File("fastlane/metadata/android"),
            File("../fastlane/metadata/android"),
            File("../../fastlane/metadata/android")
        ).firstOrNull { it.isDirectory }

    private val limits = mapOf(
        "title.txt" to 30,
        "short_description.txt" to 80,
        "full_description.txt" to 4000
    )

    private val locales = listOf("ar", "fr", "en")

    @Test
    fun `every locale has every listing asset`() {
        val root = metadata() ?: error("fastlane/metadata/android is missing")
        for (locale in locales) {
            for (file in limits.keys) {
                val f = File(root, "$locale/$file")
                assertTrue("missing $locale/$file", f.isFile)
                assertTrue("$locale/$file is empty", f.readText().isNotBlank())
            }
        }
    }

    @Test
    fun `every asset is inside the limit Play enforces`() {
        val root = metadata() ?: error("fastlane/metadata/android is missing")
        val failures = mutableListOf<String>()
        for (locale in locales) {
            for ((file, limit) in limits) {
                val f = File(root, "$locale/$file")
                if (!f.isFile) continue
                // Trimmed: a trailing newline is invisible and still counts in
                // the console, so the check must measure what will be pasted.
                val length = f.readText().trim().length
                if (length > limit) {
                    failures += "$locale/$file is $length characters, limit is $limit"
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `the listing does not promise what the app does not do`() {
        val root = metadata() ?: error("fastlane/metadata/android is missing")
        for (locale in locales) {
            val full = File(root, "$locale/full_description.txt").readText()
            // The directory is not exclusively verified craftsmen: anyone can
            // register, and the badge is earned. A listing that says otherwise
            // is the first thing a reviewer checks.
            val bad = listOf(
                "كل الحرفيين موثّقون",
                "tous les artisans sont vérifiés",
                "all craftsmen are verified",
                "100% موثّق",
                "100% vérifié",
                "100% verified"
            ).filter { full.contains(it, ignoreCase = true) }
            assertTrue("$locale makes an absolute verification claim: $bad", bad.isEmpty())

            // No service price: it was removed from the product on purpose.
            assertTrue(
                "$locale quotes a service price",
                Regex("""\d+\s*(دج|DA\b|DZD|دينار)""").findAll(full)
                    .none { !it.value.startsWith("0") }
            )
        }
    }

    @Test
    fun `the permissions table matches the manifest`() {
        // A Data safety form that lists a permission the manifest does not
        // declare, or misses one it does, is a declaration mismatch: the usual
        // cause of a rejection that takes a week to understand.
        val root = metadata() ?: error("fastlane/metadata/android is missing")
        val manifest = listOf(
            File("src/main/AndroidManifest.xml"),
            File("../app/src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        ).firstOrNull { it.isFile }?.readText() ?: error("manifest not found")

        val declared = Regex("""uses-permission android:name="android\.permission\.(\w+)" """.trim())
            .findAll(manifest)
            .map { it.groupValues[1] }
            .toSet()

        // The only two the app asks for. Adding one without updating the
        // declaration document (and justifying it) fails here.
        assertEquals(
            "the manifest permission set changed; update docs/play-listing.md",
            setOf("INTERNET", "POST_NOTIFICATIONS"),
            declared
        )

        val listing = listOf(
            File("../docs/play-listing.md"),
            File("../../docs/play-listing.md"),
            File("docs/play-listing.md")
        ).firstOrNull { it.isFile }?.readText() ?: error("play-listing doc not found")

        for (permission in declared) {
            assertTrue(
                "docs/play-listing.md must declare $permission",
                listing.contains(permission)
            )
        }
        // The doc must not claim a permission the app never asks for: that is
        // the mismatch in the other direction, and it is just as wrong.
        for (claimed in listOf("ACCESS_NETWORK_STATE", "ACCESS_FINE_LOCATION",
            "ACCESS_COARSE_LOCATION", "CAMERA", "READ_CONTACTS", "READ_SMS")) {
            if (claimed !in declared) {
                assertTrue(
                    "docs/play-listing.md mentions $claimed but the manifest does not declare it",
                    !Regex("""\|\s*`?$claimed`?\s*\|\s*(نعم|oui|yes)\b""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(listing)
                )
            }
        }
        assertTrue(root.isDirectory)
    }

    @Test
    fun `each locale says the platform takes no commission on the work`() {
        // This is the product's whole position, and it is also what a user
        // needs to know before installing: it is not a booking platform that
        // holds the money.
        val root = metadata() ?: error("fastlane/metadata/android is missing")
        val marker = mapOf(
            "ar" to "عمولة",
            "fr" to "commission",
            "en" to "commission"
        )
        val full = locales.associateWith {
            File(root, "$it/full_description.txt").readText()
        }
        for (locale in locales) {
            val text = full[locale].orEmpty()
            assertTrue(
                "$locale must state the no-commission position",
                text.contains(marker.getValue(locale), ignoreCase = true)
            )
        }
    }
}
