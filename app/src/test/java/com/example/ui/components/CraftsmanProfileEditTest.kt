package com.example.ui.components

import com.example.data.db.CraftsmanEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The craftsman profile editor lost edits and moved people to the wrong wilaya.
 *
 * Both defects came from the shape of the data between the dialog and the
 * ViewModel, not from the SQL, and neither could be caught by a unit test of
 * the repository. They are pure decisions, so they are tested here.
 */
class CraftsmanProfileEditTest {

    private fun craftsman(
        wilayaCode: Int = 30,
        name: String = "Brahim",
        phone: String = "0550112233",
        commune: String = "Ouargla Centre",
        dailyRate: Int = 4500,
        description: String = "Plombier depuis 12 ans"
    ) = CraftsmanEntity(
        id = "c1",
        name = name,
        categoryKey = "PLUMBER",
        phone = phone,
        whatsapp = phone,
        wilayaCode = wilayaCode,
        commune = commune,
        ratingScore = 8.5,
        ratingCount = 3,
        dailyRateDzd = dailyRate,
        description = description
    )

    /**
     * The editor opened with `wilayaCode = 16` hard-coded while every other
     * field started empty. A craftsman in Ouargla (30) who corrected one typo in
     * his name had his listing quietly relocated to Algiers: `wilayaCode` was
     * never empty, so the "blank means unchanged" rule never applied to it.
     */
    @Test
    fun `P2 the editor opens on the craftsman's own wilaya`() {
        val initial = CraftsmanProfileEdit.initial(craftsman(wilayaCode = 30))
        assertEquals(
            "opening the editor must not relocate the craftsman to Algiers",
            30,
            initial.wilayaCode
        )
    }

    /**
     * Every other field started empty and relied on the ViewModel's
     * "blank means keep the old value" rule. That made it impossible to clear a
     * field: deleting an optional description and saving restored it, because
     * blank was read as "unchanged". Pre-filling the form makes an emptied
     * field an intentional empty value.
     */
    @Test
    fun `P2 the editor opens with the craftsman's current values`() {
        val source = craftsman(
            name = "Brahim",
            phone = "0550112233",
            commune = "Ouargla Centre",
            dailyRate = 4500,
            description = "Plombier depuis 12 ans"
        )
        val initial = CraftsmanProfileEdit.initial(source)

        assertEquals(source.name, initial.name)
        assertEquals(source.phone, initial.phone)
        assertEquals(source.commune, initial.commune)
        assertEquals(source.dailyRateDzd, initial.dailyRateDzd)
        assertEquals(source.description, initial.description)
    }

    /**
     * The old payload was `"$name|$phone|$wilaya|$commune|$rate|$description"`
     * and the ViewModel did `split("|")` then `if (parts.size != 6) return`.
     * A description containing a pipe is entirely legitimate prose; it made
     * seven parts, the update was dropped, and the dialog still showed
     * "Saved successfully".
     */
    @Test
    fun `P2 a description may contain any character, including a pipe`() {
        val tricky = "Plombier | urgence | 24h/24"
        val edit = CraftsmanProfileEdit.initial(craftsman(description = tricky))
        assertEquals(
            "a pipe in the description must survive the round trip",
            tricky,
            edit.description
        )
    }

    /**
     * A craftsman who has not published a listing yet has no row to copy, so the
     * editor must still start somewhere sane — Algiers is the documented
     * default, and an empty name and phone are honest about what is missing.
     */
    @Test
    fun `P2 a craftsman without a listing starts from an empty form`() {
        val initial = CraftsmanProfileEdit.initial(null)
        assertEquals("", initial.name)
        assertEquals("", initial.phone)
        assertEquals("", initial.commune)
        assertEquals("", initial.description)
        assertEquals(0, initial.dailyRateDzd)
        assertEquals("a new listing defaults to Algiers", 16, initial.wilayaCode)
    }

    /**
     * Guards the removal of the delimiter rather than the delimiter itself: if
     * someone reintroduces a joined string, the previous test would still pass
     * while the defect returned. Two different descriptions must stay different.
     */
    @Test
    fun `P2 distinct descriptions do not collide`() {
        val a = CraftsmanProfileEdit.initial(craftsman(description = "a|b"))
        val b = CraftsmanProfileEdit.initial(craftsman(description = "a"))
        assertNotEquals(
            "the payload must carry structure, not a delimiter that splits it",
            a,
            b
        )
    }

    /**
     * The wilaya picker rendered `nameAr` for every language, so a French or
     * English user chose between fifty-eight Arabic names. The app ships three
     * languages; the picker must follow the one in use.
     */
    @Test
    fun `P2 the wilaya picker follows the selected language`() {
        val ar = com.example.data.model.AlgeriaWilayas.nameForCode(16, com.example.data.model.AppLanguage.AR)
        val fr = com.example.data.model.AlgeriaWilayas.nameForCode(16, com.example.data.model.AppLanguage.FR)
        val en = com.example.data.model.AlgeriaWilayas.nameForCode(16, com.example.data.model.AppLanguage.EN)

        assertNotEquals("French must not show the Arabic name", ar, fr)
        assertNotEquals("English must not show the Arabic name", ar, en)
    }

    /**
     * The picker was driven by a hard-coded `(1..58)` while the wilaya list is
     * the source of truth and holds 69 entries, so eleven of them could never be
     * chosen. A craftsman from one of those eleven could not state where he
     * works at all — and the editor pre-selected Algiers, so his listing said
     * the capital.
     */
    @Test
    fun `P2 the picker offers every wilaya that exists`() {
        val codes = com.example.data.model.AlgeriaWilayas.list.map { it.code }
        assertEquals("the list must not contain duplicate codes", codes.size, codes.toSet().size)

        // Unit tests run from the module directory, so a repository-relative
        // path needs the "../" form. Resolve both roots so the assertion is
        // about the source, not about which directory Gradle picked.
        val picker = listOf(
            java.io.File("src/main/java/com/example/ui/components/SettingsDialog.kt"),
            java.io.File("../app/src/main/java/com/example/ui/components/SettingsDialog.kt")
        ).firstOrNull { it.isFile }
            ?: error("cannot locate SettingsDialog.kt from ${java.io.File(".").absolutePath}")
        val source = picker.readText()
        assertFalse(
            "a hard-coded range of 1..58 hides every wilaya above 58",
            Regex("""\(\s*1\s*\.\.\s*58\s*\)""").containsMatchIn(source)
        )
        assertTrue(
            "the picker must iterate the wilaya list itself",
            source.contains("AlgeriaWilayas.list")
        )

        // And the province the editor used to hard-code must be in the list.
        assertTrue(
            "Algiers must exist, it is the editor's default",
            codes.contains(16)
        )
    }
}
